package ai.opencode.feature.settings

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Background notifications for toolchain pack downloads/installs. Each pack uses its own tag so
 * concurrent downloads (including dependencies) show independent progress notifications.
 */
@SuppressLint("MissingPermission")
object ToolchainNotifier {
    private const val CHANNEL_ID = "toolchain_downloads"
    private const val NOTIFICATION_ID = 4400
    private const val TAG_PREFIX = "toolchain:"

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun downloading(context: Context, pack: ToolchainPack, fraction: Float) {
        val app = context.applicationContext
        if (!canPostNotifications(app)) return
        ensureChannel(app)
        val percent = (fraction.coerceIn(0f, 1f) * 100f).toInt()
        val text = app.getString(
            R.string.settings_toolchains_notification_downloading_text,
            percent,
            ToolchainManager.formatSize(pack.size),
        )
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_toolchain_download)
            .setContentTitle(app.getString(R.string.settings_toolchains_notification_downloading_title, pack.title))
            .setContentText(text)
            .setContentIntent(launchAppIntent(app))
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()
        NotificationManagerCompat.from(app).notify(tag(pack.id), NOTIFICATION_ID, notification)
    }

    fun installing(context: Context, pack: ToolchainPack) {
        val app = context.applicationContext
        if (!canPostNotifications(app)) return
        ensureChannel(app)
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_toolchain_download)
            .setContentTitle(app.getString(R.string.settings_toolchains_notification_installing_title, pack.title))
            .setContentText(app.getString(R.string.settings_toolchains_notification_installing_text))
            .setContentIntent(launchAppIntent(app))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()
        NotificationManagerCompat.from(app).notify(tag(pack.id), NOTIFICATION_ID, notification)
    }

    fun installed(context: Context, pack: ToolchainPack) {
        val app = context.applicationContext
        if (!canPostNotifications(app)) return
        ensureChannel(app)
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_toolchain_download)
            .setContentTitle(app.getString(R.string.settings_toolchains_notification_installed_title, pack.title))
            .setContentText(app.getString(R.string.settings_toolchains_notification_installed_text, pack.version))
            .setContentIntent(launchAppIntent(app))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(app).notify(tag(pack.id), NOTIFICATION_ID, notification)
    }

    fun failed(context: Context, pack: ToolchainPack, error: String) {
        val app = context.applicationContext
        if (!canPostNotifications(app)) return
        ensureChannel(app)
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_toolchain_download)
            .setContentTitle(app.getString(R.string.settings_toolchains_notification_failed_title, pack.title))
            .setContentText(error)
            .setStyle(NotificationCompat.BigTextStyle().bigText(error))
            .setContentIntent(launchAppIntent(app))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(app).notify(tag(pack.id), NOTIFICATION_ID, notification)
    }

    fun cancel(context: Context, packId: String) {
        runCatching { NotificationManagerCompat.from(context.applicationContext).cancel(tag(packId), NOTIFICATION_ID) }
    }

    private fun tag(packId: String): String = TAG_PREFIX + packId

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.settings_toolchains_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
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
}
