package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.core.sharing.SharedKeys
import ai.opencode.core.sharing.shared
import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * User confirmation gate for the destructive `android_*` tools. The MCP bridge runs on a worker
 * thread; the gate posts a high-priority full-screen-intent notification and blocks until the
 * user chooses Allow once / Allow for this session / Deny in [ToolConfirmationActivity] or the
 * timeout expires. Denial, timeout or inability to show the notification fails the tool call
 * instead of acting.
 *
 * Only one request is shown at a time; further calls queue in FIFO order and the next
 * notification is posted as soon as the active dialog resolves. "Allow for this session" is kept
 * in memory per tool name and is lost when the app process restarts.
 */
object ToolConfirmation {
    /** Phone state changing/communication tools that require explicit user approval. */
    val DANGEROUS_TOOLS: Set<String> = setOf(
        "sms_send",
        "ui_tap",
        "ui_swipe",
        "ui_type",
    )

    private const val CONFIRM_TIMEOUT_SECONDS = 90L
    private const val EXTRA_ID = "ai.opencode.app.local.CONFIRM_ID"
    private const val CHANNEL_ID = "tool_confirmations"
    private const val NOTIFICATION_TAG = "tool_confirmation"
    private const val NOTIFICATION_ID = 4100

    private class Pending(
        val toolName: String,
        val summary: String,
        val latch: CountDownLatch = CountDownLatch(1),
        val approved: AtomicBoolean = AtomicBoolean(false),
        val resolved: AtomicBoolean = AtomicBoolean(false),
        val error: AtomicReference<String?> = AtomicReference(null),
    )

    private val lock = Any()
    private val pending = ConcurrentHashMap<String, Pending>()
    private val queue = ArrayDeque<String>()
    private var activeId: String? = null

    /** Tools the user allowed "for this session" (process lifetime only). */
    private val allowedForSession: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun requiresConfirmation(name: String): Boolean = name in DANGEROUS_TOOLS

    /** Settings › Phone tools › Confirm dangerous tools. On by default. */
    fun isEnabled(): Boolean =
        runCatching { shared(SharedKeys.toolConfirmationEnabled).value }.getOrDefault(true)

    internal fun resetForTests() {
        synchronized(lock) {
            pending.clear()
            queue.clear()
            activeId = null
        }
        allowedForSession.clear()
    }

    internal fun allowForSessionForTests(name: String) {
        allowedForSession.add(name)
    }

    internal fun isAllowedForSession(name: String): Boolean = name in allowedForSession

    internal fun summarize(name: String, args: JsonObject): String {
        val keys = listOf(
            "address", "text", "url", "package", "screen", "action", "stream", "title",
            "level", "x", "y", "x1", "y1", "x2", "y2", "on", "duration_ms",
        )
        val parts = keys.mapNotNull { key ->
            (args[key] as? JsonPrimitive)?.content?.let { value -> "$key=${value.take(160)}" }
        }
        val tail = if (parts.isEmpty()) "(no arguments)" else parts.joinToString(", ")
        return "android_$name\n$tail"
    }

