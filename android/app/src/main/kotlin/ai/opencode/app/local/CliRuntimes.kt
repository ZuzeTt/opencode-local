package ai.opencode.app.local

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * CLI runtimes that live in nativeLibraryDir (and are therefore executable under Android's
 * W^X rules) but are invoked as ordinary command-line programs, not through JNI. The current
 * runtime is QuickJS-NG (`qjs`), shipped as the self-built static-PIE libqjs_cli.so.
 *
 * A symlink `qjs` is created in local-opencode/bin (added to PATH for the local OpenCode server),
 * so the agent's bash/shell tool can run `qjs script.js` or `qjs -e 'print(1+1)'` directly.
 */
object CliRuntimes {
    private const val MAX_OUTPUT_CHARS = 65536

    private fun baseDir(context: Context) = File(context.filesDir, "local-opencode")

    private fun nativeDir(context: Context) = File(context.applicationInfo.nativeLibraryDir)

    private fun workspace(context: Context) = File(baseDir(context), "workspace").apply { mkdirs() }

    fun qjsBinary(context: Context): File = File(nativeDir(context), "libqjs_cli.so")

    /** Creates base/bin/qjs -> nativeLibraryDir/libqjs_cli.so. Safe to call on every start. */
    fun ensureWrappers(context: Context) {
        val binDir = File(baseDir(context), "bin").apply { mkdirs() }
        val binary = qjsBinary(context)
        if (!binary.isFile) return
        check(binary.setExecutable(true, false) || binary.canExecute())
        linkCommand(File(binDir, "qjs"), binary)
        val rg = File(nativeDir(context), "librg.so")
        if (rg.isFile) {
            rg.setExecutable(true, false)
            linkCommand(File(binDir, "rg"), rg)
        }
        syncPythonConsoleScripts(context)
        if (TccRuntime.isExtracted(context)) {
            val tccWrapper = TccRuntime.wrapper(context)
            if (tccWrapper.isFile) {
                tccWrapper.setExecutable(true, false)
                linkCommand(File(binDir, "tcc"), tccWrapper)
            }
        }
    }

    /**
     * Exposes the standalone Python CLI and its console scripts in local-opencode/bin. Console
     * scripts installed by pip live in PYTHONHOME/bin or workspace/.pydeps/bin (pip --target);
     * Android W^X denies executing script files from app-private storage, so each is symlinked to
     * libpython_cli.so, which dispatches by symlink basename. pip itself is always exposed and
     * dispatched to `python -m pip`.
     */
    fun syncPythonConsoleScripts(context: Context) {
        val binDir = File(baseDir(context), "bin").apply { mkdirs() }
        val pythonCli = File(nativeDir(context), "libpython_cli.so")
        if (!pythonCli.isFile) return
        pythonCli.setExecutable(true, false)
        for (name in listOf("python", "python3", "pip", "pip3", "pip3.14")) {
            linkCommand(File(binDir, name), pythonCli)
        }
        val dirs = listOf(
            File(baseDir(context), "python/bin"),
            File(baseDir(context), "workspace/.pydeps/bin"),
        )
        for (dir in dirs) {
            dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.forEach { script ->
                if (script.name in setOf("python", "python3")) return@forEach
                val link = File(binDir, script.name)
                val path = link.toPath()
                if (link.exists() && !java.nio.file.Files.isSymbolicLink(path)) return@forEach
                linkCommand(link, pythonCli)
            }
        }
    }

    private fun linkCommand(wrapper: File, target: File) {
        try {
            java.nio.file.Files.deleteIfExists(wrapper.toPath())
            java.nio.file.Files.createSymbolicLink(wrapper.toPath(), target.toPath())
        } catch (_: Exception) {
            runCatching {
                wrapper.writeText("#!/system/bin/sh\nexec \"${target.path}\" \"$@\"\n")
                wrapper.setExecutable(true, false)
            }
        }
    }

    fun binDir(context: Context): String = File(baseDir(context), "bin").apply { mkdirs() }.path

