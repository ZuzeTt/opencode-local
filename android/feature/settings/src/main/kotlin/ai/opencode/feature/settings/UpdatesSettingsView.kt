package ai.opencode.feature.settings

import ai.opencode.core.ui.OpenCodeErrorText
import ai.opencode.core.ui.OpenCodeTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import ai.opencode.core.sharing.SharedKeys
import ai.opencode.core.sharing.shared
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Settings › Updates: checks the fork's GitHub Releases, downloads the next APK with progress,
 * verifies it and hands it to Android's PackageInstaller. The system always shows the final
 * install confirmation; data and sessions stay intact because package name and signing key match.
 */
@Composable
fun UpdatesSettingsView(store: SettingsStore) {
    val context = LocalContext.current
    val state by AppUpdater.state.collectAsState()
    val autoCheck by remember { shared(SharedKeys.updateCheckOnStartup).flow }.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) AppUpdater.refreshPermissions(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        AppUpdater.refreshPermissions(context)
    }

    val current = AppVersion.current
    val status = when {
        state.checking -> stringResource(R.string.settings_updates_status_checking)
        state.downloading -> stringResource(R.string.settings_updates_status_downloading)
        state.installing -> stringResource(R.string.settings_updates_status_installing)
        state.readyToInstall -> stringResource(R.string.settings_updates_status_ready)
        state.updateAvailable -> stringResource(R.string.settings_updates_status_available)
        state.error != null -> stringResource(R.string.settings_updates_status_idle)
        state.checkedOnce -> stringResource(R.string.settings_updates_status_up_to_date)
        else -> stringResource(R.string.settings_updates_status_idle)
    }
    val busy = state.checking || state.downloading || state.installing
    val progress = state.progress?.coerceIn(0f, 1f)
    val appHeader = stringResource(R.string.settings_updates_header)
    val installPermissionHeader = stringResource(R.string.settings_updates_install_permission_header)
    val installPermissionFooter = stringResource(R.string.settings_updates_install_permission_footer)
    val installPermissionButton = stringResource(R.string.settings_updates_open_install_settings)
    val notificationHeader = stringResource(R.string.settings_updates_notification_header)
    val notificationFooter = stringResource(R.string.settings_updates_notification_footer)
    val notificationButton = stringResource(R.string.settings_updates_open_notification_settings)
    val autoCheckTitle = stringResource(R.string.settings_updates_auto_check)
    val autoCheckFooter = stringResource(R.string.settings_updates_auto_check_footer)

    SettingsPageScaffold(title = stringResource(R.string.settings_updates_title), store = store) {
        settingsSection(
            key = "updates-app",
            header = appHeader,
            footer = footerText(autoCheckFooter),
        ) {
            SettingsValueRow(
                stringResource(R.string.settings_updates_current_version),
                stringResource(R.string.settings_updates_current_value, current.version, current.build),
            )
            state.latestVersion?.let { latest ->
                SettingsDivider(inset = true)
                SettingsValueRow(stringResource(R.string.settings_updates_latest_version), latest)
            }
            SettingsDivider(inset = true)
            SettingsValueRow(stringResource(R.string.settings_updates_status), status)

            if (state.checking || state.downloading) {
                SettingsDivider(inset = true)
                SettingsRowFrame {
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(vertical = 4.dp),
                    ) {
                        if (state.downloading) {
                            Text(
                                stringResource(R.string.settings_updates_downloading),
                                style = SettingsText.title,
                            )
                            Spacer(Modifier.height(8.dp))
                            if (progress != null) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.height(6.dp))
                            val percent = ((progress ?: 0f) * 100f).toInt().coerceIn(0, 100)
                            Text(
                                stringResource(
                                    R.string.settings_updates_progress,
                                    percent,
                                    AppUpdater.formatSize(state.downloadedBytes),
                                    AppUpdater.formatSize(state.assetSize),
                                ),
                                style = SettingsText.summary,
                                color = OpenCodeTheme.colors.secondaryText,
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            SettingsDivider(inset = true)
            SettingsToggleRow(
                title = autoCheckTitle,
                checked = autoCheck,
                onCheckedChange = { shared(SharedKeys.updateCheckOnStartup).set(it) },
            )

            SettingsDivider(inset = true)
            SettingsButtonRow(
                stringResource(R.string.settings_updates_check),
                onClick = { AppUpdater.startCheck(context) },
                enabled = !busy,
            )

            if (state.updateAvailable && !state.readyToInstall && !state.downloading) {
                SettingsDivider(inset = true)
                SettingsButtonRow(
                    stringResource(R.string.settings_updates_download, AppUpdater.formatSize(state.assetSize)),
                    onClick = { AppUpdater.startDownload(context) },
                    enabled = !busy,
                )
            }
            if (state.readyToInstall) {
                SettingsDivider(inset = true)
                SettingsButtonRow(
                    stringResource(R.string.settings_updates_install),
                    onClick = { AppUpdater.startInstall(context) },
                    enabled = !state.installing,
                )
            }
        }

        state.error?.let { error ->
            settingsSection(key = "updates-error") {
                SettingsRowFrame {
                    OpenCodeErrorText(error, Modifier.weight(1f), style = SettingsText.summary)
                }
            }
        }

        if (!state.installPermissionGranted) {
            settingsSection(
                key = "updates-install-permission",
                header = installPermissionHeader,
                footer = footerText(installPermissionFooter),
            ) {
                SettingsButtonRow(
                    installPermissionButton,
                    onClick = { AppUpdater.openInstallPermissionSettings(context) },
                )
            }
        }

        if (!state.notificationPermissionGranted) {
            settingsSection(
                key = "updates-notification-permission",
                header = notificationHeader,
                footer = footerText(notificationFooter),
            ) {
                SettingsButtonRow(
                    notificationButton,
                    onClick = { AppUpdater.openNotificationSettings(context) },
                )
            }
        }

    }
}
