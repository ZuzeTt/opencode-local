package ai.opencode.app.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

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

    fun pip(context: Context, args: String, timeoutMs: Int): String {
        ensureStarted(context)
        val module = Python.getInstance().getModule("opencode_python")
        val envJson = ToolEnvironment.asJson(context).toString()
        val future = executor.submit<String> {
            module.callAttr("configure_env", envJson)
            module.callAttr(
                "pip_run",
                args,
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
            """{"ok":false,"stdout":"","stderr":"","error":"pip timed out after ${timeoutMs} ms"}"""
        } catch (error: java.util.concurrent.ExecutionException) {
            val cause = error.cause ?: error
            val message = (cause.message ?: cause.javaClass.simpleName)
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
            """{"ok":false,"stdout":"","stderr":"","error":"pip bridge failed: $message"}"""
        } finally {
            runCatching { CliRuntimes.syncPythonConsoleScripts(context) }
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