    fun runJs(context: Context, code: String, timeoutMs: Int): String {
        val binary = qjsBinary(context)
        if (!binary.isFile) {
            return """{"ok":false,"stdout":"","stderr":"","error":"QuickJS CLI runtime is missing from this build (${binary.path})"}"""
        }
        binary.setExecutable(true, false)
        val started = System.nanoTime()
        val process = ProcessBuilder(binary.path, "-e", code)
            .directory(workspace(context))
            .apply {
                environment()["LD_LIBRARY_PATH"] = Userland.libraryPath(context)
                environment()["HOME"] = File(baseDir(context), "home").apply { mkdirs() }.path
                environment()["TMPDIR"] = File(baseDir(context), "tmp").apply { mkdirs() }.path
            }
            .start()
        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val outReader = Thread { runCatching { process.inputStream.bufferedReader().use { r -> r.forEachLine { stdout.appendLine(it) } } } }
        val errReader = Thread { runCatching { process.errorStream.bufferedReader().use { r -> r.forEachLine { stderr.appendLine(it) } } } }
        outReader.start()
        errReader.start()
        val finished = process.waitFor(timeoutMs.toLong().coerceIn(500L, 120000L), TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            process.waitFor(2, TimeUnit.SECONDS)
        }
        outReader.join(1000)
        errReader.join(1000)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val exit = if (finished) process.exitValue() else -1
        return buildJsonObject {
            put("ok", finished && exit == 0)
            put("exit_code", exit)
            put("stdout", clip(stdout.toString()))
            put("stderr", clip(stderr.toString()))
            put("duration_ms", elapsedMs)
            if (!finished) put("error", "QuickJS timed out after ${timeoutMs}ms")
        }.toString()
    }

    fun status(context: Context): String {
        val binary = qjsBinary(context)
        val version = if (binary.isFile) runQjsVersion(context, binary) else null
        return buildJsonObject {
            put("userland", Userland.status(context))
            put("python_jni", buildJsonObject {
                put("tool", "python_run")
                put("runtime", "CPython via Chaquopy (in-process JNI)")
            })
            put("cli", buildJsonObject {
                put("tcc", buildJsonObject {
                    val binary = TccRuntime.nativeBinary(context)
                    put("available", binary.isFile)
                    put("runtime_extracted", TccRuntime.isExtracted(context))
                    put("wrapper", File(binDir(context), "tcc").path)
                    put("in_path", true)
                    TccRuntime.version(context)?.let { put("version", it) }
                })
                put("qjs", buildJsonObject {
                    put("available", binary.isFile)
                    put("binary", binary.path)
                    put("wrapper", File(binDir(context), "qjs").path)
                    put("in_path", true)
                    version?.let { put("version", it) }
                })
                put("rg", buildJsonObject {
                    val rgBinary = File(nativeDir(context), "librg.so")
                    put("available", rgBinary.isFile)
                    put("binary", rgBinary.path)
                    put("wrapper", File(binDir(context), "rg").path)
                    put("in_path", File(binDir(context), "rg").exists())
                })
                put("python", buildJsonObject {
                    val pyCli = File(nativeDir(context), "libpython_cli.so")
                    put("available", pyCli.isFile)
                    put("binary", pyCli.path)
                    put("wrapper", File(binDir(context), "python").path)
                    put("in_path", File(binDir(context), "python").exists())
                    put("home", PythonCliRuntime.home(context).path)
                    put("home_extracted", File(PythonCliRuntime.home(context), "lib/python3.14/encodings/__init__.pyc").isFile)
                })
            })
        }.toString()
    }

    private fun runQjsVersion(context: Context, binary: File): String? = runCatching {
        val process = ProcessBuilder(binary.path, "--version")
            .directory(workspace(context))
            .apply { environment()["LD_LIBRARY_PATH"] = Userland.libraryPath(context) }
            .redirectErrorStream(true)
            .start()
        val text = process.inputStream.bufferedReader().use { it.readText() }.trim()
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        text.lineSequence().firstOrNull()?.take(120)
    }.getOrNull()

    private fun clip(text: String): String {
        if (text.length <= MAX_OUTPUT_CHARS) return text
        val half = MAX_OUTPUT_CHARS / 2
        return text.take(half) + "\n…[output truncated]…\n" + text.takeLast(half)
    }
}
