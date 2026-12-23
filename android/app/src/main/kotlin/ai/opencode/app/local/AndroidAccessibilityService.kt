package ai.opencode.app.local

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** Minimal accessibility service used by the android_ui_* MCP tools (dump/tap/swipe/type). */
class AndroidAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: AndroidAccessibilityService? = null
            private set
    }
}
