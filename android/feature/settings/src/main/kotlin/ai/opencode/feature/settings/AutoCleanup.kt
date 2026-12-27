package ai.opencode.feature.settings

import android.content.Context
import ai.opencode.core.sharing.SharedKeys
import ai.opencode.core.sharing.shared
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Daily automatic housekeeping on the phone: clears pip/uv/Cargo/Go/download caches, stale toolchain
 * staging, old temp files, old OpenCode logs, old diagnostics and old internal backups. Runs when
 * the app starts and after the idle server stops, at most once per interval; can be disabled in
 * Settings → Phone tools → Compilers.
 */
object AutoCleanup {
    private const val PREFS = "local_auto_cleanup"
    private const val KEY_LAST_RUN = "last_run_ms"
    private const val KEY_LAST_FREED = "last_freed_bytes"
    private const val KEY_LAST_SUMMARY = "last_summary"
    private const val INTERVAL_MS = 24L * 60 * 60 * 1000
    private const val KEEP_BACKUPS = 3
    private const val KEEP_DIAGNOSTICS = 5
    private const val OLD_FILE_MS = 7L * 24 * 60 * 60 * 1000
    private const val TMP_OLD_MS = 24L * 60 * 60 * 1000

    data class Result(
        val ran: Boolean,
        val freedBytes: Long = 0L,
        val summary: String = "",
        val timestamp: Long = 0L,
    )

    fun lastRun(context: Context): Result {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ts = prefs.getLong(KEY_LAST_RUN, 0L)
        return Result(
            ran = ts > 0L,
            freedBytes = prefs.getLong(KEY_LAST_FREED, 0L),
            summary = prefs.getString(KEY_LAST_SUMMARY, "").orEmpty(),
            timestamp = ts,
        )
    }

    fun isEnabled(): Boolean = shared(SharedKeys.autoCleanupEnabled).value

    /** Runs cleanup if enabled and at least [minIntervalMs] passed since the previous run. */
    suspend fun runIfDue(context: Context, minIntervalMs: Long = INTERVAL_MS, force: Boolean = false): Result? {
        val app = context.applicationContext
        if (!force && !isEnabled()) return null
        val last = lastRun(app)
        val now = System.currentTimeMillis()
        if (!force && last.timestamp > 0L && now - last.timestamp in 0 until minIntervalMs) return null
        return run(app)
    }

    /** Performs one cleanup pass and records the result. */
    suspend fun run(context: Context, now: Long = System.currentTimeMillis()): Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        var freed = 0L
        var cachesFreed = 0L
        var logsFreed = 0L
        var tempFreed = 0L
        var oldFilesFreed = 0L
        fun sizeOf(file: File): Long = runCatching {
            if (file.isFile) file.length() else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
        fun delete(file: File) {
            val size = sizeOf(file)
            if (file.deleteRecursively()) freed += size
        }

        // pip/uv/Cargo/Go caches, downloads and stale toolchain staging/old dirs.
        cachesFreed = runCatching { ToolchainManager.clearCaches(app) }.getOrDefault(0L)
        freed += cachesFreed

        // Temporary files older than a day (server tmp, workspace temp).
        val base = File(app.filesDir, "local-opencode")
        val tmp = File(base, "tmp")
        if (tmp.isDirectory) {
            tmp.listFiles()?.forEach { child ->
                if (now - child.lastModified() > TMP_OLD_MS) {
                    val before = sizeOf(child)
                    if (child.deleteRecursively()) { freed += before; tempFreed += before }
                }
            }
        }

        // Old rotated/server logs and OpenCode log files (keep the current opencode.log).
        val logsDir = File(base, "logs")
        logsDir.listFiles()?.forEach { child ->
            if (child.isFile && child.name != "server.log" && now - child.lastModified() > OLD_FILE_MS) {
                val before = sizeOf(child)
                if (child.delete()) { freed += before; logsFreed += before }
            }
        }
        val opencodeLogDir = File(base, "home/.local/share/opencode/log")
        val keptLogs = opencodeLogDir.listFiles()?.filter { it.isFile && it.name != "opencode.log" }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        keptLogs.filterIndexed { index, file -> index >= 10 || now - file.lastModified() > OLD_FILE_MS }
            .forEach { file ->
                val before = sizeOf(file)
                if (file.delete()) { freed += before; logsFreed += before }
            }

        // Keep the newest diagnostics reports and internal pre-restore backups.
        pruneOld(File(app.getExternalFilesDir(null) ?: app.filesDir, "diagnostics"), "opencode-local-diagnostics-", KEEP_DIAGNOSTICS) { delta ->
            freed += delta; oldFilesFreed += delta
        }
        pruneOld(File(app.filesDir, "backups"), "opencode-local-backup-", KEEP_BACKUPS) { delta ->
            freed += delta; oldFilesFreed += delta
        }
        pruneOld(File(app.filesDir, "backups"), "pre-restore-", KEEP_BACKUPS) { delta ->
            freed += delta; oldFilesFreed += delta
        }

        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now))
        val summary = "freed ${ToolchainManager.formatSize(freed)} (caches ${ToolchainManager.formatSize(cachesFreed)}, " +
            "logs ${ToolchainManager.formatSize(logsFreed)}, temp ${ToolchainManager.formatSize(tempFreed)}, " +
            "old reports/backups ${ToolchainManager.formatSize(oldFilesFreed)})"
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_RUN, now)
            .putLong(KEY_LAST_FREED, freed)
            .putString(KEY_LAST_SUMMARY, "$stamp: $summary")
            .apply()
        Result(true, freed, summary, now)
    }

    private fun pruneOld(dir: File, prefix: String, keep: Int, onFreed: (Long) -> Unit) {
        if (!dir.isDirectory) return
        val files = dir.listFiles()?.filter { it.isFile && it.name.startsWith(prefix) }
            ?.sortedByDescending { it.lastModified() } ?: return
        files.drop(keep).forEach { file ->
            val size = file.length()
            if (file.delete()) onFreed(size)
        }
    }
}
