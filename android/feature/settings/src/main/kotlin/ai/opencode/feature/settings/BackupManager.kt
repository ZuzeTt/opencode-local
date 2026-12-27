package ai.opencode.feature.settings

import ai.opencode.core.local.LocalServerControl
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Local backup/restore of app preferences and OpenCode data: app storage preferences, server HOME
 * (config, credentials, sessions, database) and workspace. Large regenerable caches are skipped.
 * Restoring stops the local server, keeps a safety backup under files/backups and can restart the
 * app so restored preferences take effect.
 */
object BackupManager {
    const val FORMAT_VERSION = 1
    private val HOME_EXCLUDES = listOf(
        ".cache", ".npm", ".cargo/registry", ".cargo/git", "go/pkg", "tmp",
        ".local/share/opencode/log",
    )
    private val WORKSPACE_EXCLUDES = listOf(".pydeps", "node_modules", ".venv", "__pycache__", ".cache")

    data class BackupResult(val files: Int, val bytes: Long, val elapsedMs: Long)
    data class RestoreResult(
        val files: Int,
        val bytes: Long,
        val restoredHome: Boolean,
        val restoredWorkspace: Boolean,
        val restoredSettings: Boolean,
        val safetyBackup: String?,
        val elapsedMs: Long,
    )

    suspend fun create(context: Context, uri: Uri): BackupResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val output = resolver.openOutputStream(uri, "w") ?: throw IllegalStateException("Cannot open the selected backup file for writing")
        output.use { writeBackup(app, it) }
    }

    /** Creates a backup ZIP at a local file path (used by MCP tools and tests). */
    suspend fun createFile(context: Context, target: File): BackupResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        target.parentFile?.mkdirs()
        FileOutputStream(target).use { writeBackup(app, it) }
    }

    /** Writes a backup ZIP to [output] and returns file/byte counts. */
    fun writeBackup(context: Context, output: OutputStream): BackupResult {
        val started = System.currentTimeMillis()
        val app = context.applicationContext
        val base = File(app.filesDir, "local-opencode")
        val home = File(base, "home")
        val workspace = File(base, "workspace")
        val datastore = File(app.filesDir, "datastore/app-storage.preferences_pb")
        var files = 0
        var bytes = 0L
        ZipOutputStream(output).use { zip ->
            val pkg = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?"
            val metadata = "{\n  \"format\": $FORMAT_VERSION,\n  \"package\": \"${app.packageName}\",\n  \"appVersion\": \"$pkg\",\n  \"createdAt\": \"${isoNow()}\"\n}\n"
            zip.putNextEntry(ZipEntry("metadata.json"))
            zip.write(metadata.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            if (datastore.isFile) {
                addFile(zip, datastore, "datastore/app-storage.preferences_pb") { files++; bytes += it }
            }
            addTree(zip, home, "local-opencode/home", HOME_EXCLUDES) { files++; bytes += it }
            addTree(zip, workspace, "local-opencode/workspace", WORKSPACE_EXCLUDES) { files++; bytes += it }
            // Always record the two directory roots, even when empty.
            if (!home.isDirectory) { zip.putNextEntry(ZipEntry("local-opencode/home/")); zip.closeEntry() }
            if (!workspace.isDirectory) { zip.putNextEntry(ZipEntry("local-opencode/workspace/")); zip.closeEntry() }
        }
        return BackupResult(files, bytes, System.currentTimeMillis() - started)
    }

    suspend fun restore(context: Context, uri: Uri): RestoreResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val input = resolver.openInputStream(uri) ?: throw IllegalStateException("Cannot open the selected backup file")
        input.use { restoreFromStream(app, it) }
    }

    /** Restores from a local backup ZIP path (used by MCP tools and tests). */
    suspend fun restoreFile(context: Context, source: File): RestoreResult = withContext(Dispatchers.IO) {
        FileInputStream(source).use { restoreFromStream(context.applicationContext, it) }
    }

    private fun restoreFromStream(app: Context, input: InputStream): RestoreResult {
        val started = System.currentTimeMillis()
        val base = File(app.filesDir, "local-opencode")
        val stage = File(app.filesDir, "backup-restore-staging")
        stage.deleteRecursively()
        stage.mkdirs()
        var files = 0
        var bytes = 0L
        var hasMetadata = false
        try {
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val target = File(stage, entry.name).canonicalFile
                    val root = stage.canonicalFile
                    if (target != root && !target.path.startsWith(root.path + File.separator)) {
                        throw IllegalStateException("Unsafe path in backup archive: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { out -> zip.copyTo(out) }
                        files++
                        bytes += target.length()
                        if (entry.name == "metadata.json") {
                            val text = target.readText()
                            if (!Regex("\"format\"\\s*:\\s*$FORMAT_VERSION\\b").containsMatchIn(text)) {
                                throw IllegalStateException("Unsupported backup format (expected format $FORMAT_VERSION)")
                            }
                            hasMetadata = true
                        }
                    }
                    zip.closeEntry()
                }
            }
            if (!hasMetadata) throw IllegalStateException("Not an OpenCode Local backup: metadata.json is missing")
            val stagedHome = File(stage, "local-opencode/home")
            val stagedWorkspace = File(stage, "local-opencode/workspace")
            val stagedDatastore = File(stage, "datastore/app-storage.preferences_pb")
            val hasHome = stagedHome.isDirectory
            val hasWorkspace = stagedWorkspace.isDirectory
            val hasDatastore = stagedDatastore.isFile
            if (!hasHome && !hasWorkspace && !hasDatastore) {
                throw IllegalStateException("The backup contains no OpenCode data")
            }

            // Stop the server so its database/files are not being written while we replace them.
            LocalServerControl.stopServer(app)
            Thread.sleep(350)

            // Safety copy of the current data, kept under files/backups.
            val backups = File(app.filesDir, "backups").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
            val safety = File(backups, "pre-restore-$stamp.zip")
            runCatching { FileOutputStream(safety).use { writeBackup(app, it) } }
                .onFailure { safety.delete() }

            val rollback = File(app.filesDir, "backup-restore-rollback")
            rollback.deleteRecursively()
            rollback.mkdirs()
            val home = File(base, "home")
            val workspace = File(base, "workspace")
            val datastore = File(app.filesDir, "datastore/app-storage.preferences_pb")
            val oldHome = File(rollback, "home")
            val oldWorkspace = File(rollback, "workspace")
            val oldDatastore = File(rollback, "app-storage.preferences_pb")
            var movedHome = false
            var movedWorkspace = false
            var movedDatastore = false
            try {
                if (hasHome) {
                    if (home.exists()) { if (!home.renameTo(oldHome)) home.copyRecursively(oldHome, overwrite = true); home.deleteRecursively(); movedHome = true }
                    stagedHome.renameTo(home)
                }
                if (hasWorkspace) {
                    if (workspace.exists()) { if (!workspace.renameTo(oldWorkspace)) workspace.copyRecursively(oldWorkspace, overwrite = true); workspace.deleteRecursively(); movedWorkspace = true }
                    stagedWorkspace.renameTo(workspace)
                }
                if (hasDatastore) {
                    datastore.parentFile?.mkdirs()
                    if (datastore.exists()) { if (!datastore.renameTo(oldDatastore)) datastore.copyTo(oldDatastore, overwrite = true); datastore.delete(); movedDatastore = true }
                    stagedDatastore.copyTo(datastore, overwrite = true)
                }
            } catch (error: Exception) {
                runCatching {
                    if (hasHome && movedHome && oldHome.exists()) { home.deleteRecursively(); oldHome.renameTo(home) }
                    if (hasWorkspace && movedWorkspace && oldWorkspace.exists()) { workspace.deleteRecursively(); oldWorkspace.renameTo(workspace) }
                    if (hasDatastore && movedDatastore && oldDatastore.exists()) { datastore.delete(); oldDatastore.copyTo(datastore, overwrite = true) }
                }
                throw error
            }
            rollback.deleteRecursively()
            runCatching { LocalServerControl.startServer(app) }
            return RestoreResult(
                files = files,
                bytes = bytes,
                restoredHome = hasHome,
                restoredWorkspace = hasWorkspace,
                restoredSettings = hasDatastore,
                safetyBackup = safety.takeIf { it.isFile }?.absolutePath,
                elapsedMs = System.currentTimeMillis() - started,
            )
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun addTree(zip: ZipOutputStream, dir: File, prefix: String, excludes: List<String>, onFile: (Long) -> Unit) {
        if (!dir.isDirectory) return
        dir.walkTopDown().onEnter { current ->
            val rel = current.relativeTo(dir).invariantSeparatorsPath
            rel.isEmpty() || excludes.none { rel == it || rel.startsWith("$it/") }
        }.forEach { file ->
            if (!file.isFile) return@forEach
            if (java.nio.file.Files.isSymbolicLink(file.toPath())) return@forEach
            val rel = file.relativeTo(dir).invariantSeparatorsPath
            if (excludes.any { rel == it || rel.startsWith("$it/") }) return@forEach
            addFile(zip, file, "$prefix/$rel", onFile)
        }
    }

    private fun addFile(zip: ZipOutputStream, file: File, name: String, onFile: (Long) -> Unit) {
        zip.putNextEntry(ZipEntry(name))
        FileInputStream(file).use { it.copyTo(zip) }
        zip.closeEntry()
        onFile(file.length())
    }

    private fun isoNow(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
}
