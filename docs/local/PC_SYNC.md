# PC → phone background sync (`PcSync`)

## Goal & UX

The phone's local server remains the only active Home. A paired PC is a **secondary sync source**:
when it is reachable, the phone pulls its OpenCode configs, provider credentials and user skills in
the background (parallel with local server start), applies them to the local server, and reloads
it. If the PC is off, the local app keeps working and the source shows an offline error.

Entry points & triggers:

- **Settings → Синхронизация с ПК** opens `AppSyncSheet`.
- **«Подключить ПК»** opens the normal Resonance pairing flow; successful pairing while local
  Home is active is intercepted in `AppFeature.healthResponse` (`finishPcSyncPairing`) and never
  switches servers. Supported: QR scan, pasted pairing link `…/auth/connect/<code>`
  (`opencode pair --remote` or `opencode pair`), manual address/password, deep links.
- Sheet rows: friendly name + host, status/progress, result counts + last sync time, **«Синхронизировать»**
  (`PcSyncRequested(force = true)`), **«Забыть»** (`SyncSourceRemoved`).
- Automatic triggers (background effects, no blocking of local connect):
  - `Action.Task` (app start): one `PcSyncRequested` per saved non-loopback server, merged with
    local server start effect.
  - `ForegroundChanged(true)` when returning to the app (per-source 15 s throttle unless forced).
  - Immediately after sync-pairing (`force = true`).
- `startPcSync` skips if a sync for that source is already `Running`, or if `Succeeded` within the
  last 15 s (when not forced).

## Files

- `android/app/src/main/kotlin/ai/opencode/app/sync/PcSync.kt` — blocking/IO sync engine.
- `android/app/src/main/kotlin/ai/opencode/app/AppFeaturePcSync.kt` — state machine/effects.
- `android/app/src/main/kotlin/ai/opencode/app/AppSyncSheet.kt` — Compose UI.
- `AppFeature.kt` — actions, state fields, `Action.Task` → `localServerTask`, `healthResponse`
  interception.
- Strings: `app/src/main/res/values/strings.xml` + `values-ru/strings.xml` (`sync_*`).

## Data model in app state

```kotlin
enum class PcSyncPhase { Idle, Running, Succeeded, Failed }
data class PcSyncUiState(
    val server: OpenCodeServer,
    val phase: PcSyncPhase = Idle,
    val configFiles: Int = 0,      // total PC textual config files processed
    val skills: Int = 0,           // user skills discovered (global + default location)
    val credentials: Int = 0,      // non-external PC credentials present/synced locally
    val skippedExternal: Int = 0,  // credentials of value type "external"
    val failures: Int = 0,         // per-credential failures
    val error: String? = null,
    val lastSyncedAt: Long? = null,
    val progress: PcSyncProgress? = null,
)
```
`State.syncSources: Map<String, PcSyncUiState>` keyed by PC `persistenceID`.
`PcSyncProgress(stage: PcSyncStage, current, total)`; stages:
`Connecting → ConfigFiles → Skills → Credentials → Applying`.

Progress is delivered safely from background threads: the effect creates an `AtomicReference`,
passes `{ progress -> ref.set(it) }` to `PcSync.sync`, and a 150 ms ticker coroutine sends
`Action.PcSyncProgressUpdated(server, ref.get())` until the job finishes. Reducer ignores updates
unless the source is still `Running`. UI texts:

- `sync_progress_connecting` — "Проверка связи с ПК…"
- `sync_progress_config_files` — "Файлы конфигурации: N из M"
- `sync_progress_skills` — "Навыки: N из M"
- `sync_progress_credentials` — "Подключения: N из M"
- `sync_progress_applying` — "Применение настроек…"

## Engine algorithm (`PcSync.sync`)

