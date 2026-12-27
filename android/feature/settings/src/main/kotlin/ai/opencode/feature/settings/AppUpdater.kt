package ai.opencode.feature.settings

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** State of the in-app update flow (GitHub Releases → download → system PackageInstaller). */
data class AppUpdateState(
    val checking: Boolean = false,
    val currentVersionName: String = "",
    val currentVersionCode: Long = 0L,
    val latestVersion: String? = null,
    val latestTag: String? = null,
    val latestNotes: String? = null,
    val latestPublishedAt: String? = null,
    val assetName: String? = null,
    val assetUrl: String? = null,
    val assetSize: Long = 0L,
    val assetSha256: String? = null,
    val updateAvailable: Boolean = false,
    val downloading: Boolean = false,
    val progress: Float? = null,
    val downloadedBytes: Long = 0L,
    val readyToInstall: Boolean = false,
    val downloadedPath: String? = null,
    val installing: Boolean = false,
    val checkedOnce: Boolean = false,
    val lastCheckedAt: Long? = null,
    val installPermissionGranted: Boolean = true,
    val notificationPermissionGranted: Boolean = true,
    val error: String? = null,
)

/**
 * In-app updater for the side-loaded fork. Checks the fork's GitHub Releases, downloads the newest
 * `OpenCode-Local-*-arm64.apk` into app-private storage, verifies SHA-256 + package name + signing
 * certificate, and hands the APK to Android's PackageInstaller (the system shows the final
 * install/update confirmation). Data/sessions are preserved because the package name and signing
 * key are unchanged.
 */
