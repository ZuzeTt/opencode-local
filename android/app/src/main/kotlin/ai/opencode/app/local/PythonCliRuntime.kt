package ai.opencode.app.local

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.ZipInputStream

/**
 * Prepares the app-private Python home used by the standalone `python` / `python3` CLI launcher
 * (`libpython_cli.so`). Chaquopy ships CPython as `libpython3.14.so` in nativeLibraryDir plus
 * stdlib/requirements as `.imy` zip assets; the launcher needs an ordinary filesystem
 * `PYTHONHOME` layout (`lib/python3.14/...`, `lib-dynload`, `site-packages`), so extract those
 * assets once per APK update. Embedded `python_run` uses Chaquopy/JNI independently.
 *
 * Also prepares the pieces pip needs for PEP 517 source builds:
 *  - CPython 3.14.8 headers (`assets/toolchains/python-include.zip`) under `include/python3.14`;
 *  - `.py` symlinks to the sourceless `.pyc` scripts pip executes in subprocesses
 *    (`__pip-runner__.py`, pyproject_hooks `_in_process.py`);
 *  - `oc_android_site.py` + `oc_android.pth` which fix Chaquopy's build-host sysconfig paths and
 *    supply Android clang/ar/LDSHARED defaults for every CLI Python process.
 */
object PythonCliRuntime {
    private const val ANDROID_SITE_MODULE = """'''Configure sysconfig/compiler defaults for CPython extensions on Android.

Imported from oc_android.pth by standalone CLI Python processes; the embedded JNI
runtime applies the same defaults in opencode_python.py.
'''
import os
import sys
import sysconfig

_HOME = os.path.realpath(os.environ.get("OPENCODE_PYTHON_HOME") or sys.prefix)
_INCLUDE = os.path.join(_HOME, "include", "python3.14")
_LIB = os.path.join(_HOME, "lib")
_NATIVE = os.path.dirname(os.path.realpath(sys.executable)) if getattr(sys, "executable", "") else os.path.join(_HOME, "bin")
_CC = os.environ.setdefault("CC", "clang")
_CXX = os.environ.setdefault("CXX", "clang++")
_AR = os.environ.setdefault("AR", "ar")
_RANLIB = os.environ.setdefault("RANLIB", "ranlib")
_CFLAGS = os.environ.setdefault("CFLAGS", "-O3 -DNDEBUG")
_CXXFLAGS = os.environ.setdefault("CXXFLAGS", "-O3 -DNDEBUG")
_LDSHARED = os.environ.setdefault("LDSHARED", "clang -shared -L" + _NATIVE)
_LDCXXSHARED = os.environ.setdefault("LDCXXSHARED", "clang++ -shared -L" + _NATIVE)
try:
    _vars = sysconfig.get_config_vars()
except Exception:
    _vars = {}
if isinstance(_vars, dict):
    _vars.update({
        "INCLUDEDIR": os.path.join(_HOME, "include"),
        "CONFINCLUDEDIR": os.path.join(_HOME, "include"),
        "INCLUDEPY": _INCLUDE,
        "CONFINCLUDEPY": _INCLUDE,
        "LIBDIR": _LIB,
        "LIBPL": os.path.join(_LIB, "python3.14", "config-3.14-aarch64-linux-android"),
        "BINLIBDEST": os.path.join(_LIB, "python3.14"),
        "DESTLIB": os.path.join(_LIB, "python3.14"),
        "CC": _CC,
        "CXX": _CXX,
        "AR": _AR,
        "RANLIB": _RANLIB,
        "CFLAGS": _CFLAGS,
        "CXXFLAGS": _CXXFLAGS,
        "PY_CFLAGS": _CFLAGS + " -fPIC",
        "CONFIGURE_CFLAGS": _CFLAGS,
        "CCSHARED": "-fPIC",
        "LDSHARED": _LDSHARED,
        "LDCXXSHARED": _LDCXXSHARED,
        "LDFLAGS": os.environ.get("LDFLAGS", ""),
    })


def _oc_patch_sdist_sources():
    # Patch well-known sdists that reject Python's Android platform string.
    # Runs at Python startup; during a PEP 517 build the current directory is the unpacked sdist.
    # psutil only needs its platform predicate to accept "android" (the Linux implementation and
    # build path are otherwise used).
    try:
        if not (os.path.isfile("pyproject.toml") or os.path.isfile("setup.py")):
            return
        common = os.path.join("psutil", "_common.py")
        if not os.path.isfile(common):
            return
        with open(common, "r", encoding="utf-8") as handle:
            text = handle.read()
        old = 'LINUX = sys.platform.startswith("linux")'
        if old not in text:
            return
        with open(common, "w", encoding="utf-8") as handle:
            handle.write(text.replace(old, 'LINUX = sys.platform.startswith(("linux", "android"))'))
    except Exception:
        pass


_oc_patch_sdist_sources()
"""

    fun home(context: Context): File = File(context.filesDir, "local-opencode/python")

    fun ensureExtracted(context: Context) {
        val root = home(context)
        val marker = File(root, ".extracted")
        val stamp = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        }.getOrDefault("1")
        val encodings = File(root, "lib/python3.14/encodings/__init__.pyc")
        val pythonHeader = File(root, "include/python3.14/Python.h")
        if (marker.isFile && marker.readText() == stamp && encodings.isFile && pythonHeader.isFile) {
            ensureSiteFiles(root)
            return
        }

        synchronized(this) {
            if (marker.isFile && marker.readText() == stamp && encodings.isFile && pythonHeader.isFile) {
                ensureSiteFiles(root)
                return
            }
            root.mkdirs()
            val pyLib = File(root, "lib/python3.14").apply { mkdirs() }
            val dynload = File(pyLib, "lib-dynload").apply { mkdirs() }
            val sitePackages = File(pyLib, "site-packages").apply { mkdirs() }
            extractZipAsset(context, "chaquopy/stdlib-common.imy", pyLib)
            extractZipAsset(context, "chaquopy/stdlib-arm64-v8a.imy", dynload)
            extractZipAsset(context, "chaquopy/requirements-common.imy", sitePackages)
            val headers = File(root, "include/python3.14")
            runCatching { extractZipAsset(context, "toolchains/python-include.zip", headers) }
            copyBootstrapModules(context, dynload)
            ensureSiteFiles(root)
            File(root, ".extracted").writeText(stamp)
        }
    }

    private fun ensureSiteFiles(root: File) {
        val site = File(root, "lib/python3.14/site-packages").apply { mkdirs() }
        val sourcelessScripts = listOf(
            "pip/__pip-runner__.py" to "__pip-runner__.pyc",
            "pip/_vendor/pyproject_hooks/_in_process/_in_process.py" to "_in_process.pyc",
        )
        for ((rel, targetName) in sourcelessScripts) {
            val link = File(site, rel)
            val target = File(link.parentFile, targetName)
            if (!target.isFile) continue
            if (link.exists() && link.length() > 0) continue
            runCatching {
                Files.deleteIfExists(link.toPath())
                Files.createSymbolicLink(link.toPath(), Paths.get(targetName))
            }.onFailure {
                runCatching { link.writeBytes(target.readBytes()) }
            }
        }
        val module = File(site, "oc_android_site.py")
        val moduleText = ANDROID_SITE_MODULE
        if (!module.isFile || module.readText() != moduleText) module.writeText(moduleText)
        val pth = File(site, "oc_android.pth")
        val pthText = "import oc_android_site\n"
        if (!pth.isFile || pth.readText() != pthText) pth.writeText(pthText)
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