Runs inside `withContext(Dispatchers.IO)`; overall 120 s timeout in the effect via
`withTimeoutOrNull { withContext(IO) { coroutineScope { async { runInterruptible { runBlocking { PcSync.sync... } } } ... } } }`.
OkHttp client: connect 5 s, read 20 s, write 20 s, call 40 s.

1. **Local server ready:** `LocalServerRuntime.ensureStarted(context)` (may wait for the parallel
   local start lock). Build `ApiClient` for local (`handle.asServer()`) and remote (`pc`).
2. **Health:** `GET /api/info` on PC; failure → `sync_error_unreachable`. Boot local location:
   `GET /api/location` (ignore errors).
3. **Config roots:** `GET /api/config` on PC; take entries `type == "directory"` with absolute
   `path` (e.g. `/home/akula/.config/opencode`; the second root `/home/akula/.opencode` usually
   only has `bin/` and gets pruned).
4. **Collect files** (`collectFiles`, suspend, coroutine-per-directory with `Semaphore(6)` and
   `ConcurrentHashMap` visited set, `MAX_DEPTH = 12`):
   - `GET /api/fs/list?location[directory]=<root>&path=<relative>` returns entries with paths
     relative to `<root>`.
   - **Pruned directories** (`DENIED_DIR_NAMES`): `visuals`, `screenshots`, `images`, `img`,
     `media`, `node_modules`, `.git`, `dist`, `build`, `target`, `__pycache__`, `.venv`, `venv`,
     `bin`.
   - **Denied top-level entries** (`DENIED_TOP_LEVEL`): `secrets`, `cli.json`, `service.json`,
     `state`, `cache`, `logs`, `log`, `.git`, `node_modules`, `.ds_store`, `opencode.db*`.
   - **Denied extensions** (`DENIED_EXTENSIONS`): webp, gif, jpg/jpeg, png, bmp, tiff, psd, ai,
     sketch, fig, pdf, mp4/webm/mov/avi/mkv, ogg/mp3/wav/m4a/flac, zip/tar/gz/bz2/xz/7z/rar/tgz/zst,
     woff/woff2/ttf/otf/eot/ico/icns, so/dll/dylib/exe/bin/class/jar/wasm, db/sqlite/sqlite3.
   - Caps: `MAX_CONFIG_FILES = 1500`, `MAX_CONFIG_FILE_BYTES = 1 MiB`.
   - Progress: `onProgress(ConfigFiles, 0, configJobs.size)`.
5. **Download config files in parallel** with `Semaphore(8)`:
   - `remote.getBytesLimited("/api/fs/read/$rel", ["location[directory]" to root], 1 MiB)`:
     `GET` file; non-2xx → null; checks `Content-Length` > cap up front; otherwise reads body bytes
     in 16 KiB chunks and aborts/cancels as soon as total > cap. **Never** use unlimited `getBytes`
     for synced files (a 271 MB `~/.opencode/bin/opencode` caused the original hang).
   - Skip writing if local file has same size and bytes; else mkdirs + overwrite (PC wins for same
     relative path; extra local files are kept). Path safety: `safeTarget(root, relative)` refuses
     blank/empty/`.`/`..` and checks canonical path stays under the local config dir.
   - After each job: `done.incrementAndGet()` then `onProgress(ConfigFiles, done, total)`.
   - Count `syncedConfigFiles` (processed successfully) and `changedConfigFiles` (logged only).
6. **Skills:**
   - `GET /api/skill` **on PC default location only** (no `location[...]` parameter). This returns
     built-ins (`path` starting `skill://`, skipped) + user skills from global config dir and the
     PC's default project if loaded. **Never query `/api/skill?location=<other project>`**: on the
     real PC this booted each project's plugins/MCP servers (blender, cua-driver, embed-search,
     material-shape-studio, re-ghidra, mobile, …) and took minutes.
   - Progress `Skills 0..size`. Skills whose absolute `path` lies inside a copied config root are
     already on the phone; others (e.g. default-location project skill) have their directory tree
     listed with the same walker/limits (`MAX_SKILL_FILES = 300`, `MAX_SKILL_FILE_BYTES = 1 MiB`)
     and copied in parallel (Semaphore 8) into `<localConfigDir>/skills/<safeSkillDir(id)>/`.
   - Project-local skills of other PC projects are intentionally not synced (see limitations).
