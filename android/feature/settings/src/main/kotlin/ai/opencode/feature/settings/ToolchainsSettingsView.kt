package ai.opencode.feature.settings

import ai.opencode.core.ui.OpenCodeErrorText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch

/** Settings › Toolchains: optional self-built compilers downloaded from the toolchains repository. */
@Composable
fun ToolchainsSettingsView(store: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by ToolchainManager.state.collectAsState()
    LaunchedEffect(Unit) { ToolchainManager.loadManifest(context) }

    val loadingText = stringResource(R.string.settings_toolchains_loading)
    val emptyText = stringResource(R.string.settings_toolchains_empty)
    val retryText = stringResource(R.string.settings_toolchains_retry)
    val downloadText = stringResource(R.string.settings_toolchains_download)
    val removeText = stringResource(R.string.settings_toolchains_remove)
    val downloadingText = stringResource(R.string.settings_toolchains_downloading)
    val installingText = stringResource(R.string.settings_toolchains_installing)
    val infoFormat = stringResource(R.string.settings_toolchains_info)
    val loadErrorText = state.error?.takeIf { state.packs.isEmpty() }?.let {
        stringResource(R.string.settings_toolchains_failed, it)
    }
    val inlineErrorText = state.error?.takeIf { state.packs.isNotEmpty() }?.let {
        stringResource(R.string.settings_toolchains_failed, it)
    }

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
        state.packs.forEach { status ->
            val pack = status.pack
            val footer = buildString {
                append(pack.description)
                val details = infoFormat.format(pack.version, ToolchainManager.formatSize(pack.size), pack.license)
                if (details.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append(details)
                }
            }
            settingsSection(key = "toolchain-${pack.id}", header = pack.title, footer = footerText(footer)) {
                when {
                    status.busy -> SettingsValueRow(
                        title = if (status.progress != null) downloadingText else installingText,
                        value = status.progress?.let { "${(it * 100).toInt()}%" } ?: "",
                    )
                    status.installed && status.installedVersion == pack.version -> {
                        SettingsValueRow(
                            title = stringResource(R.string.settings_toolchains_installed, status.installedVersion.orEmpty()),
                            value = ToolchainManager.formatSize(status.installedBytes),
                        )
                        SettingsDivider(inset = true)
                        SettingsButtonRow(
                            title = removeText,
                            destructive = true,
                            onClick = { scope.launch { ToolchainManager.remove(context, pack.id) } },
                        )
                    }
                    else -> {
                        val missing = pack.requires.filter { req ->
                            val dep = state.packs.firstOrNull { it.pack.id == req }
                            dep == null || !dep.installed || dep.installedVersion != dep.pack.version
                        }
                        if (missing.isNotEmpty()) {
                            val titles = missing.map { req ->
                                state.packs.firstOrNull { it.pack.id == req }?.pack?.title ?: req
                            }
                            SettingsValueRow(
                                title = stringResource(R.string.settings_toolchains_requires, titles.joinToString()),
                                value = "",
                            )
                        } else {
                            SettingsButtonRow(
                                title = downloadText,
                                onClick = { scope.launch { ToolchainManager.install(context, pack) } },
                            )
                        }
                    }
                }
                status.error?.let { error ->
                    SettingsDivider(inset = true)
                    OpenCodeErrorText(error, style = SettingsText.summary)
                }
            }
        }
    }
}
