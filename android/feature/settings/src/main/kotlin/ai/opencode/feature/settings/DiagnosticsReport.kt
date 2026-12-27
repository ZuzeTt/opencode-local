package ai.opencode.feature.settings

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import java.io.File
import java.io.RandomAccessFile
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Local, user-triggered diagnostics bundle for troubleshooting the phone app/server. */
object DiagnosticsReport {
    data class Result(val path: String, val bytes: Long, val summary: String)

    /** Creates a ZIP archive with the text report, resource samples CSV and redacted log tails. */
    fun generateZip(context: Context): Result {
        val app = context.applicationContext
        val pkg = app.packageManager.getPackageInfo(app.packageName, 0)
        val versionName = pkg.versionName ?: "?"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode else pkg.versionCode.toLong()
        val outDir = File(app.getExternalFilesDir(null) ?: app.filesDir, "diagnostics").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val file = File(outDir, "opencode-local-diagnostics-$stamp.zip")
        val report = buildReport(app, versionName, versionCode)
        val serverLog = redact(tailFile(File(app.filesDir, "local-opencode/logs/server.log"), 4000, 200_000))
        val opencodeLog = redact(tailFile(File(app.filesDir, "local-opencode/home/.local/share/opencode/log/opencode.log"), 4000, 200_000))
        val summary = "OpenCode Local $versionName ($versionCode) · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("metadata.txt", "format=opencode-local-diagnostics-1\n" + summary + "\n")
            put("report.txt", report)
            put("samples.csv", DiagnosticsMonitor.csv())
            put("server-log-tail.txt", serverLog)
            put("opencode-log-tail.txt", opencodeLog)
        }
        return Result(file.absolutePath, file.length(), summary)
    }

    fun generate(context: Context): Result {
        val app = context.applicationContext
        val pkg = app.packageManager.getPackageInfo(app.packageName, 0)
        val versionName = pkg.versionName ?: "?"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode else pkg.versionCode.toLong()
        val outDir = File(app.getExternalFilesDir(null) ?: app.filesDir, "diagnostics").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val file = File(outDir, "opencode-local-diagnostics-$stamp.txt")
        val text = buildReport(app, versionName, versionCode)
        file.writeText(text)
        val summary = "OpenCode Local $versionName ($versionCode) · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        return Result(file.absolutePath, file.length(), summary)
    }

    private fun buildReport(context: Context, versionName: String, versionCode: Long): String {
        val out = StringBuilder()
        fun section(title: String) {
            if (out.isNotEmpty()) out.append('\n')
            out.append("== ").append(title).append(" ==\n")
        }
        out.append("OpenCode Local diagnostics\n")
        out.append("Generated: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())).append('\n')
        out.append("Summary: ").append("OpenCode Local ").append(versionName).append(" (").append(versionCode).append(") · ")
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" · Android ")
            .append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")

        section("App and device")
        out.append("package: ").append(context.packageName).append('\n')
        out.append("versionName: ").append(versionName).append('\n')
        out.append("versionCode: ").append(versionCode).append('\n')
        out.append("manufacturer/model/device: ").append(Build.MANUFACTURER).append(" / ").append(Build.MODEL).append(" / ").append(Build.DEVICE).append('\n')
        out.append("android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        out.append("abis: ").append(Build.SUPPORTED_ABIS.joinToString(", ")).append('\n')
        out.append("locale/timezone: ").append(Locale.getDefault()).append(" / ").append(TimeZone.getDefault().id).append('\n')
        out.append("uptimeMs: ").append(SystemClock.uptimeMillis()).append('\n')

        section("Memory")
        val am = context.getSystemService(ActivityManager::class.java)
        if (am != null) {
            val mem = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mem)
            out.append("device totalMem: ").append(mem.totalMem).append(" bytes\n")
            out.append("device availMem: ").append(mem.availMem).append(" bytes\n")
            out.append("lowMemory: ").append(mem.lowMemory).append(" (threshold ").append(mem.threshold).append(")\n")
            val pss = runCatching {
                am.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()?.totalPss?.toLong()?.times(1024L)
            }.getOrNull()
            out.append("app pid: ").append(Process.myPid()).append(", totalPssBytes: ").append(pss ?: "?").append('\n')
        }
        out.append("app /proc/self/status:\n")
            .append(runCatching { File("/proc/self/status").readText() }.getOrElse { "(unreadable)" }.trim())
            .append('\n')
        out.append("server processes:\n")
        val serverPids = findServerPids()
        if (serverPids.isEmpty()) {
            out.append("  (none found)\n")
        } else {
            for (pid in serverPids) {
                out.append("  pid ").append(pid).append('\n')
                out.append(
                    runCatching { File("/proc/$pid/status").readText() }.getOrElse { "(unreadable)" }
                        .trim().prependIndent("    "),
                ).append('\n')
            }
        }

        section("Storage")
        val stat = runCatching { StatFs(context.filesDir.path) }.getOrNull()
        val storage = runCatching { ToolchainManager.storageInfo(context) }.getOrNull()
        out.append("filesDir free/total: ").append(storage?.freeBytes ?: stat?.availableBytes ?: -1L)
            .append(" / ").append(storage?.totalBytes ?: stat?.totalBytes ?: -1L).append(" bytes\n")
        out.append("toolchain packs: ").append(storage?.packsBytes ?: 0L).append(" bytes\n")
        out.append("toolchain downloads: ").append(storage?.downloadsBytes ?: 0L).append(" bytes\n")
        out.append("pip/cargo/go caches: ").append(storage?.cacheBytes ?: 0L).append(" bytes\n")
        val home = File(context.filesDir, "local-opencode/home")
        for (rel in listOf(".pydeps", "workspace/.pydeps", ".cache/pip", ".cache/uv", ".cargo/registry/cache", "go/pkg/mod/cache/download")) {
            val dir = if (rel.startsWith("workspace/")) File(context.filesDir, "local-opencode/$rel") else File(home, rel)
            out.append("  ").append(rel).append(": ").append(dirSize(dir)).append(" bytes\n")
        }
        val serverPrefs = context.getSharedPreferences("local_opencode_server", Context.MODE_PRIVATE)
        out.append("saved local server port: ").append(serverPrefs.getInt("port", -1)).append('\n')

        section("Toolchains")
        val tc = ToolchainManager.state.value
        out.append("manifest_loaded: ").append(tc.loaded).append(", error: ").append(tc.error ?: "-").append('\n')
        if (tc.packs.isEmpty()) out.append("  (no manifest cached yet)\n")
        for (status in tc.packs) {
            val p = status.pack
            out.append("  ").append(p.id).append(" manifest=").append(p.version)
                .append(" installed=").append(status.installed).append(" installedVersion=").append(status.installedVersion ?: "-")
                .append(" installedBytes=").append(status.installedBytes)
                .append(" busy=").append(status.busy).append(" error=").append(status.error ?: "-").append('\n')
        }

        section("Server log (tail)")
        out.append(redact(tailFile(File(context.filesDir, "local-opencode/logs/server.log"), 160, 16000)).trim()).append('\n')

        section("OpenCode log (tail)")
        val opencodeLog = File(context.filesDir, "local-opencode/home/.local/share/opencode/log/opencode.log")
        out.append(redact(tailFile(opencodeLog, 160, 16000)).trim()).append('\n')
        return out.toString()
    }

    private fun findServerPids(): List<Int> {
        val result = ArrayList<Int>()
        val self = Process.myPid()
        runCatching {
            File("/proc").listFiles()?.forEach { entry ->
                if (!entry.name.all { it.isDigit() }) return@forEach
                val pid = entry.name.toIntOrNull() ?: return@forEach
                if (pid == self) return@forEach
                val cmd = runCatching { File(entry, "cmdline").readText().replace('\u0000', ' ') }.getOrNull().orEmpty()
                if (cmd.contains("libopencode_server.so") || cmd.contains("opencode_server")) result.add(pid)
            }
        }
        return result
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return runCatching<Long> { dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
    }

    private fun tailFile(file: File, maxLines: Int, maxBytes: Int): String {
        if (!file.isFile) return "(missing: ${file.absolutePath})\n"
        return runCatching<String> {
            RandomAccessFile(file, "r").use { raf ->
                val length = raf.length()
                val start = (length - maxBytes.toLong()).coerceAtLeast(0L)
                raf.seek(start)
                val bytes = ByteArray((length - start).toInt())
                raf.readFully(bytes)
                String(bytes, Charsets.UTF_8).lineSequence().toList().takeLast(maxLines).joinToString("\n") + "\n"
            }
        }.getOrElse { "(could not read ${file.name}: ${it.message})\n" }
    }

    private fun redact(text: String): String = text
        .replace(Regex("(?i)(oc_sk_|sk-|Bearer\\s+)[A-Za-z0-9_\\-]+"), "$1<redacted>")
        .replace(Regex("\"password\"\\s*:\\s*\"[^\"]+\""), "\"password\":\"<redacted>\"")
}
