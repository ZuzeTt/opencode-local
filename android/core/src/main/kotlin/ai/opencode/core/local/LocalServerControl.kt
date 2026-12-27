package ai.opencode.core.local

import android.content.Context

/**
 * App-level hooks for the local OpenCode server process, installed by [OpenCodeApplication] and
 * used by settings features (backup/restore, diagnostics) without depending on the app module.
 */
object LocalServerControl {
    @Volatile var stop: ((Context) -> Unit)? = null
    @Volatile var start: ((Context) -> Unit)? = null
    @Volatile var restartApp: ((Context) -> Unit)? = null

    fun stopServer(context: Context) {
        runCatching { stop?.invoke(context.applicationContext) }
    }

    fun startServer(context: Context) {
        runCatching { start?.invoke(context.applicationContext) }
    }

    fun restartApp(context: Context) {
        restartApp?.invoke(context.applicationContext)
    }
}
