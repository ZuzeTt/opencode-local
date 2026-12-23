package ai.opencode.app.local

import android.content.Context
import android.os.SystemClock
import ai.opencode.server.OpenCodeServer
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.SecureRandom
import java.util.Base64
import kotlin.concurrent.withLock

/** The bundled OpenCode server running on this phone, and how the app reaches it. */
data class LocalServerHandle(
    val url: String,
    val username: String,
    val password: String,
    val port: Int,
    val workspace: String,
    val logFile: String,
) {
    /** The saved-server entry the app connects to (loopback only, private to the app's data). */
    fun asServer(): OpenCodeServer = OpenCodeServer(
        url = url,
        username = username,
        password = password,
        name = LocalServerRuntime.SERVER_NAME,
        reportedHostname = LocalServerRuntime.SERVER_NAME,
    )
}

/** A start-up failure with a message that can be shown in the app. */
class LocalServerException(message: String) : Exception(message)

/**
 * Runs the official OpenCode server binary that is packaged in this app as a native library
 * (`libopencode_server.so`). The server lives entirely in the app's private data directory:
 *
 * - `local-opencode/home` is its HOME/XDG root (config, auth, sessions, database),
 * - `local-opencode/workspace` is its working directory and the agent's default project,
 * - `local-opencode/tmp` is its temp directory.
 *
 * It only listens on 127.0.0.1 and always requires this install's random Basic-auth password.
 * Starting it is idempotent: an already healthy server (this process or a surviving previous
 * one) is reused.
 */
object LocalServerRuntime {
    const val SERVER_NAME = "On This Phone"
    private const val PREFS = "local_opencode_server"
    private const val KEY_PASSWORD = "password"
    private const val PREFERRED_PORT = 4096
    private const val START_TIMEOUT_MS = 30_000L
    private const val HEALTH_TIMEOUT_MS = 900

    private val lock = java.util.concurrent.locks.ReentrantLock()

    @Volatile
    private var running: LocalServerHandle? = null

    /** The local OpenCode global config directory (`$HOME/.config/opencode`) on this phone. */
    fun localConfigDir(context: Context): File =
        File(File(File(context.applicationContext.filesDir, "local-opencode"), "home"), ".config/opencode")

