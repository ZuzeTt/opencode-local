package ai.opencode.app.local

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * TinyCC (tcc) C compiler runtime bundled for arm64 Android.
 *
 * Binaries (`libtcc_cli.so`, `libtcc.so`, `libtcc_wrap.so`) come from Termux's tcc package plus a
 * small launcher compiled with the NDK. The compiler's internal headers/libtcc1.a and an
 * aarch64 ndk-sysroot subset (C headers + crt objects/stubs) are unpacked from
 * assets/toolchains/tcc-runtime.zip into filesDir on first use.
 *
 * `runC` compiles and executes C source in memory using `tcc -run`, avoiding Android's W^X block
 * on executing freshly linked ELF files from app storage. The `tcc` command in PATH is a symlink
 * to `libtcc_wrap.so`, which injects the same runtime paths and links executables/shared objects
 * against bionic crt objects when asked to produce a file (e.g. `tcc -c foo.c`, `tcc -o a a.c`).
 */
object TccRuntime {
    private const val ASSET = "toolchains/tcc-runtime.zip"
    private const val MARKER = ".ready-v1"
    private const val MAX_OUTPUT_CHARS = 65536
    private val lock = Any()

    fun runtimeDir(context: Context): File = File(context.filesDir, "toolchains/tcc")

    fun nativeBinary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libtcc_cli.so")

    fun wrapper(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libtcc_wrap.so")

    fun isExtracted(context: Context): Boolean = File(runtimeDir(context), MARKER).isFile

    fun ensureExtracted(context: Context): File {
        val dir = runtimeDir(context)
        if (isExtracted(context)) return dir
        synchronized(lock) {
            if (isExtracted(context)) return dir
            val parent = File(context.filesDir, "toolchains").apply { mkdirs() }
            val tmp = File(parent, "tcc-tmp")
            tmp.deleteRecursively()
            tmp.mkdirs()
            try {
                context.assets.open(ASSET).use { input ->
                    ZipInputStream(input).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            val relative = entry.name.removePrefix("tcc-runtime/")
                            if (relative.isNotEmpty()) {
                                val target = File(tmp, relative)
                                val prefix = tmp.canonicalPath + File.separator
                                if (!target.canonicalPath.startsWith(prefix)) {
                                    throw IllegalStateException("Unsafe path in ${ASSET}: ${entry.name}")
                                }
                                if (entry.isDirectory) {
                                    target.mkdirs()
                                } else {
                                    target.parentFile?.mkdirs()
                                    target.outputStream().use { output -> zip.copyTo(output) }
                                }
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                }
                dir.deleteRecursively()
                if (!tmp.renameTo(dir)) {
                    tmp.copyRecursively(dir, overwrite = true)
                    tmp.deleteRecursively()
                }
                File(dir, MARKER).writeText("ok")
            } catch (error: Exception) {
                tmp.deleteRecursively()
                throw error
            }
        }
        return dir
    }

    private fun workDir(context: Context): File = File(context.filesDir, "local-opencode/workspace").apply { mkdirs() }

    private fun commonEnv(context: Context, builder: ProcessBuilder) {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val base = File(context.filesDir, "local-opencode")
        builder.environment().apply {
            put("LD_LIBRARY_PATH", nativeDir.path)
            put("HOME", File(base, "home").apply { mkdirs() }.path)
            put("TMPDIR", File(base, "tmp").apply { mkdirs() }.path)
        }
    }

    fun runC(context: Context, code: String, programArgs: List<String>, timeoutMs: Int): String {
        val binary = nativeBinary(context)
        if (!binary.isFile) {
            return """{"ok":false,"stdout":"","stderr":"","error":"TinyCC runtime is missing from this build (${binary.path})"}"""
        }
        val rt = runCatching { ensureExtracted(context) }.getOrElse { error ->
            return """{"ok":false,"stdout":"","stderr":"","error":"Could not unpack TinyCC runtime: ${jsonEscape(error.message ?: error.javaClass.simpleName)}"}"""
        }
        binary.setExecutable(true, false)
        val workspace = workDir(context)
        val source = File(workspace, ".opencode-tmp/tcc-${System.nanoTime()}.c").apply {
            parentFile?.mkdirs()
            writeText(code)
        }
        val started = System.nanoTime()
        try {
            val command = mutableListOf(
                binary.path,
                "-B${rt.path}/lib/tcc",
                "-I${rt.path}/include",
                "-I${rt.path}/include/aarch64-linux-android",
                "-run",
                source.path,
            )
            command.addAll(programArgs)
            val builder = ProcessBuilder(command).directory(workspace)
            commonEnv(context, builder)
            val process = builder.start()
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
                if (!finished) put("error", "TinyCC timed out after ${timeoutMs}ms")
            }.toString()
        } catch (error: Exception) {
            return """{"ok":false,"stdout":"","stderr":"","error":"${jsonEscape(error.message ?: error.javaClass.simpleName)}"}"""
        } finally {
            runCatching { source.delete() }
        }
    }

    fun version(context: Context): String? {
        val binary = nativeBinary(context)
        if (!binary.isFile) return null
        return runCatching {
            val rt = runtimeDir(context)
            val builder = ProcessBuilder(binary.path, "-B${rt.path}/lib/tcc", "-vv")
                .directory(workDir(context))
            commonEnv(context, builder)
            builder.redirectErrorStream(true)
            val process = builder.start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            output.lineSequence().firstOrNull { it.trim().startsWith("tcc version") }?.trim()?.take(160)
        }.getOrNull()
    }

    private fun clip(text: String): String {
        if (text.length <= MAX_OUTPUT_CHARS) return text
        val half = MAX_OUTPUT_CHARS / 2
        return text.take(half) + "\n…[output truncated]…\n" + text.takeLast(half)
    }

    private fun jsonEscape(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