7. **Credentials:**
   - `GET /api/credential` on PC and local. Both return entries
     `{id, integrationID, label, active, value:{type:"key"|"oauth"|"external", ...}}`
     (the OpenCode v2 API returns secret values to authenticated clients — **never log values**).
   - Progress `Credentials 0..entries.size` (incremented at the start of each entry).
   - `external` values: skipped, `skippedExternal++`.
   - New credential (ID not present locally): `POST /api/credential` with
     `{id, integrationID, label?, value, activate?}`; `activate = pc.active && integrationID not in localActive`.
   - Existing credential with identical `value`: counted, no-op. Existing `key` with changed value:
     `DELETE /api/credential/<id>` then recreate (preserve active if it was active, or activate if
     PC-active and no local active for integration). Existing non-key (OAuth) with different value:
     left as-is (deleting can revoke the PC's sign-in), still counted. Failures incremented per
     credential and logged only as `PcSync credential failed integration=... type=...`.
8. **Apply:** `onProgress(Applying)` then local `POST /api/location/reload` (no body). Failure here
   → `sync_error_reload`. Log line: `PcSync done files=… (changed=…) skills=… credentials=… (changed=…) skipped=… failures=…`.
9. Return `PcSyncResult(configFiles, skills, credentials, skippedExternal, failures)`.
   `pcSyncFinished` stores `phase=Succeeded` + counts + `lastSyncedAt`, or `phase=Failed` + error
   message; logs only `PcSync status=… files=… skills=… credentials=…`. UI shows succeeded summary
   `Синхронизировано: файлов N, навыков N, подключений N`; if `skippedExternal>0 || failures>0`
   a second line `Пропущено внешних: N · ошибок: N`.

## Security

- PC requests use the paired `OpenCodeServer.authorize()` (pairing session token / Basic auth and
  custom headers). Pairing token is stored in the app's keychain shared prefs like the official app.
- Local requests use `LocalServerHandle` Basic auth on loopback.
- No secret value is logged, shown in UI or embedded in errors; errors are HTTP status (`sync_error_http`),
  unreachable, timeout, reload failure, local start failure. UI only shows counts and integration labels.
- PC sync is one-way (PC → phone). Local edits are not pushed back; `Forget` only removes the saved
  PC source from `savedServers`, not already-copied configs.

## Test evidence (real PC, 2026‑12‑23)

Real PC via `opencode pair --remote` OpenTunnel (`https://<id>.opentunnel.xyz`):

- Global config `/home/akula/.config/opencode`: ~280 MB, 2649 files (`m3-expressive/visuals` = 279 MB,
  2571 webp + 9 gif + 7 jpg; rest md/references/plugins/agents/commands); second root
  `/home/akula/.opencode` = `bin/opencode` 271 MB + `bin/opencode2`; 44 projects in PC DB;
  `/api/credential` = 6 credentials (open+personal key/oauth, opencode-go key, tinyfish, alibaba).
- Final `.7` sync: 57 config files, 10 skills, 6 credentials; ~10–15 s over tunnel; UI progress
  observed `Проверка связи с ПК…` → `Файлы конфигурации: 49 из 57` → `…` → `Синхронизировано:
  файлов 57, навыков 10, подключений 6`.
- Earlier failure modes observed and fixed:
  - `.4` tried to copy all 280 MB/2649 files sequentially and queried all 44 project locations
    (`/api/skill?location=...`) → PC log flooded with plugin/MCP loading (`embed-search`,
    `cua-driver`, `blender`, `material-shape-studio`, `re-ghidra`, `mobile`), sync spun for minutes.
  - `.5` pruned visuals but still sequential; project skill scanning limited to 4 recent projects
    still booted heavy MCP/plugins.
  - `.6` parallelized + removed project scanning + added progress, but did not prune `bin/` and
    checked size after download → stuck at `Файлы конфигурации: 58 из 59` downloading 271 MB
    `~/.opencode/bin/opencode`.
  - `.7` added `bin` denial + `getBytesLimited` → fixed.
- Synthetic LAN test earlier verified agents/commands/skills/credentials sync, project-local skill
  copy (that was before removing arbitrary project scanning), credentials visible in Settings →
  Подключения, `/sync-test` command autocomplete, skill loading via model skill tool, offline local
  replies with PC stopped, cold-start auto-sync parallel with local connect. Test artifacts/fake
  keys were cleaned from phone afterwards.

## Tests, refactor & CI gate (`.17` + `.18`, current as of `.18`, latest published)

- `PcSync.kt` now exposes internal helpers for testability: `safeTarget` (also rejects blank paths),
  `isDeniedConfigPath`, `isDeniedFile`, `safeSkillDir`, and pure credential planning
  `planCredential(...)` returning `CredentialPlan(action: CredentialAction, activate)` where
  `CredentialAction` is `SkipExternal | Unchanged | Update | Create`. The sync loop uses the plan
  for credential merge/activation decisions (delete+recreate only for changed `key` values;
  existing OAuth/non-key values left unchanged; external skipped; activation preserves local-active
  or activates PC-active only if the integration is not already active locally).
- New `android/app/src/test/kotlin/ai/opencode/app/sync/PcSyncTests.kt` has **24 JVM unit tests**
  covering: nested path resolution, blank/empty/`.` rejection, `..` traversal, leading/trailing
  slashes, symlink escape rejection vs symlink inside root, denied config dirs/files and
  normal paths, denied extensions/names, `safeSkillDir` sanitization/empty/long IDs, and every
  credential branch (external skip, identical key/OAuth unchanged, changed key activation rules,
  changed OAuth/non-key unchanged, new credential activation rules).
- `android/scripts/check.sh` runs `python3 scripts/translations.py ru` (fork UI maintained in
  English + Russian; other locales fall back to English), `assembleDebug`, `lintDebug`, and
  `:app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests' --tests
  'ai.opencode.app.local.ToolConfirmationTests'` (in `.18`; `.17` ran only `PcSyncTests`). Legacy
  upstream onboarding/live-activity app tests (18) are excluded because they assume a
  remote-only Home and are not updated yet. `check.sh` passed locally (`BUILD SUCCESSFUL`).
  `.github/workflows/ci.yml` is the fast fork gate and runs
  `:app:assembleDebug :app:testDebugUnitTest --tests PcSyncTests --tests ToolConfirmationTests`
  **without** `fetch-native`; the heavy native payload build moved to `native-payloads.yml`
  (tags `v*`/dispatch; see [BUILD_TEST.md](BUILD_TEST.md)). Sync behavior itself is unchanged.

## Known limitations / possible improvements

- Only textual configs (≤1 MB) and global/default-location skills; visual assets in skills are
  not copied. If visuals ever needed, extend allowlist per skill rather than copying all webp.
- Project-local skills in other PC projects not synced; syncing them safely would require a
  lightweight PC-side API rather than booting each location.
- Existing local OAuth credential not overwritten; API keys updated.
- Config files with absolute PC paths (plugins, MCP commands) may not resolve on Android; copied
  as-is. Local server reload may log plugin/MCP failures harmless to chat.
- Sync progress is stage+count, no per-file names/progress bar; could add `LinearProgressIndicator`
  using `progress.current / progress.total`.
- If local server is slow to reload with synced heavy config, consider splitting reload into
  separate longer timeout and reporting `Applying…` for longer; current local call uses 40 s call timeout.
