package ai.opencode.app.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Embedded CPython runtime (Chaquopy, JNI). Unlike CLI runtimes placed in nativeLibraryDir,
 * Python runs inside the app process and can use Chaquopy's packaged native extensions.
 * All calls are delegated to `opencode_python.py` (Android assets) which captures stdout/stderr
 * and returns a JSON result string.
 */
object PythonRuntime {
    private val started = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "python-tool").apply { isDaemon = true }
    }
    private data class PipJob(
        val id: String,
        val args: String,
        val startedAt: Long,
        val future: Future<String>,
    )
    private val pipJobs = ConcurrentHashMap<String, PipJob>()
    private val pipSeq = AtomicLong()
    private val activePipJob = AtomicReference<String?>(null)
    private const val PIP_FOREGROUND_WAIT_MS = 30_000L

    private fun ensureStarted(context: Context) {
        if (started.get() && Python.isStarted()) return
        synchronized(this) {
            if (Python.isStarted()) {
                started.set(true)
                return
            }
            val app = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Python.start(AndroidPlatform(app))
            } else {
                val latch = java.util.concurrent.CountDownLatch(1)
                var failure: Throwable? = null
                Handler(Looper.getMainLooper()).post {
                    try {
                        Python.start(AndroidPlatform(app))
                    } catch (throwable: Throwable) {
                        failure = throwable
                    } finally {
                        latch.countDown()
                    }
                }
                if (!latch.await(20, TimeUnit.SECONDS)) {
                    throw IllegalStateException("Python.start timed out")
                }
                failure?.let { throw IllegalStateException("Python.start failed: ${it.message}", it) }
            }
            started.set(true)
        }
    }

    private fun workspace(context: Context): File =
        File(context.filesDir, "local-opencode/workspace").apply { mkdirs() }

    private fun home(context: Context): File =
        File(context.filesDir, "local-opencode/home").apply { mkdirs() }

    private fun tmp(context: Context): File =
        File(context.filesDir, "local-opencode/tmp").apply { mkdirs() }

    fun run(context: Context, code: String, timeoutMs: Int): String {
        activePipJob.get()?.let { job ->
            return busyJson(job)
        }
        ensureStarted(context)
        val module = Python.getInstance().getModule("opencode_python")
        val envJson = ToolEnvironment.asJson(context).toString()
        val future = executor.submit<String> {
            module.callAttr("configure_env", envJson)
            module.callAttr(
                "run",
                code,
                workspace(context).path,
                home(context).path,
                tmp(context).path,
                timeoutMs,
            ).toString()
        }
        return try {
            future.get(timeoutMs + 5000L, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            """{"ok":false,"stdout":"","stderr":"","error":"Timed out waiting for Python (${timeoutMs} ms); code may still be running in the app process until it reaches a Python line boundary."}"""
        } catch (error: java.util.concurrent.ExecutionException) {
            val cause = error.cause ?: error
            val message = (cause.message ?: cause.javaClass.simpleName)
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
            """{"ok":false,"stdout":"","stderr":"","error":"Python bridge failed: $message"}"""
        }
    }

    private fun busyJson(job: String, tool: String = "python_pip"): String = buildJsonObject {
        put("ok", false)
        put("running", true)
        put("job", job)
        put("error", "Python is busy with background pip job $job; poll python_pip_status with job=\"$job\" or wait for it to finish before calling $tool.")
    }.toString()

    private fun runningJson(job: PipJob): String = buildJsonObject {
        put("ok", true)
        put("status", "running")
        put("running", true)
        put("job", job.id)
        put("args", job.args)
        put("started_at", job.startedAt)
        put("elapsed_ms", System.currentTimeMillis() - job.startedAt)
        put("stdout", "")
        put("stderr", "")
        put("message", "pip is still running in the background; call python_pip_status with job=\"${job.id}\" to get the final JSON result. Installation may complete meanwhile.")
    }.toString()

    private fun errorJson(message: String): String = buildJsonObject {
        put("ok", false)
        put("stdout", "")
        put("stderr", "")
        put("error", message)
    }.toString()

    fun pip(context: Context, args: String, timeoutMs: Int): String {
        activePipJob.get()?.let { job -> return busyJson(job) }
        ensureStarted(context)
        val module = Python.getInstance().getModule("opencode_python")
        val envJson = ToolEnvironment.asJson(context).toString()
        val workspaceDir = workspace(context)
        val homeDir = home(context)
        val tmpDir = tmp(context)
        val id = pipSeq.incrementAndGet().toString()
        val startedAt = System.currentTimeMillis()
        if (!activePipJob.compareAndSet(null, id)) {
            return busyJson(activePipJob.get() ?: "unknown")
        }
        val future = executor.submit<String> {
            try {
                module.callAttr("configure_env", envJson)
                module.callAttr(
                    "pip_run",
                    args,
                    workspaceDir.path,
                    homeDir.path,
                    tmpDir.path,
                    timeoutMs,
                ).toString()
            } finally {
                activePipJob.compareAndSet(id, null)
                runCatching { CliRuntimes.syncPythonConsoleScripts(context.applicationContext) }
            }
        }
        val job = PipJob(id, args, startedAt, future)
        pipJobs[id] = job
        val waitMs = minOf(timeoutMs.toLong().coerceAtLeast(0L), PIP_FOREGROUND_WAIT_MS)
        return try {
            future.get(waitMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            runningJson(job)
        } catch (error: ExecutionException) {
            activePipJob.compareAndSet(id, null)
            val cause = error.cause ?: error
            errorJson("pip bridge failed: ${cause.message ?: cause.javaClass.simpleName}")
        }
    }

    fun hasActivePipJob(): Boolean = activePipJob.get() != null

    fun pipStatus(context: Context, jobId: String): String {
        val id = jobId.trim()
        val job = pipJobs[id]
            ?: return errorJson("Unknown pip job '$id'; start one with python_pip first.")
        if (!job.future.isDone) return runningJson(job)
        return try {
            job.future.get()
        } catch (error: ExecutionException) {
            val cause = error.cause ?: error
            errorJson("pip job $id failed: ${cause.message ?: cause.javaClass.simpleName}")
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            errorJson("Interrupted while reading pip job $id.")
        }
    }

    fun info(context: Context): String {
        ensureStarted(context)
        val module = Python.getInstance().getModule("opencode_python")
        val envJson = ToolEnvironment.asJson(context).toString()
        val future = executor.submit<String> {
            module.callAttr("configure_env", envJson)
            module.callAttr("info").toString()
        }
        return try {
            future.get(20000L, TimeUnit.MILLISECONDS)
        } catch (error: Exception) {
            """{"error":"Python info failed: ${error.javaClass.simpleName}"}"""
        }
    }
}
