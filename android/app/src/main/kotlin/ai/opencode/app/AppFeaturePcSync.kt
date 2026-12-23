package ai.opencode.app

import ai.opencode.app.AppFeature.Action
import ai.opencode.app.AppFeature.State
import ai.opencode.app.sync.PcSync
import ai.opencode.app.sync.PcSyncException
import ai.opencode.app.sync.PcSyncProgress
import ai.opencode.app.sync.PcSyncResult
import ai.opencode.app.sync.PcSyncStage
import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.log.AppLog
import ai.opencode.core.sharing.shared
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.cancellable
import ai.opencode.core.strings.localized
import ai.opencode.feature.settings.onboarding.ResonanceFeature
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.ServerSharedKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/** What the phone knows about syncing from one paired PC. */
enum class PcSyncPhase { Idle, Running, Succeeded, Failed }

data class PcSyncUiState(
    val server: OpenCodeServer,
    val phase: PcSyncPhase = PcSyncPhase.Idle,
    val configFiles: Int = 0,
    val skills: Int = 0,
    val credentials: Int = 0,
    val skippedExternal: Int = 0,
    val failures: Int = 0,
    val error: String? = null,
    val lastSyncedAt: Long? = null,
    val progress: PcSyncProgress? = null,
)

/** Whether [this] server is the local on-device one (loopback address). */
internal val OpenCodeServer.isLocalServer: Boolean get() = OpenCodeServer.isLoopback(url)

/** True while this window is showing the local phone Home, not a remote PC Home. */
internal val AppFeature.State.localHomeActive: Boolean
    get() = home != null && homeServer?.isLocalServer == true

/** Saved PCs that can act as sync sources (everything except the local loopback server). */
internal fun AppFeature.State.pcSyncSources(): List<OpenCodeServer> =
    savedServers.value.filterNot { it.isLocalServer }

/**
 * Remembers a paired PC as a secondary saved server, without touching the active [savedServer]
 * (which stays the local phone server) or reordering the local entry.
 */
internal fun rememberSyncSource(server: OpenCodeServer, state: AppFeature.State): OpenCodeServer {
    val saved = shared(ServerSharedKeys.savedServers)
    val current = saved.value
    val existing = current.firstOrNull { it.persistenceID == server.persistenceID }
        ?: state.knownServers.firstOrNull { it.persistenceID == server.persistenceID }
    val entry = server.keepingLocalSettings(current).keepingAddressOrder(existing)
    if (current.none { it.persistenceID == entry.persistenceID && it == entry }) {
        saved.update { servers ->
            listOf(entry) + servers.filterNot { existing -> entry.supersedes(existing) || existing.url == entry.url }
        }
    }
    return entry
}

/** Starts a background pull from [server] into the local server. Never blocks the UI. */
internal fun AppFeature.startPcSync(
    state: State,
    server: OpenCodeServer,
    force: Boolean = false,
): Reduced<State, Action> {
    val id = server.persistenceID
    val previous = state.syncSources[id]
    if (previous?.phase == PcSyncPhase.Running) return Reduced(state)
    if (!force && previous?.phase == PcSyncPhase.Succeeded && previous.lastSyncedAt != null &&
        System.currentTimeMillis() - previous.lastSyncedAt < 15_000L
    ) {
        return Reduced(state)
    }
    val running = (previous ?: PcSyncUiState(server)).copy(
        server = server,
        phase = PcSyncPhase.Running,
        error = null,
        progress = PcSyncProgress(PcSyncStage.Connecting),
    )
    val next = state.copy(syncSources = state.syncSources + (id to running))
    val context = dependency(AppContext)
    val effect = Effect.run<Action> { send ->
        val progress = AtomicReference(PcSyncProgress(PcSyncStage.Connecting))
        val result: Result<PcSyncResult> = try {
            val synced = withTimeoutOrNull(120_000L) {
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        val job = async {
                            runInterruptible {
                                runBlocking {
                                    PcSync.sync(context, server) { update -> progress.set(update) }
                                }
                            }
                        }
                        val ticker = launch {
                            while (isActive) {
                                send(Action.PcSyncProgressUpdated(server, progress.get()))
                                delay(150L)
                            }
                        }
                        try {
                            job.await()
                        } finally {
                            ticker.cancel()
                        }
                    }
                }
            } ?: throw PcSyncException(localized(R.string.sync_error_timeout))
            Result.success(synced)
        } catch (error: Exception) {
            Result.failure(error)
        }
        send(Action.PcSyncFinished(server, result))
    }.cancellable("pc-sync-$id", cancelInFlight = false)
    return Reduced(next, effect)
}