    /** Blocking: call on an IO dispatcher. Throws [LocalServerException] with a readable reason. */
    fun ensureStarted(context: Context): LocalServerHandle = lock.withLock {
        val app = context.applicationContext
        val base = File(app.filesDir, "local-opencode")
        val home = File(base, "home").apply { mkdirs() }
        val workspace = File(base, "workspace").apply { mkdirs() }
        val tmp = File(base, "tmp").apply { mkdirs() }
        val logs = File(base, "logs").apply { mkdirs() }
        val logFile = File(logs, "server.log")
        val password = password(app)
        // Start the in-app Android MCP tool bridge first; its loopback URL + Bearer token are
        // injected into the local OpenCode server via OPENCODE_CONFIG_CONTENT below.
        AndroidMcpServer.ensureStarted(app)

        fun handleFor(port: Int) = LocalServerHandle(
            url = "http://127.0.0.1:$port",
            username = "opencode",
            password = password,
            port = port,
            workspace = workspace.path,
            logFile = logFile.path,
        )

        // 1. The server this process started, or one still running on our preferred port from a
        // previous app process (same private password), is reused.
        running?.let { current -> if (isHealthy(current)) return current }
        running = null

        val preferred = handleFor(PREFERRED_PORT)
        if (isHealthy(preferred)) {
            // A server left over from a previous app process still has the old environment
            // (e.g. no android MCP config after an update). Restart it so it picks up the current
            // OPENCODE_CONFIG_CONTENT/token/port and fresh native state.
            val pid = serverPid(preferred)
            if (pid != null && pid != android.os.Process.myPid()) {
                runCatching { android.os.Process.killProcess(pid) }
                val waitUntil = SystemClock.elapsedRealtime() + 1500
                while (SystemClock.elapsedRealtime() < waitUntil && !portAvailable(PREFERRED_PORT)) {
                    try {
                        Thread.sleep(50)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }

        // 2. Start the packaged binary on the preferred port when it is free, else on any free
        // loopback port.
        val binaryDir = File(app.applicationInfo.nativeLibraryDir)
        val binary = File(binaryDir, "libopencode_server.so")
        if (!binary.isFile) {
            throw LocalServerException("The bundled OpenCode server is missing from this build (${binary.path}).")
        }
        if (!binary.canExecute() && !binary.setExecutable(true)) {
            throw LocalServerException("The bundled OpenCode server is not executable (${binary.path}).")
        }
        val port = if (portAvailable(PREFERRED_PORT)) PREFERRED_PORT else freePort()
        val target = handleFor(port)

        runCatching { logFile.writeText("") }

        // CLI runtimes: expose nativeLibraryDir executables as friendly command names
        // (base/bin/qjs, base/bin/tcc) and put that directory first in PATH for the agent's shell.
        runCatching { TccRuntime.ensureExtracted(app) }
        runCatching { Userland.ensureInstalled(app) }
        CliRuntimes.ensureWrappers(app)
        val path = listOf(
            CliRuntimes.binDir(app),
            binaryDir.path,
            "/system/bin",
            "/system/xbin",
            "/vendor/bin",
            "/product/bin",
            "/apex/com.android.runtime/bin",
        ).joinToString(":")

        val builder = ProcessBuilder(
            binary.path,
            "serve",
            "--hostname",
            "127.0.0.1",
            "--port",
            port.toString(),
        )
            .directory(workspace)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
        builder.environment().apply {
            put("HOME", home.path)
            put("XDG_CONFIG_HOME", File(home, ".config").path)
            put("XDG_DATA_HOME", File(home, ".local/share").path)
            put("XDG_STATE_HOME", File(home, ".local/state").path)
            put("XDG_CACHE_HOME", File(home, ".cache").path)
            put("TMPDIR", tmp.path)
            put("OPENCODE_PASSWORD", password)
            put("OPENCODE_CONFIG_CONTENT", AndroidMcpServer.configContent())
            // Bundle Termux's Android ripgrep and its pcre2 as native libs: the server's own
            // extracted ripgrep is a glibc binary Android cannot execute.
            put("OPENCODE_RIPGREP_PATH", File(binaryDir, "librg.so").path)
            put("OPENCODE_TCC_RUNTIME", TccRuntime.runtimeDir(app).path)
            put("OPENCODE_TCC_BIN", TccRuntime.nativeBinary(app).path)
            Userland.applyEnv(app, this)
            put("PATH", path)
            val bundledBash = File(CliRuntimes.binDir(app), "bash")
            put("SHELL", if (bundledBash.exists()) bundledBash.path else "/system/bin/sh")
            put("TERM", "dumb")
            put("NO_COLOR", "1")
            put("LANG", "C.UTF-8")
        }

        val process = try {
            builder.start()
        } catch (error: Exception) {
            throw LocalServerException("Couldn’t start the local OpenCode server: ${error.message ?: error.javaClass.simpleName}")
        }

        val deadline = SystemClock.elapsedRealtime() + START_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isHealthy(target)) {
                running = target
                return target
            }
            if (!process.isAlive) {
                throw LocalServerException(
                    "The local OpenCode server exited during start-up (exit code ${process.exitValue()}).\n\n${logTail(logFile)}",
                )
            }
            try {
                Thread.sleep(150)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw LocalServerException("Starting the local OpenCode server was interrupted.")
            }
        }
        throw LocalServerException("The local OpenCode server didn’t answer within ${START_TIMEOUT_MS / 1000} seconds.\n\n${logTail(logFile)}")
    }

    /** Non-blocking process handle is kept by [process]; the server stays a child of this app. */
    private fun isHealthy(handle: LocalServerHandle, timeoutMs: Int = HEALTH_TIMEOUT_MS): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL("${handle.url}/api/info").openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                setRequestProperty("Authorization", basicAuthorization(handle.username, handle.password))
            }
            if (connection.responseCode != 200) return false
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            body.contains("\"version\"") && body.contains("\"pid\"")
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun serverPid(handle: LocalServerHandle): Int? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL("${handle.url}/api/info").openConnection() as HttpURLConnection).apply {
                connectTimeout = HEALTH_TIMEOUT_MS
                readTimeout = HEALTH_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Authorization", basicAuthorization(handle.username, handle.password))
            }
            if (connection.responseCode != 200) return null
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            Regex("\"pid\"\\s*:\\s*(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun basicAuthorization(username: String, password: String): String =
        "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

    private fun password(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_PASSWORD, null)?.takeIf { it.length >= 32 }?.let { return it }
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val generated = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        prefs.edit().putString(KEY_PASSWORD, generated).apply()
        return generated
    }

    private fun portAvailable(port: Int): Boolean = try {
        ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { true }
    } catch (_: Exception) {
        false
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun logTail(file: File, maxBytes: Int = 2500): String {
        return try {
            if (!file.isFile || file.length() == 0L) return "No server log was written."
            RandomAccessFile(file, "r").use { raf ->
                val length = raf.length()
                val start = maxOf(0L, length - maxBytes)
                raf.seek(start)
                val bytes = ByteArray((length - start).toInt())
                raf.readFully(bytes)
                val text = String(bytes, Charsets.UTF_8)
                // Never surface anything that looks like the server password.
                text.lineSequence()
                    .filterNot { it.contains("server password", ignoreCase = true) }
                    .joinToString("\n")
                    .trim()
                    .ifEmpty { "The server log is empty." }
            }
        } catch (_: Exception) {
            "The server log couldn’t be read."
        }
    }
}
