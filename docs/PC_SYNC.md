# PC → phone background sync

`PcSync` keeps the phone's local server as the only active Home. A paired PC is a **secondary sync
source**: when reachable, the phone pulls its OpenCode configs, user skills and provider
credentials in the background, applies them to the local server and reloads it. If the PC is
offline, the local app keeps working and the source shows an error.

## Usage and triggers

- **Settings → Sync with PC** opens the sync sheet (`AppSyncSheet`).
- **Connect a PC** opens the standard Resonance pairing flow (QR scan, pasted
  `…/auth/connect/<code>` link from `opencode pair --remote` or `opencode pair`, manual
  address/password, deep links). Success while the local Home is active is intercepted by
  `AppFeature.healthResponse` → `finishPcSyncPairing`: the PC is saved as a sync source only and
  never replaces the active local server.
- Each sheet row shows the PC name/host, progress, result counts and last sync time, with **Sync**
  (`PcSyncRequested(force = true)`) and **Forget** (`SyncSourceRemoved`) actions.
- Automatic sync runs without blocking local server startup:
  - on app start (`Action.Task`), once per saved non-loopback server;
  - when returning to the foreground (`ForegroundChanged(true)`), throttled to once per 15 s per
    source unless forced;
  - immediately after pairing a PC (`force = true`).

`startPcSync` skips a source if a sync for it is already running, or if it succeeded within the
last 15 s and the request is not forced. The idle-shutdown monitor treats an active sync as busy.

## Source files

- `android/app/src/main/kotlin/ai/opencode/app/sync/PcSync.kt` — blocking IO sync engine and pure
  helpers.
- `android/app/src/main/kotlin/ai/opencode/app/AppFeaturePcSync.kt` — state machine and effects.
- `android/app/src/main/kotlin/ai/opencode/app/AppSyncSheet.kt` — Compose UI.
- `AppFeature.kt` — actions/state and pairing interception; `AppFeaturePairing.kt` /
  `AppFeatureResonance.kt` — pairing while keeping local Home.
- Strings: `app/src/main/res/values/strings.xml` and `values-ru/strings.xml` (`sync_*`).
- Tests: `android/app/src/test/kotlin/ai/opencode/app/sync/PcSyncTests.kt`.

## State model

```kotlin
enum class PcSyncPhase { Idle, Running, Succeeded, Failed }

data class PcSyncUiState(
    val server: OpenCodeServer,
    val phase: PcSyncPhase = PcSyncPhase.Idle,
    val configFiles: Int = 0,      // processed PC textual config files
    val skills: Int = 0,           // user skills discovered
    val credentials: Int = 0,      // non-external credentials present/synced
    val skippedExternal: Int = 0,  // credentials of value type "external"
    val failures: Int = 0,         // per-credential failures
    val error: String? = null,
    val lastSyncedAt: Long? = null,
    val progress: PcSyncProgress? = null,
)
```

`State.syncSources: Map<String, PcSyncUiState>` is keyed by the PC's `persistenceID`.
`PcSyncProgress(stage, current, total)` moves through
`Connecting → ConfigFiles → Skills → Credentials → Applying`.

Progress updates come from background threads through an `AtomicReference`; a 150 ms ticker sends
`PcSyncProgressUpdated` and the reducer ignores updates for sources that are no longer running.
Localized progress strings cover connecting, config files N/M, skills N/M, credentials N/M and
applying settings.

## Engine algorithm

The sync runs on `Dispatchers.IO` with an overall 120 s timeout in the effect. OkHttp timeouts:
connect 5 s, read 20 s, write 20 s, call 40 s.

1. **Ensure local server:** call `LocalServerRuntime.ensureStarted(context)` (may wait on the
   shared start lock). Build an authenticated `ApiClient` for the local server and the paired PC.
2. **Health:** `GET /api/info` on the PC (failure → unreachable error); also boot the local
   location with `GET /api/location` (ignore errors).
3. **Config roots:** `GET /api/config` on the PC; use entries with `type == "directory"` and an
   absolute `path`.
4. **Collect files:** `collectFiles` walks directory roots with `Semaphore(6)` and a concurrent
   visited set, `MAX_DEPTH = 12`. It calls
   `GET /api/fs/list?location[directory]=<root>&path=<relative>`.
   - Pruned directories (`DENIED_DIR_NAMES`): `visuals`, `screenshots`, `images`, `img`, `media`,
     `node_modules`, `.git`, `dist`, `build`, `target`, `__pycache__`, `.venv`, `venv`, `bin`.
   - Denied top-level entries (`DENIED_TOP_LEVEL`): `secrets`, `cli.json`, `service.json`, `state`,
     `cache`, `logs`, `log`, `.git`, `node_modules`, `.ds_store`, `opencode.db*`.
   - Denied extensions (`DENIED_EXTENSIONS`): images, video, audio, archives, fonts, native
     binaries/classes/wasm and database files (webp, gif, png, jpg, pdf, mp4, mp3, zip, so, dll,
     dylib, exe, bin, jar, wasm, db, sqlite, …).
   - Caps: `MAX_CONFIG_FILES = 1500`, `MAX_CONFIG_FILE_BYTES = 1 MiB`.
