package ai.opencode.app.local

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Prepares the app-private Python home used by the standalone `python` / `python3` CLI launcher
 * (`libpython_cli.so`). Chaquopy ships CPython as `libpython3.14.so` in nativeLibraryDir plus
 * stdlib/requirements as `.imy` zip assets; the launcher needs an ordinary filesystem
 * `PYTHONHOME` layout (`lib/python3.14/...`, `lib-dynload`, `site-packages`), so extract those
 * assets once per APK update. Embedded `python_run` uses Chaquopy/JNI independently.
 */
object PythonCliRuntime {
    fun home(context: Context): File = File(context.filesDir, "local-opencode/python")

    fun ensureExtracted(context: Context) {
        val root = home(context)
        val marker = File(root, ".extracted")
        val stamp = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        }.getOrDefault("1")
        if (marker.isFile && marker.readText() == stamp &&
            File(root, "lib/python3.14/encodings/__init__.pyc").isFile) return

        synchronized(this) {
            if (marker.isFile && marker.readText() == stamp &&
                File(root, "lib/python3.14/encodings/__init__.pyc").isFile) return
            val tmp = File(root.parentFile, ".python.tmp")
            tmp.deleteRecursively()
            tmp.mkdirs()
            try {
                val pyLib = File(tmp, "lib/python3.14").apply { mkdirs() }
                val dynload = File(pyLib, "lib-dynload").apply { mkdirs() }
                val sitePackages = File(pyLib, "site-packages").apply { mkdirs() }
                extractZipAsset(context, "chaquopy/stdlib-common.imy", pyLib)
                extractZipAsset(context, "chaquopy/stdlib-arm64-v8a.imy", dynload)
                extractZipAsset(context, "chaquopy/requirements-common.imy", sitePackages)
                copyBootstrapModules(context, dynload)
                File(tmp, ".extracted").writeText(stamp)
                root.deleteRecursively()
                if (!tmp.renameTo(root)) {
                    tmp.copyRecursively(root, overwrite = true)
                    tmp.deleteRecursively()
                }
            } catch (error: Exception) {
                tmp.deleteRecursively()
                throw error
            }
        }
    }

    private fun extractZipAsset(context: Context, assetPath: String, destDir: File) {
        context.assets.open(assetPath).use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val rel = entry.name.trimStart('/')
                    if (rel.isEmpty() || rel.split('/').any { it == ".." }) continue
                    val out = File(destDir, rel)
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it) }
                    }
                    zip.closeEntry()
                }
            }
        }
    }

    private fun copyBootstrapModules(context: Context, destDir: File) {
        val dir = "chaquopy/bootstrap-native/arm64-v8a"
        val names = context.assets.list(dir) ?: return
        for (name in names) {
            if (!name.endsWith(".so")) continue
            val out = File(destDir, name)
            context.assets.open("$dir/$name").use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
        }
    }
}
