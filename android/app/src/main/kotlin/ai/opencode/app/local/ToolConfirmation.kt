package ai.opencode.app.local

import ai.opencode.app.R
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * User confirmation gate for side-effecting `android_*` tools. The MCP bridge runs on a worker
 * thread; it launches [ToolConfirmationActivity] (a small system dialog on top of the app) and
 * blocks until the user allows/denies the action or the timeout expires. Denial/timeout fails the
 * tool call instead of acting.
 */
object ToolConfirmation {
    /** Tools that change phone state, send data, open external UIs, or control other apps. */
    val DANGEROUS_TOOLS: Set<String> = setOf(
        "clipboard_set",
        "notify",
        "open_url",
        "launch_app",
        "share_text",
        "open_settings",
        "media_control",
        "vibrate",
        "tts_speak",
        "tts_stop",
        "torch",
        "sms_send",
        "ui_tap",
        "ui_swipe",
        "ui_type",
    )

    private const val CONFIRM_TIMEOUT_SECONDS = 90L
    private const val EXTRA_ID = "ai.opencode.app.local.CONFIRM_ID"

    private class Pending(
        val toolName: String,
        val summary: String,
        val latch: CountDownLatch = CountDownLatch(1),
        val approved: AtomicBoolean = AtomicBoolean(false),
        val resolved: AtomicBoolean = AtomicBoolean(false),
    )

    private val pending = ConcurrentHashMap<String, Pending>()

    fun requiresConfirmation(name: String): Boolean = name in DANGEROUS_TOOLS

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
        val id = UUID.randomUUID().toString()
        val summary = summarize(name, args)
        val request = Pending(name, summary)
        pending[id] = request
        val intent = Intent(context, ToolConfirmationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_ID, id)
        try {
            context.startActivity(intent)
        } catch (error: Exception) {
            pending.remove(id)
            throw ToolException("Could not show confirmation dialog for android_$name: ${error.message ?: error.javaClass.simpleName}")
        }
        val decided = try {
            request.latch.await(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } finally {
            pending.remove(id)
        }
        if (!decided) throw ToolException("Confirmation timed out for android_$name (no response from user)")
        if (!request.approved.get()) throw ToolException("User denied confirmation for android_$name")
    }

    internal fun requestInfo(id: String): Pair<String, String>? =
        pending[id]?.let { it.toolName to it.summary }

    internal fun resolve(id: String, allow: Boolean) {
        val request = pending[id] ?: return
        if (request.resolved.compareAndSet(false, true)) {
            request.approved.set(allow)
            request.latch.countDown()
        }
    }

    /** Extracts a request id from an activity intent. */
    internal fun idFromIntent(intent: Intent?): String? = intent?.getStringExtra(EXTRA_ID)
}

/** Small dialog activity that asks the user to allow one dangerous phone tool call. */
class ToolConfirmationActivity : ComponentActivity() {
    private var requestId: String? = null
    private var resolved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = ToolConfirmation.idFromIntent(intent)
        val info = requestId?.let { ToolConfirmation.requestInfo(it) }
        if (info == null) {
            finish()
            return
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.tool_confirm_title, "android_${info.first}"))
            .setMessage(getString(R.string.tool_confirm_message, info.second))
            .setPositiveButton(R.string.tool_confirm_allow) { _, _ -> resolve(true) }
            .setNegativeButton(R.string.tool_confirm_deny) { _, _ -> resolve(false) }
            .setOnCancelListener { resolve(false) }
            .create()
        dialog.setOnDismissListener { if (!resolved) resolve(false) }
        dialog.show()
    }

    private fun resolve(allow: Boolean) {
        if (resolved) return
        resolved = true
        requestId?.let { ToolConfirmation.resolve(it, allow) }
        finish()
    }
}
