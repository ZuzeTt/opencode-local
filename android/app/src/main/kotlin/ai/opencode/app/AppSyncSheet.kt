package ai.opencode.app

import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodePrimaryButton
import ai.opencode.core.ui.OpenCodeShape
import ai.opencode.core.ui.OpenCodeSheetHandle
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.app.sync.PcSyncStage
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.friendlyName
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Settings → Sync with PC (and opened automatically after pairing a PC): explains that the local
 * server stays primary, lists paired PCs with their last background sync counts, and lets the
 * user pair another PC or trigger a manual sync.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppSyncSheet(store: StoreOf<AppFeature.State, AppFeature.Action>) {
    val sources by store.observe { state -> state.savedServers.value.filterNot { it.isLocalServer } }
    val statuses by store.observe { it.syncSources }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { store.send(AppFeature.Action.SyncSheetClosed) },
        sheetState = sheetState,
        dragHandle = { OpenCodeSheetHandle() },
        shape = OpenCodeShape.sheetTop,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.sync_sheet_title),
                style = OpenCodeTextStyles.headline,
                color = OpenCodeTheme.colors.text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.sync_sheet_description),
                style = OpenCodeTextStyles.subheadline,
                color = OpenCodeTheme.colors.secondaryText,
            )
            if (sources.isEmpty()) {
                Text(
                    stringResource(R.string.sync_empty),
                    style = OpenCodeTextStyles.subheadline,
                    color = OpenCodeTheme.colors.secondaryText,
                )
            }
            sources.forEach { source ->
                SyncSourceCard(
                    server = source,
                    status = statuses[source.persistenceID],
                    onSync = { store.send(AppFeature.Action.PcSyncRequested(source, force = true)) },
                    onRemove = { store.send(AppFeature.Action.SyncSourceRemoved(source)) },
                )
            }
            OpenCodePrimaryButton(
                onClick = { store.send(AppFeature.Action.SyncPairPcTapped) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                OpenCodeIcon(SFSymbol.ArrowTriangle2Circlepath, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.sync_pair_button))
            }
            Text(
                stringResource(R.string.sync_pair_hint),
                style = OpenCodeTextStyles.footnote,
                color = OpenCodeTheme.colors.secondaryText,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SyncSourceCard(
    server: OpenCodeServer,
    status: PcSyncUiState?,
    onSync: () -> Unit,
    onRemove: () -> Unit,
) {
    val phase = status?.phase ?: PcSyncPhase.Idle
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = OpenCodeTheme.colors.text,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OpenCodeIcon(SFSymbol.Desktopcomputer, contentDescription = null, tint = OpenCodeTheme.colors.secondaryText)
                Column(Modifier.weight(1f)) {
                    Text(server.friendlyName, style = OpenCodeTextStyles.headline, color = OpenCodeTheme.colors.text)
                    Text(server.host, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText)
                }
                if (phase == PcSyncPhase.Running) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
            val summary = when (phase) {
                PcSyncPhase.Idle -> stringResource(R.string.sync_status_idle)
                PcSyncPhase.Running -> {
                    val progress = status?.progress
                    when (progress?.stage) {
                        PcSyncStage.ConfigFiles ->
                            stringResource(R.string.sync_progress_config_files, progress.current, progress.total)
                        PcSyncStage.Skills ->
                            stringResource(R.string.sync_progress_skills, progress.current, progress.total)
                        PcSyncStage.Credentials ->
                            stringResource(R.string.sync_progress_credentials, progress.current, progress.total)
                        PcSyncStage.Applying -> stringResource(R.string.sync_progress_applying)
                        PcSyncStage.Connecting, null -> stringResource(R.string.sync_progress_connecting)
                    }
                }
                PcSyncPhase.Succeeded -> buildString {
                    append(
                        stringResource(
                            R.string.sync_status_success,
                            status?.configFiles ?: 0,
                            status?.skills ?: 0,
                            status?.credentials ?: 0,
                        ),
                    )
                    val skipped = status?.skippedExternal ?: 0
                    val failures = status?.failures ?: 0
                    if (skipped > 0 || failures > 0) {
                        append("\n")
                        append(stringResource(R.string.sync_status_extra, skipped, failures))
                    }
                }
                PcSyncPhase.Failed -> stringResource(R.string.sync_status_failed, status?.error.orEmpty())
            }
            Text(
                summary,
                style = OpenCodeTextStyles.subheadline,
                color = if (phase == PcSyncPhase.Failed) OpenCodeTheme.colors.warning else OpenCodeTheme.colors.secondaryText,
            )
            status?.lastSyncedAt?.takeIf { phase == PcSyncPhase.Succeeded }?.let { at ->
                val time = DateTimeFormatter.ofPattern("HH:mm")
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(at))
                Text(
                    stringResource(R.string.sync_status_last, time),
                    style = OpenCodeTextStyles.footnote,
                    color = OpenCodeTheme.colors.secondaryText,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onSync, enabled = phase != PcSyncPhase.Running) {
                    Text(stringResource(R.string.sync_now))
                }
                TextButton(
                    onClick = onRemove,
                    enabled = phase != PcSyncPhase.Running,
                    colors = ButtonDefaults.textButtonColors(contentColor = OpenCodeTheme.colors.destructive),
                ) {
                    Text(stringResource(R.string.sync_remove))
                }
            }
        }
    }
}
