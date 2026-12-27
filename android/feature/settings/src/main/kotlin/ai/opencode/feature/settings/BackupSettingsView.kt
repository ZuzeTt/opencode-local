package ai.opencode.feature.settings

import android.widget.Toast
import ai.opencode.core.local.LocalServerControl
import ai.opencode.core.ui.OpenCodeAlertDialog
import ai.opencode.core.ui.OpenCodePrimaryButton
import ai.opencode.core.ui.OpenCodeSecondaryButton
import ai.opencode.core.ui.OpenCodeTheme
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings › Phone tools › Backup and restore: export/import a ZIP of settings, server data and workspace. */
@Composable
fun BackupSettingsView(store: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                status = resources.getString(R.string.settings_backup_in_progress)
                val result = runCatching { withContext(Dispatchers.IO) { BackupManager.create(context, uri) } }
                busy = false
                result.fold(
                    onSuccess = {
                        val text = resources.getString(
                            R.string.settings_backup_created,
                            it.files,
                            ToolchainManager.formatSize(it.bytes),
                            String.format(Locale.US, "%.1f", it.elapsedMs / 1000.0),
                        )
                        status = text
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                    },
                    onFailure = {
                        val text = resources.getString(R.string.settings_backup_failed, it.message ?: "error")
                        status = text
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                    },
                )
            }
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                status = resources.getString(R.string.settings_backup_restore_in_progress)
                val result = runCatching { withContext(Dispatchers.IO) { BackupManager.restore(context, uri) } }
                busy = false
                result.fold(
                    onSuccess = { restored ->
                        val text = resources.getString(
                            R.string.settings_backup_restored,
                            restored.files,
                            ToolchainManager.formatSize(restored.bytes),
                            restored.safetyBackup ?: "—",
                        )
                        status = text
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                        if (restored.restoredSettings) {
                            Toast.makeText(context, R.string.settings_backup_restarting, Toast.LENGTH_LONG).show()
                            LocalServerControl.restartApp(context)
                        } else {
                            LocalServerControl.startServer(context)
                        }
                    },
                    onFailure = {
                        val text = resources.getString(R.string.settings_backup_restore_failed, it.message ?: "error")
                        status = text
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                        LocalServerControl.startServer(context)
                    },
                )
            }
        }
    }
    val info = stringResource(R.string.settings_backup_info)
    val createTitle = stringResource(R.string.settings_backup_create)
    val restoreTitle = stringResource(R.string.settings_backup_restore)
    val statusTitle = stringResource(R.string.settings_backup_status)
    val confirmTitle = stringResource(R.string.settings_backup_confirm_title)
    val confirmText = stringResource(R.string.settings_backup_confirm_text)
    val cancelText = stringResource(R.string.settings_backup_cancel)

    SettingsPageScaffold(title = stringResource(R.string.settings_backup_title), store = store) {
        settingsSection(key = "backup-info", footer = footerText(info)) {
            SettingsValueRow(
                stringResource(R.string.settings_backup_scope),
                stringResource(R.string.settings_backup_scope_value),
            )
        }
        settingsSection(key = "backup-actions") {
            SettingsButtonRow(
                createTitle,
                enabled = !busy,
                onClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    createLauncher.launch("opencode-local-backup-$stamp.zip")
                },
            )
            SettingsDivider(inset = true)
            SettingsButtonRow(
                restoreTitle,
                enabled = !busy,
                onClick = { confirmRestore = true },
            )
        }
        status?.let {
            settingsSection(key = "backup-status") {
                SettingsValueRow(statusTitle, it)
            }
        }
    }
    if (confirmRestore) {
        OpenCodeAlertDialog(
            onDismissRequest = { confirmRestore = false },
            confirmButton = {
                OpenCodePrimaryButton(
                    text = restoreTitle,
                    onClick = {
                        confirmRestore = false
                        restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                )
            },
            dismissButton = {
                OpenCodeSecondaryButton(text = cancelText, onClick = { confirmRestore = false })
            },
            title = { Text(confirmTitle, color = OpenCodeTheme.colors.text) },
            text = { Text(confirmText, color = OpenCodeTheme.colors.secondaryText) },
        )
    }
}
