package ai.opencode.app.local

import android.content.Context
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add

/**
 * GNU-style CLI userland self-built from source: bash, GNU coreutils (multicall), sed, gawk/awk,
 * findutils, tar, xz, zstd, diffutils, jq, git (https helper), curl, wget, grep, gzip, bzip2.
 * Static musl PIE tools are used for local commands; network tools link against self-built
 * OpenSSL/libcurl (bionic shared libraries) so Android DNS works.
 *
 * Executables and shared libraries live in nativeLibraryDir as `libcli_*.so` / `libul_*.so`
 * (Android's W^X requires executable code from the APK). `ensureInstalled` reads
 * assets/toolchains/userland-map.txt and creates command symlinks in local-opencode/bin (first in
 * PATH) and SONAME symlinks in local-opencode/ul-libs (added to LD_LIBRARY_PATH).
 */
object Userland {
    private const val MAP_ASSET = "toolchains/userland-map.txt"
    private const val CERT_ASSET = "toolchains/cert.pem"
    private val exampleCommands = listOf(
        "bash", "ls", "cat", "cp", "mkdir", "rm", "sed", "awk", "find", "xargs", "tar", "xz", "zstd",
        "diff", "jq", "git", "curl", "wget", "grep", "gzip", "bzip2",
    )

    fun baseDir(context: Context) = File(context.filesDir, "local-opencode")

    fun binDir(context: Context) = File(baseDir(context), "bin").apply { mkdirs() }

    fun libDir(context: Context) = File(baseDir(context), "ul-libs").apply { mkdirs() }

    fun gitExecDir(context: Context) = File(baseDir(context), "libexec/git-core").apply { mkdirs() }

    fun gitTemplatesDir(context: Context) = File(context.filesDir, "toolchains/git-templates").apply { mkdirs() }

    fun certPath(context: Context) = File(context.filesDir, "toolchains/cert.pem")

    fun wgetrcPath(context: Context) = File(context.filesDir, "toolchains/wgetrc")

    fun libraryPath(context: Context): String {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val base = nativeDir.path + ":" + libDir(context).path
        val toolchains = ai.opencode.feature.settings.ToolchainManager.libraryPath(context)
        return if (toolchains.isEmpty()) base else "$base:$toolchains"
    }

    fun ensureInstalled(context: Context) {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val bin = binDir(context)
        val libs = libDir(context)
        val gitExec = gitExecDir(context)
        gitTemplatesDir(context)

        // Drop symlinks left by a previous APK install (old nativeLibraryDir) or removed packs;
        // current nativeLibraryDir entries are then recreated from the manifest below.
        cleanupStaleLinks(libs, nativeDir)
        cleanupStaleLinks(bin, nativeDir)

        context.assets.open(MAP_ASSET).bufferedReader().useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split('\t')
                if (parts.size != 3) continue
                val target = File(nativeDir, parts[2])
                when (parts[0]) {
                    "BIN" -> link(File(bin, parts[1]), target)
                    "LIB" -> link(File(libs, parts[1]), target)
                    "GIT" -> link(File(gitExec, parts[1]), target)
                }
            }
        }
        // Git's exec-path needs its main binary and the https transport alias too. Local remotes
        // invoke git-upload-pack / git-receive-pack through SHELL (patched to /system/bin/sh).
        val gitBinary = File(nativeDir, "libcli_git.so")
        for (name in listOf("git", "git-upload-pack", "git-receive-pack", "git-upload-archive")) {
            link(File(gitExec, name), gitBinary)
            if (name != "git") link(File(bin, name), gitBinary)
        }
        link(File(gitExec, "git-remote-https"), File(nativeDir, "libcli_git_git_remote_http.so"))

        val cert = certPath(context)
        if (!cert.isFile || cert.length() == 0L) {
            cert.parentFile?.mkdirs()
            context.assets.open(CERT_ASSET).use { input ->
                cert.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val wgetrc = wgetrcPath(context)
        val desired = "ca_certificate = ${cert.path}\n"
        if (!wgetrc.isFile || wgetrc.readText() != desired) {
            wgetrc.parentFile?.mkdirs()
            wgetrc.writeText(desired)
        }
    }

    private fun cleanupStaleLinks(dir: File, nativeDir: File) {
        val nativePrefix = nativeDir.absolutePath + "/"
        dir.listFiles()?.forEach { file ->
            if (!Files.isSymbolicLink(file.toPath())) return@forEach
            val target = runCatching { Files.readSymbolicLink(file.toPath()).toString() }.getOrNull().orEmpty()
            val exists = runCatching { file.exists() }.getOrDefault(false)
            val oldNativeDir = target.startsWith("/data/app/") && !target.startsWith(nativePrefix)
            if (!exists || oldNativeDir) {
                runCatching { Files.deleteIfExists(file.toPath()) }
            }
        }
    }

    private fun link(link: File, target: File) {
        if (!target.isFile) return
        target.setExecutable(true, false)
        try {
            Files.deleteIfExists(link.toPath())
            Files.createSymbolicLink(link.toPath(), target.toPath())
        } catch (_: Exception) {
            // If symlinks are unavailable, leave the command out rather than copying an
            // unexecutable file into app data (Android W^X).
        }
    }

    /** Environment variables for the local OpenCode server and child tool processes. */
    fun applyEnv(context: Context, env: MutableMap<String, String>) {
        val cert = certPath(context)
        env["LD_LIBRARY_PATH"] = libraryPath(context)
        env["GIT_EXEC_PATH"] = gitExecDir(context).path
        env["GIT_TEMPLATE_DIR"] = gitTemplatesDir(context).path
        env["GIT_PAGER"] = "cat"
        env["PAGER"] = "cat"
        env["CURL_CA_BUNDLE"] = cert.path
        env["SSL_CERT_FILE"] = cert.path
        env["GIT_SSL_CAINFO"] = cert.path
        env["WGETRC"] = wgetrcPath(context).path
    }

    fun status(context: Context): JsonObject = buildJsonObject {
        val bin = binDir(context)
        val available = exampleCommands.count { File(bin, it).exists() }
        put("available", available > 0)
        put("commands_in_path", countEntries(bin))
        put("examples", buildJsonObject {
            putJsonArray("available") { exampleCommands.filter { File(bin, it).exists() }.forEach { add(it) } }
        })
        put("lib_dir", libDir(context).path)
        put("git_exec_path", gitExecDir(context).path)
    }

    private fun countEntries(dir: File): Int = dir.listFiles()?.count { it.exists() || Files.isSymbolicLink(it.toPath()) } ?: 0
}
