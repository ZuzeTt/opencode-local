package ai.opencode.app.local

import android.service.notification.NotificationListenerService

/** Keeps a reference to the enabled listener so the MCP tools can read active notifications. */
class AndroidNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: AndroidNotificationListener? = null
            private set
    }
}