/**
 * The PC answered health during pairing/add-server while the local Home was active. Instead of
 * switching Home to the PC, save it as a sync source, close the pairing overlay, keep the local
 * Home, open the sync sheet and pull from the PC in the background.
 */
internal fun AppFeature.finishPcSyncPairing(state: State, server: OpenCodeServer): Reduced<State, Action> {
    val entry = rememberSyncSource(server, state)
    val cleared = state.copy(
        connectionAttempt = null,
        connection = State.Connection.Connected,
        resonance = ResonanceFeature.State(),
        resonanceRetryArrival = null,
        resonancePreviousHome = null,
        returnServer = null,
        isScanningPairingCode = false,
        isEditingServer = false,
        editingSavedServer = null,
        manualEntryDraft = null,
        pasteError = null,
        pairingError = null,
        pendingPairing = null,
        isSyncSheetOpen = true,
    )
    return startPcSync(cleared, entry, force = true)
}

internal fun AppFeature.pcSyncFinished(
    state: State,
    server: OpenCodeServer,
    result: Result<PcSyncResult>,
): Reduced<State, Action> {
    val previous = state.syncSources[server.persistenceID] ?: PcSyncUiState(server)
    val next = result.fold(
        onSuccess = { copied ->
            previous.copy(
                server = server,
                phase = PcSyncPhase.Succeeded,
                configFiles = copied.configFiles,
                skills = copied.skills,
                credentials = copied.credentials,
                skippedExternal = copied.skippedExternal,
                failures = copied.failures,
                error = null,
                lastSyncedAt = System.currentTimeMillis(),
                progress = null,
            )
        },
        onFailure = { error ->
            previous.copy(
                server = server,
                phase = PcSyncPhase.Failed,
                error = error.message?.takeIf { it.isNotBlank() } ?: localized(R.string.sync_status_failed, ""),
                progress = null,
            )
        },
    )
    AppLog.app.notice {
        "PcSync status=${next.phase} files=${next.configFiles} skills=${next.skills} credentials=${next.credentials} skipped=${next.skippedExternal} failures=${next.failures}"
    }
    return Reduced(state.copy(syncSources = state.syncSources + (server.persistenceID to next)))
}

internal fun AppFeature.pcSyncProgressUpdated(
    state: State,
    server: OpenCodeServer,
    progress: PcSyncProgress,
): Reduced<State, Action> {
    val current = state.syncSources[server.persistenceID] ?: return Reduced(state)
    if (current.phase != PcSyncPhase.Running) return Reduced(state)
    return Reduced(state.copy(syncSources = state.syncSources + (server.persistenceID to current.copy(progress = progress))))
}

/** Forgets a PC as a sync source. Data already copied to the phone remains in the local server. */
internal fun AppFeature.removeSyncSource(state: State, server: OpenCodeServer): Reduced<State, Action> {
    val saved = shared(ServerSharedKeys.savedServers)
    if (saved.value.any { it.persistenceID == server.persistenceID }) {
        saved.update { servers -> servers.filterNot { it.persistenceID == server.persistenceID } }
    }
    return Reduced(state.copy(syncSources = state.syncSources - server.persistenceID))
}