    fun requireApproval(context: Context, name: String, args: JsonObject) {
        if (!requiresConfirmation(name)) return
        if (!isEnabled()) return
        if (name in allowedForSession) return

        val app = context.applicationContext
        confirmationBlocker(app)?.let { reason ->
            throw ToolException("Could not show confirmation for android_$name: $reason")
        }

        val id = UUID.randomUUID().toString()
        val request = Pending(name, summarize(name, args))
        pending[id] = request
        synchronized(lock) { queue.addLast(id) }
        presentNext(app)

        val decided = try {
            request.latch.await(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } finally {
            removeRequest(app, id)
        }
        request.error.get()?.let { throw ToolException(it) }
        if (!decided) throw ToolException("Confirmation timed out for android_$name (no response from user)")
        if (!request.approved.get()) throw ToolException("User denied confirmation for android_$name")
    }

    /** Posts the notification for the next queued request, if no request is active. */
    private fun presentNext(context: Context) {
        var nextId: String? = null
        var next: Pending? = null
        synchronized(lock) {
            if (activeId != null) return
            while (queue.isNotEmpty()) {
                val candidate = queue.removeFirst()
                val request = pending[candidate] ?: continue
                if (request.resolved.get()) continue
                activeId = candidate
                nextId = candidate
                next = request
                break
            }
        }
        val id = nextId ?: return
        val request = next ?: return
        try {
            postNotification(context, id, request.toolName, request.summary)
        } catch (error: Throwable) {
            failRequest(id, "Could not show confirmation dialog for android_${request.toolName}: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun removeRequest(context: Context, id: String) {
        val cancelNotification: Boolean
        synchronized(lock) {
            pending.remove(id)
            queue.remove(id)
            cancelNotification = activeId == id
            if (cancelNotification) activeId = null
        }
        if (cancelNotification) {
            runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, NOTIFICATION_ID) }
        }
        presentNext(context)
    }

    private fun failRequest(id: String, message: String) {
        val request = pending[id] ?: return
        if (request.resolved.compareAndSet(false, true)) {
            request.error.set(message)
            request.latch.countDown()
        }
    }

    private fun confirmationBlocker(context: Context): String? {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return "notification permission is not granted"
        }
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return "notification service unavailable"
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return "notifications are disabled"
        }
        if (Build.VERSION.SDK_INT >= 34 && !manager.canUseFullScreenIntent()) {
            return "full-screen notifications are not allowed (open Settings → Phone tools → Allow full-screen confirmations)"
        }
        return null
    }

    private fun ensureChannel(context: Context, manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.tool_confirm_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.tool_confirm_channel_description)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission") // POST_NOTIFICATIONS and notifications-enabled are checked in confirmationBlocker.
    private fun postNotification(context: Context, id: String, toolName: String, summary: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: throw IllegalStateException("notification service unavailable")
        ensureChannel(context, manager)
        val intent = Intent(context, ToolConfirmationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_ID, id)
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val line = summary.replace('\n', ' ')
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_local_server)
            .setContentTitle(context.getString(R.string.tool_confirm_title, "android_$toolName"))
            .setContentText(line)
            .setStyle(NotificationCompat.BigTextStyle().bigText(line))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setFullScreenIntent(pendingIntent, true)
            .setContentIntent(pendingIntent)
            .setTimeoutAfter(CONFIRM_TIMEOUT_SECONDS * 1000L)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_TAG, NOTIFICATION_ID, notification)
        // While the screen is on and unlocked Android intentionally does not auto-launch a
        // full-screen intent (it is suppressed and would only show a heads-up). Sending the same
        // notification PendingIntent explicitly, while the notification service allowlists it,
        // brings up the confirmation dialog even when the app is in the background.
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val screenOnUnlocked = power?.isInteractive != false && keyguard?.isKeyguardLocked != true
        if (screenOnUnlocked) {
            runCatching { pendingIntent.send() }
        }
    }

    internal fun requestInfo(id: String): Pair<String, String>? =
        pending[id]?.let { it.toolName to it.summary }

    internal fun resolve(id: String, allow: Boolean, allowForSession: Boolean = false) {
        val request = pending[id] ?: return
        if (request.resolved.compareAndSet(false, true)) {
            if (allow && allowForSession) allowedForSession.add(request.toolName)
            request.approved.set(allow)
            request.latch.countDown()
        }
    }

    /** Extracts a request id from an activity intent. */
    internal fun idFromIntent(intent: Intent?): String? = intent?.getStringExtra(EXTRA_ID)
}

/**
 * Dialog activity launched by the confirmation notification's full-screen intent. It is
 * singleTop and handles [onNewIntent] so a queued request can reuse the same instance instead of
 * stacking activities.
 */
class ToolConfirmationActivity : ComponentActivity() {
    private var requestId: String? = null
    private var resolved = false
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!showRequest(intent)) return
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showRequest(intent)
    }

    override fun onDestroy() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }

    /** Shows the request carried by [intent]; returns false when the activity finished. */
    private fun showRequest(intent: Intent?): Boolean {
        val id = ToolConfirmation.idFromIntent(intent)
        val info = id?.let { ToolConfirmation.requestInfo(it) }
        if (id == null || info == null) {
            if (!isFinishing) finish()
            return false
        }
        if (id == requestId && dialog?.isShowing == true) return true
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        requestId = id
        resolved = false
        val built = AlertDialog.Builder(this)
            .setTitle(getString(R.string.tool_confirm_title, "android_${info.first}"))
            .setMessage(getString(R.string.tool_confirm_message, info.second))
            .setPositiveButton(R.string.tool_confirm_allow) { _, _ -> resolve(true, allowForSession = false) }
            .setNeutralButton(R.string.tool_confirm_allow_session) { _, _ -> resolve(true, allowForSession = true) }
            .setNegativeButton(R.string.tool_confirm_deny) { _, _ -> resolve(false, allowForSession = false) }
            .setOnCancelListener { resolve(false, allowForSession = false) }
            .create()
        built.setOnDismissListener { if (!resolved) resolve(false, allowForSession = false) }
        dialog = built
        built.show()
        return true
    }

    private fun resolve(allow: Boolean, allowForSession: Boolean) {
        if (resolved) return
        resolved = true
        requestId?.let { ToolConfirmation.resolve(it, allow, allowForSession) }
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        finish()
    }
}