object AppUpdater {
    private const val REPO = "ZuzeTt/opencode-local"
    private const val RELEASES_URL = "https://api.github.com/repos/$REPO/releases?per_page=30"
    private const val USER_AGENT = "OpenCode-Local-Android"
    private const val PREFS = "app_updater"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val KEY_LAST_NOTIFIED = "last_notified_version"
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_TAG = "app_update"
    private const val AVAILABLE_NOTIFICATION_ID = 4300
    private const val PROGRESS_NOTIFICATION_ID = 4301
    private const val REQUEST_INSTALL_STATUS = 4300
    const val ACTION_INSTALL_STATUS = "ai.opencode.feature.settings.APP_UPDATE_INSTALL_STATUS"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AppUpdateState())
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()
    private val checking = AtomicBoolean(false)
    private val downloading = AtomicBoolean(false)

    /** Parsed `main.version-local.N`; local.N resets when the upstream main version bumps. */
    private data class LocalVersion(
        val name: String,
        val main: List<Int>,
        val local: Long,
    ) : Comparable<LocalVersion> {
        override fun compareTo(other: LocalVersion): Int {
            val parts = maxOf(main.size, other.main.size)
            for (index in 0 until parts) {
                val diff = (main.getOrNull(index) ?: 0).compareTo(other.main.getOrNull(index) ?: 0)
                if (diff != 0) return diff
            }
            return local.compareTo(other.local)
        }
    }

    private data class InstalledVersion(
        val name: String,
        val code: Long,
        val parsed: LocalVersion?,
    )

    private data class ReleaseInfo(
        val tag: String,
        val version: String,
        val parsedVersion: LocalVersion,
        val publishedAt: String?,
        val notes: String?,
        val assetName: String,
        val assetUrl: String,
        val size: Long,
        val sha256: String?,
    )

    fun formatSize(bytes: Long): String = ToolchainManager.formatSize(bytes)

    /** Called from Application start-up; throttled and never throws. */
    fun checkOnStartup(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) return
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
        scope.launch { runCatching { checkInternal(app, notify = true, fromStartup = true) } }
    }

    /** Manual/UI check; updates [state] and (when requested) posts the available-update notification. */
    suspend fun check(context: Context, notify: Boolean = true) {
        checkInternal(context.applicationContext, notify = notify, fromStartup = false)
    }

    /** Starts a check on the updater's own scope so it survives leaving Settings. */
    fun startCheck(context: Context) {
        val app = context.applicationContext
        scope.launch { runCatching { checkInternal(app, notify = true, fromStartup = false) } }
    }

    private suspend fun checkInternal(context: Context, notify: Boolean, fromStartup: Boolean) {
        if (downloading.get()) return
        if (!checking.compareAndSet(false, true)) return
        val current = currentVersion(context)
        _state.update {
            it.copy(
                checking = true,
                error = null,
                currentVersionName = current.name,
                currentVersionCode = current.code,
                installPermissionGranted = canRequestPackageInstalls(context),
                notificationPermissionGranted = canPostNotifications(context),
            )
        }
        try {
            val latest = withContext(Dispatchers.IO) { fetchLatestRelease() }
            val available = if (current.parsed != null) {
                latest.parsedVersion > current.parsed
            } else {
                // Non-local dev builds have no parsed version name; fall back to versionCode.
                latest.parsedVersion.local > current.code
            }
            val dest = apkFile(context, latest.version)
            val downloaded = available && dest.isFile && (latest.sha256 == null || sha256(dest) == latest.sha256.lowercase())
            _state.update {
                it.copy(
                    checking = false,
                    checkedOnce = true,
                    lastCheckedAt = System.currentTimeMillis(),
                    latestVersion = latest.version,
                    latestTag = latest.tag,
                    latestNotes = latest.notes,
                    latestPublishedAt = latest.publishedAt,
                    assetName = latest.assetName,
                    assetUrl = latest.assetUrl,
                    assetSize = latest.size,
                    assetSha256 = latest.sha256,
                    updateAvailable = available,
                    readyToInstall = downloaded,
                    downloadedPath = if (downloaded) dest.absolutePath else null,
                    downloadedBytes = if (downloaded) dest.length() else 0L,
                    error = null,
                )
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            if (notify) {
                if (available && downloaded) {
                    notifyReady(context, latest.version)
                } else if (available) {
                    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    val lastNotified = prefs.getString(KEY_LAST_NOTIFIED, null)
                    if (lastNotified != latest.version) {
                        notifyAvailable(context, latest.version, latest.size)
                        prefs.edit().putString(KEY_LAST_NOTIFIED, latest.version).apply()
                    }
                }
            }
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    checking = false,
                    checkedOnce = true,
                    error = error.message ?: error.javaClass.simpleName,
                )
            }
        } finally {
            checking.set(false)
        }
    }

    private fun currentVersion(context: Context): InstalledVersion {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val name = info.versionName ?: "?"
        return InstalledVersion(name, info.longVersionCode, parseLocalVersion(name))
    }

    private fun fetchLatestRelease(): ReleaseInfo {
        val text = httpGetText(RELEASES_URL)
        val array = json.parseToJsonElement(text).jsonArray
        val releases = array.mapNotNull { element ->
            runCatching { parseRelease(element.jsonObject) }.getOrNull()
        }
        return releases.maxByOrNull { it.parsedVersion }
            ?: throw IllegalStateException("No Android release with an arm64 APK was found")
    }

    private fun parseRelease(obj: JsonObject): ReleaseInfo? {
        val draft = (obj["draft"] as? JsonPrimitive)?.booleanOrNull ?: false
        val prerelease = (obj["prerelease"] as? JsonPrimitive)?.booleanOrNull ?: false
        if (draft || prerelease) return null
        val tag = (obj["tag_name"] as? JsonPrimitive)?.contentOrNull ?: return null
        val assets = (obj["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val asset = assets.firstOrNull { assetObj ->
            val name = (assetObj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            name.startsWith("OpenCode-Local-") && name.endsWith("-arm64.apk")
        } ?: return null
        val assetName = (asset["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val assetVersion = assetName.removePrefix("OpenCode-Local-").removeSuffix("-arm64.apk")
        val version = parseLocalVersion(assetVersion) ?: parseLocalVersion(tag) ?: return null
        val url = (asset["browser_download_url"] as? JsonPrimitive)?.contentOrNull ?: return null
        val size = (asset["size"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        val digest = (asset["digest"] as? JsonPrimitive)?.contentOrNull
            ?.removePrefix("sha256:")?.lowercase()?.takeIf { it.length == 64 }
        return ReleaseInfo(
            tag = tag,
            version = assetVersion,
            parsedVersion = version,
            publishedAt = (obj["published_at"] as? JsonPrimitive)?.contentOrNull,
            notes = (obj["body"] as? JsonPrimitive)?.contentOrNull,
            assetName = assetName,
            assetUrl = url,
            size = size,
            sha256 = digest,
        )
    }

    private fun parseLocalVersion(text: String): LocalVersion? {
        val clean = text.removePrefix("v")
        val match = Regex("""^(\d+(?:\.\d+)*)-local\.(\d+)$""").matchEntire(clean) ?: return null
        val main = match.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
        if (main.isEmpty()) return null
        val local = match.groupValues[2].toLongOrNull() ?: return null
        return LocalVersion(clean, main, local)
    }

    /** Starts a download on the updater's own scope so it continues after leaving Settings. */
    fun startDownload(context: Context) {
        val app = context.applicationContext
        scope.launch { downloadInternal(app) }
    }

    suspend fun download(context: Context) {
        downloadInternal(context.applicationContext)
    }

    /**
     * Downloads (or resumes) the available update APK. Verification happens before [install] is
     * allowed; progress is mirrored to the UI state and a progress notification.
     */
    private suspend fun downloadInternal(app: Context) = withContext(Dispatchers.IO) {
        val current = _state.value
        val url = current.assetUrl ?: return@withContext
        val versionName = current.latestVersion.orEmpty()
        val expectedSha = current.assetSha256?.lowercase()
        val expectedSize = current.assetSize
        if (!current.updateAvailable || url.isEmpty() || versionName.isEmpty()) return@withContext
        if (!downloading.compareAndSet(false, true)) return@withContext
        val dest = apkFile(app, versionName)
        val part = File(dest.parentFile, dest.name + ".part")
        _state.update {
            it.copy(
                downloading = true,
                progress = 0f,
                downloadedBytes = part.takeIf { f -> f.isFile }?.length() ?: 0L,
                readyToInstall = false,
                downloadedPath = null,
                error = null,
                notificationPermissionGranted = canPostNotifications(app),
            )
        }
        cancelNotification(app, AVAILABLE_NOTIFICATION_ID)
        try {
            // A complete leftover .part from an interrupted run can be resumed/verified without network.
            if (part.isFile && expectedSize > 0L && part.length() == expectedSize &&
                expectedSha != null && sha256(part) == expectedSha
            ) {
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                _state.update {
                    it.copy(
                        downloading = false,
                        progress = null,
                        downloadedBytes = dest.length(),
                        readyToInstall = true,
                        downloadedPath = dest.absolutePath,
                    )
                }
                notifyReady(app, versionName)
                return@withContext
            }
            downloadFile(app, url, part, expectedSize, versionName) { written, total ->
                val fraction = if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                _state.update { it.copy(downloadedBytes = written, progress = fraction) }
            }
            if (expectedSha != null) {
                val actual = sha256(part)
                if (actual != expectedSha) {
                    part.delete()
                    throw IllegalStateException("SHA-256 mismatch for update APK")
                }
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            _state.update {
                it.copy(
                    downloading = false,
                    progress = null,
                    downloadedBytes = dest.length(),
                    readyToInstall = true,
                    downloadedPath = dest.absolutePath,
                    error = null,
                    lastCheckedAt = System.currentTimeMillis(),
                )
            }
            cancelNotification(app, PROGRESS_NOTIFICATION_ID)
            notifyReady(app, versionName)
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    downloading = false,
                    progress = null,
                    error = error.message ?: error.javaClass.simpleName,
                )
            }
            cancelNotification(app, PROGRESS_NOTIFICATION_ID)
        } finally {
            downloading.set(false)
        }
    }

    private fun downloadFile(
        context: Context,
        url: String,
        part: File,
        expectedSize: Long,
        versionLabel: String,
        onProgress: (written: Long, total: Long) -> Unit,
    ) {
        var existing = if (part.isFile) part.length() else 0L
        if (expectedSize > 0L && existing >= expectedSize) {
            // Full part but not yet verified (resume path handles the verified case above).
            existing = 0L
            part.delete()
        }
        val connection = openFollowing(url, existing.takeIf { it > 0L })
        try {
            val code = connection.responseCode
            if (code !in listOf(200, 206)) throw IllegalStateException("HTTP $code while downloading update")
            val append = code == 206 && existing > 0L
            if (!append) {
                if (part.exists()) part.delete()
                existing = 0L
            }
            val contentLength = connection.contentLengthLong.takeIf { it > 0L } ?: 0L
            val total = if (expectedSize > 0L) expectedSize else existing + contentLength
            var written = existing
            var lastPercent = -1
            var lastUpdate = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        onProgress(written, total)
                        val now = System.currentTimeMillis()
                        val percent = if (total > 0L) ((written * 100L) / total).toInt().coerceIn(0, 100) else -1
                        if (percent != lastPercent || now - lastUpdate >= 500L) {
                            lastPercent = percent
                            lastUpdate = now
                            if (percent >= 0) {
                                notifyProgress(context, versionLabel, percent, written, total)
                            }
                        }
                    }
                }
            }
            onProgress(written, if (total > 0L) total else written)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Verifies the downloaded APK (package name + current signing certificate + newer versionCode)
     * and starts a PackageInstaller session. Android then shows the system confirmation dialog.
     */
    suspend fun install(context: Context) {
        val app = context.applicationContext
        val current = _state.value
        val path = current.downloadedPath
        if (!current.readyToInstall || path.isNullOrEmpty() || !File(path).isFile) {
            _state.update { it.copy(error = "Update file is not ready") }
            return
        }
        if (current.installing) return
        _state.update {
            it.copy(
                installing = true,
                error = null,
                installPermissionGranted = canRequestPackageInstalls(app),
            )
        }
        try {
            withContext(Dispatchers.IO) {
                val apk = File(path)
                verifyUpdateApk(app, apk)
                if (!canRequestPackageInstalls(app)) {
                    _state.update { it.copy(installing = false, installPermissionGranted = false) }
                    return@withContext
                }
                startInstallerSession(app, apk)
            }
            _state.update { it.copy(installing = false) }
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    installing = false,
                    error = error.message ?: error.javaClass.simpleName,
                )
            }
        }
    }

    /** Starts package verification + PackageInstaller on the updater's own scope. */
    fun startInstall(context: Context) {
        val app = context.applicationContext
        scope.launch { install(app) }
    }

    private fun verifyUpdateApk(context: Context, apk: File) {
        val pm = context.packageManager
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IllegalStateException("Downloaded file is not a valid APK")
        if (archive.packageName != context.packageName) {
            throw IllegalStateException("Update package ${archive.packageName} does not match this app (${context.packageName})")
        }
        val currentInfo = pm.getPackageInfo(context.packageName, flags)
        val currentSigners = signerDigests(currentInfo)
        val archiveSigners = signerDigests(archive)
        if (currentSigners.isEmpty() || archiveSigners.isEmpty() || currentSigners.intersect(archiveSigners).isEmpty()) {
            throw IllegalStateException("Update signing certificate does not match this app")
        }
        if (archive.longVersionCode <= currentInfo.longVersionCode) {
            throw IllegalStateException("Update is not newer than the installed version")
        }
    }

    private fun signerDigests(info: android.content.pm.PackageInfo): Set<String> {
        val signatures = info.signingInfo?.apkContentsSigners.orEmpty()
        return signatures.map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun startInstallerSession(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apk.length())
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0, apk.length()).use { output ->
                FileInputStream(apk).use { input -> input.copyTo(output, 256 * 1024) }
                session.fsync(output)
            }
            val statusIntent = Intent(context, AppUpdateInstallReceiver::class.java).apply {
                action = ACTION_INSTALL_STATUS
                putExtra(EXTRA_VERSION, _state.value.latestVersion.orEmpty())
            }
            val pending = PendingIntent.getBroadcast(
                context,
                REQUEST_INSTALL_STATUS,
                statusIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        } catch (error: Exception) {
            runCatching { session.close() }
            runCatching { installer.abandonSession(sessionId) }
            throw error
        } finally {
            runCatching { session.close() }
        }
    }

    /** Called by [AppUpdateInstallReceiver] with the PackageInstaller callback status. */
    internal fun onInstallStatus(context: Context, status: Int, message: String?) {
        val app = context.applicationContext
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                _state.update { it.copy(installing = false) }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                cancelNotification(app, PROGRESS_NOTIFICATION_ID)
                cancelNotification(app, AVAILABLE_NOTIFICATION_ID)
                val path = _state.value.downloadedPath
                _state.update {
                    it.copy(
                        installing = false,
                        readyToInstall = false,
                        downloadedPath = null,
                        downloadedBytes = 0L,
                        error = null,
                    )
                }
                runCatching { if (!path.isNullOrEmpty()) File(path).delete() }
            }
            else -> {
                _state.update {
                    it.copy(
                        installing = false,
                        error = message ?: app.getString(R.string.settings_updates_install_failed, status.toString()),
                    )
                }
            }
        }
    }

    fun refreshPermissions(context: Context) {
        val app = context.applicationContext
        _state.update {
            it.copy(
                installPermissionGranted = canRequestPackageInstalls(app),
                notificationPermissionGranted = canPostNotifications(app),
            )
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.packageManager.canRequestPackageInstalls() else true

    fun openInstallPermissionSettings(context: Context) {
        val app = context.applicationContext
        val intent = Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }.onFailure {
            runCatching { app.startActivity(Intent(AndroidSettings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun openNotificationSettings(context: Context) {
        val app = context.applicationContext
        val intent = Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, app.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }.onFailure {
            runCatching { app.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    private fun apkFile(context: Context, version: String): File {
        val safe = version.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        return File(File(context.filesDir, "updates").apply { mkdirs() }, "update-$safe.apk")
    }

    private fun httpGetText(url: String): String {
        val connection = openFollowing(url, null, "application/vnd.github+json")
        try {
            if (connection.responseCode != 200) {
                throw IllegalStateException("GitHub API HTTP ${connection.responseCode}")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun openFollowing(url: String, rangeStart: Long?, accept: String? = null): HttpURLConnection {
        var current = URL(url)
        repeat(6) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Cache-Control", "no-cache")
                if (accept != null) setRequestProperty("Accept", accept)
                if (rangeStart != null && rangeStart > 0L) setRequestProperty("Range", "bytes=$rangeStart-")
                connect()
            }
            val code = connection.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location") ?: throw IllegalStateException("Redirect without Location")
                connection.disconnect()
                current = URL(current, location)
                return@repeat
            }
            return connection
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // --- notifications ---

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.settings_updates_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun launchAppIntent(context: Context): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent().setClassName(context.packageName, "ai.opencode.app.MainActivity")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    @SuppressLint("MissingPermission")
    private fun notifyAvailable(context: Context, version: String, size: Long) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val text = context.getString(
            R.string.settings_updates_notification_available_text,
            version,
            formatSize(size),
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_app_update)
            .setContentTitle(context.getString(R.string.settings_updates_notification_available_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(launchAppIntent(context))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_TAG, AVAILABLE_NOTIFICATION_ID, notification)
    }

    @SuppressLint("MissingPermission")
    private fun notifyProgress(context: Context, version: String, percent: Int, written: Long, total: Long) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val text = context.getString(
            R.string.settings_updates_notification_progress_text,
            version,
            percent,
            formatSize(written),
            formatSize(total),
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_app_update)
            .setContentTitle(context.getString(R.string.settings_updates_notification_progress_title))
            .setContentText(text)
            .setContentIntent(launchAppIntent(context))
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_TAG, PROGRESS_NOTIFICATION_ID, notification)
    }

    @SuppressLint("MissingPermission")
    private fun notifyReady(context: Context, version: String) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val text = context.getString(R.string.settings_updates_notification_ready_text, version)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_app_update)
            .setContentTitle(context.getString(R.string.settings_updates_notification_ready_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(launchAppIntent(context))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_TAG, AVAILABLE_NOTIFICATION_ID, notification)
    }

    private fun cancelNotification(context: Context, id: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, id) }
    }

    internal const val EXTRA_VERSION = "version"
}

/** PackageInstaller callback receiver for [AppUpdater]. */
class AppUpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AppUpdater.ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                AppUpdater.onInstallStatus(context, status, message)
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                }
            }
            else -> AppUpdater.onInstallStatus(context, status, message)
        }
    }
}