5. **Download config files** with `Semaphore(8)`:
   - `remote.getBytesLimited("/api/fs/read/$rel", ["location[directory]" to root], 1 MiB)`: checks
     `Content-Length` first, then streams in 16 KiB chunks and cancels once the cap is exceeded.
   - Skip writing when the local file already has the same size and bytes; otherwise create parent
     directories and overwrite. The PC wins for the same relative path; extra local files are kept.
   - `safeTarget(root, relative)` rejects blank, `.` or `..` paths and verifies that the canonical
     path stays under the local config dir (including symlink escapes).
   - Progress is reported after each processed file.
6. **Skills:** call `GET /api/skill` on the PC **default location only** (no `location[...]`
   parameter). This returns built-ins (paths starting `skill://`, skipped) and user skills from the
   global config dir and the PC's default loaded location. Never query
   `/api/skill?location=<other project>`: booting project locations on the PC starts their plugins
   and MCP servers and can take minutes.
   - Skills already inside a copied config root are on the phone via the config copy. Other skill
     directories are listed with the same walker/limits (`MAX_SKILL_FILES = 300`,
     `MAX_SKILL_FILE_BYTES = 1 MiB`) and copied in parallel (`Semaphore(8)`) into
     `<localConfigDir>/skills/<safeSkillDir(id)>/`.
   - Project-local skills of other PC projects are not synced.
7. **Credentials:**
   - Fetch `GET /api/credential` on both PC and local server. Entries have
     `{id, integrationID, label, active, value:{type:"key"|"oauth"|"external", ...}}`.
   - `external` values are skipped and counted.
   - New credential: `POST /api/credential` with
     `{id, integrationID, label?, value, activate?}`; activate when the PC credential is active and
     the integration has no local active credential.
   - Existing key with the same value is unchanged; existing `key` with a new value is deleted and
     recreated, preserving active state. Existing non-key/OAuth credentials with a changed value
     are left as-is (deleting them could revoke the PC sign-in). Failures are counted per credential
     and logged without values.
8. **Apply:** post progress `Applying`, then call local `POST /api/location/reload` (failure →
   reload error), and log a value-free summary line.
9. Return `PcSyncResult(configFiles, skills, credentials, skippedExternal, failures)`. The reducer
   stores success counts or the error message; the UI shows the succeeded summary and, if any
   external credentials or failures were skipped, a second line with those counts.

## Security

- PC requests use the paired `OpenCodeServer.authorize()` headers/token; the pairing token is
  stored in private app prefs like in the official app. Local requests use the local server's
  Basic auth on loopback.
- Secret values are never logged, shown in UI or included in errors. Errors contain only HTTP
  status/text, unreachable, timeout, reload failure or local-start failure messages. The UI shows
  counts and integration labels only.
- Sync is strictly one-way (PC → phone). Local edits are not pushed back. **Forget** only removes
  the saved PC source; already copied files remain.
- Path safety is covered by `PcSyncTests`: blank/`.`/`..` rejection, traversal and symlink escape
  prevention, denied paths/extensions, skill directory sanitization and credential planning.

## Known limitations

- Only textual configs up to 1 MiB and default-location skills are copied; skill visual assets are
  skipped.
- Project-local skills of arbitrary PC projects are not synced. A safe implementation would need a
  lightweight PC-side API instead of booting each project location.
- Existing local OAuth credentials are not overwritten; API keys are updated.
- Config files with absolute PC paths (plugins, MCP commands) may not resolve on Android and are
  copied as-is. The local reload may log harmless plugin/MCP failures.
- Progress reports a stage and count, not per-file names; a determinate progress bar could use
  `progress.current / progress.total`.
- If reloading the local server is slow with heavy synced config, the 40 s call timeout applies to
  `Applying…`.

## Tests

`PcSync.kt` exposes internal helpers for unit testing: `safeTarget`, `isDeniedConfigPath`,
`isDeniedFile`, `safeSkillDir`, and pure credential planning (`planCredential` returning
`CredentialAction` `SkipExternal | Unchanged | Update | Create` and an `activate` flag). The sync
loop uses that plan for merge/activation decisions.

`PcSyncTests` covers path resolution and rejection, symlink escapes, denied paths/extensions,
skill-dir sanitization and every credential planning branch. Run the fork checks with
`android/scripts/check.sh`; CI workflows are intentionally not present. Real-device verification is
summarized in [VERIFICATION.md](VERIFICATION.md) and [CHANGELOG.md](CHANGELOG.md).
