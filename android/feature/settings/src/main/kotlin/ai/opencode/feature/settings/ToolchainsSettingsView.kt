package ai.opencode.feature.settings

import android.widget.Toast
import ai.opencode.core.ui.OpenCodeErrorText
import ai.opencode.core.ui.OpenCodeTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.opencode.core.sharing.SharedKeys
import ai.opencode.core.sharing.shared
import kotlinx.coroutines.launch

/** Settings › Toolchains: optional self-built compilers downloaded from the toolchains repository. */
@Composable
fun ToolchainsSettingsView(store: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by ToolchainManager.state.collectAsState()
    LaunchedEffect(Unit) { ToolchainManager.loadManifest(context) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationsAllowed by remember { mutableStateOf(ToolchainNotifier.canPostNotifications(context)) }
    var storageRefresh by remember { mutableStateOf(0) }
    var verifyReport by remember { mutableStateOf<ToolchainVerifyReport?>(null) }
    val autoCleanup by remember { shared(SharedKeys.autoCleanupEnabled).flow }.collectAsState()
    val cleanupLast = remember(storageRefresh) { AutoCleanup.lastRun(context) }
    val storage = remember(storageRefresh, state.packs) {
        runCatching { ToolchainManager.storageInfo(context) }.getOrNull()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsAllowed = ToolchainNotifier.canPostNotifications(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val loadingText = stringResource(R.string.settings_toolchains_loading)
    val emptyText = stringResource(R.string.settings_toolchains_empty)
    val retryText = stringResource(R.string.settings_toolchains_retry)
    val downloadText = stringResource(R.string.settings_toolchains_download)
    val updateText = stringResource(R.string.settings_toolchains_update)
    val removeText = stringResource(R.string.settings_toolchains_remove)
    val downloadingText = stringResource(R.string.settings_toolchains_downloading)
    val installingText = stringResource(R.string.settings_toolchains_installing)
    val installedFormat = stringResource(R.string.settings_toolchains_installed)
    val infoFormat = stringResource(R.string.settings_toolchains_info)
    val loadErrorText = state.error?.takeIf { state.packs.isEmpty() }?.let {
        stringResource(R.string.settings_toolchains_failed, it)
    }
    val inlineErrorText = state.error?.takeIf { state.packs.isNotEmpty() }?.let {
        stringResource(R.string.settings_toolchains_failed, it)
    }
    val notificationsDisabledText = stringResource(R.string.settings_toolchains_notifications_disabled)
    val storageFreeTitle = stringResource(R.string.settings_toolchains_storage_free)
    val storageUsedTitle = stringResource(R.string.settings_toolchains_storage_used)
    val clearCachesText = stringResource(R.string.settings_toolchains_clear_caches)
    val resources = LocalResources.current
    val updateAllText = stringResource(R.string.settings_toolchains_update_all)
    val updateAllCount = resources.getString(R.string.settings_toolchains_update_all_count, ToolchainManager.updateCount())
    val verifyAllText = stringResource(R.string.settings_toolchains_verify_all)
    val verifyAllSummary = verifyReport?.let { report ->
        if (report.checked == 0) resources.getString(R.string.settings_toolchains_verify_none)
        else if (report.ok) resources.getString(R.string.settings_toolchains_verify_ok, report.checked)
        else resources.getString(
            R.string.settings_toolchains_verify_failed,
            report.failures.joinToString("; ") { "${it.title}: ${it.message.orEmpty()}" },
        )
    }
    val autoCleanupTitle = stringResource(R.string.settings_toolchains_auto_cleanup)
    val autoCleanupLast = if (cleanupLast.ran) resources.getString(R.string.settings_toolchains_auto_cleanup_last, cleanupLast.summary) else null
    val installedCount = state.packs.count { it.installed }
    val updatableCount = state.packs.count { it.installed && it.installedVersion != it.pack.version }

    SettingsPageScaffold(title = stringResource(R.string.settings_toolchains_title), store = store) {
        when {
            state.loading && state.packs.isEmpty() -> settingsSection(key = "toolchains-loading") {
                SettingsValueRow(loadingText, "")
            }
            state.error != null && state.packs.isEmpty() -> settingsSection(
                key = "toolchains-error",
                footer = footerText(loadErrorText.orEmpty()),
            ) {
                SettingsButtonRow(retryText, onClick = { scope.launch { ToolchainManager.loadManifest(context) } })
            }
            state.loaded && state.packs.isEmpty() -> settingsSection(key = "toolchains-empty") {
                SettingsValueRow(emptyText, "")
            }
        }
        inlineErrorText?.let {
            settingsSection(key = "toolchains-error-inline", footer = footerText(it)) {
                SettingsButtonRow(retryText, onClick = { scope.launch { ToolchainManager.loadManifest(context) } })
            }
        }
        if (!notificationsAllowed) {
            settingsSection(key = "toolchains-notifications", footer = footerText(notificationsDisabledText)) {
                SettingsButtonRow(
                    stringResource(R.string.settings_updates_open_notification_settings),
                    onClick = { AppUpdater.openNotificationSettings(context) },
                )
            }
        }
        storage?.let { info ->
            settingsSection(
                key = "toolchains-storage",
                footer = autoCleanupLast?.let { last -> { SettingsFooterText(last) } },
            ) {
                SettingsValueRow(
                    storageFreeTitle,
                    stringResource(
                        R.string.settings_toolchains_storage_free_value,
                        ToolchainManager.formatSize(info.freeBytes),
                        ToolchainManager.formatSize(info.totalBytes),
                    ),
                )
                SettingsDivider(inset = true)
                SettingsValueRow(
                    storageUsedTitle,
                    stringResource(
                        R.string.settings_toolchains_storage_used_value,
                        ToolchainManager.formatSize(info.packsBytes),
                        ToolchainManager.formatSize(info.cacheBytes + info.downloadsBytes),
                    ),
                )
                SettingsDivider(inset = true)
                SettingsButtonRow(
                    clearCachesText,
                    onClick = {
                        scope.launch {
                            val freed = ToolchainManager.clearCaches(context)
                            storageRefresh++
                            Toast.makeText(
                                context,
                                resources.getString(R.string.settings_toolchains_caches_cleared, ToolchainManager.formatSize(freed)),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
                SettingsDivider(inset = true)
                SettingsToggleRow(
                    title = autoCleanupTitle,
                    checked = autoCleanup,
                    onCheckedChange = { store.send(SettingsFeature.Action.Settings(HomeSettingsFeature.Action.AutoCleanupChanged(it))) },
                    symbol = "trash",
                )
            }
        }
        if (state.loaded && installedCount > 0) {
            settingsSection(
                key = "toolchains-actions",
                footer = verifyAllSummary?.let { summary -> { SettingsFooterText(summary) } },
            ) {
                SettingsButtonRow(
                    if (updatableCount > 0) updateAllCount else updateAllText,
                    enabled = updatableCount > 0,
                    onClick = {
                        val started = ToolchainManager.updateAllAsync(context)
                        val message = resources.getString(R.string.settings_toolchains_update_all_started, started)
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    },
                )
                SettingsDivider(inset = true)
                SettingsButtonRow(
                    verifyAllText,
                    enabled = !state.packs.any { it.busy },
                    onClick = {
                        scope.launch {
                            val report = ToolchainManager.verifyAll(context)
                            verifyReport = report
                            storageRefresh++
                            val message = when {
                                report.checked == 0 -> resources.getString(R.string.settings_toolchains_verify_none)
                                report.ok -> resources.getString(R.string.settings_toolchains_verify_ok, report.checked)
                                else -> resources.getString(
                                    R.string.settings_toolchains_verify_failed,
                                    report.failures.joinToString("; ") { "${it.title}: ${it.message.orEmpty()}" },
                                )
                            }
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    },
                )
            }
        }
        if (state.packs.isNotEmpty()) {
            // All packs fit into one compact card: title + one status/version line + one action.
            settingsSection(key = "toolchains-list") {
                state.packs.forEachIndexed { index, status ->
                    val pack = status.pack
                    val installedCurrent = status.installed && status.installedVersion == pack.version
                    val summary = when {
                        status.busy -> {
                            val label = if (status.progress != null) downloadingText else installingText
                            status.progress?.let { "$label ${(it * 100).toInt()}%" } ?: label
                        }
                        installedCurrent -> {
                            val installed = installedFormat.format(status.installedVersion.orEmpty())
                            "$installed · ${ToolchainManager.formatSize(status.installedBytes)}"
                        }
                        else -> infoFormat.format(pack.version, ToolchainManager.formatSize(pack.size))
                    }
                    SettingsRowFrame {
                        SettingsRowText(pack.title, summary, Modifier.weight(1f), summaryLines = 1)
                        when {
                            status.busy -> Unit
                            installedCurrent -> Text(
                                removeText,
                                style = SettingsText.title,
                                color = OpenCodeTheme.colors.destructive,
                                modifier = Modifier
                                    .clickable(role = Role.Button) {
                                        scope.launch { ToolchainManager.remove(context, pack.id) }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                            )
                            else -> Text(
                                if (status.installed) updateText else downloadText,
                                style = SettingsText.title,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable(role = Role.Button) {
                                        ToolchainManager.installAsync(context, pack)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                            )
                        }
                    }
                    status.error?.let { error ->
                        SettingsDivider(inset = true)
                        SettingsRowFrame {
                            OpenCodeErrorText(error, style = SettingsText.summary)
                        }
                    }
                    if (index < state.packs.lastIndex) SettingsDivider()
                }
            }
        }
    }
}
