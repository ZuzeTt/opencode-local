# Changelog

Release history for OpenCode Local, newest first. The version name resets its `local.N` counter
when the upstream base version changes; Android `versionCode` stays globally monotonic. Each entry
records the state at the time of release, so older entries may mention former filenames, CI
workflows or "latest published" in their prose. Current release information is in the
[README](../README.md); on-device checks are summarized in [VERIFICATION.md](VERIFICATION.md).

## 0.9.15-local.14 (versionCode 39) — compact `tar.zst` toolchain packs

Released 2026‑12‑27 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.14>
(versionCode 39, versionName `0.9.15-local.14`); previous published release is
`v0.9.15-local.13`. APK `OpenCode-Local-0.9.15-local.14-arm64.apk`: 114875879 bytes, SHA-256
`62580b3a566e741292e7dbb9c993e0b74f19dfa695d60b7efd94a89b03a27ea3`, signed with the release key + v3 rotation lineage.

- **`tar.zst` toolchain format:** new native JNI library `libtarzst.so` (88 KB, built by
  `scripts/build-tarzst.sh` from zstd 1.6.0 decoder-only amalgamation and `scripts/tarzst_extract.c`)
  performs streaming zstd decompression and path-safe tar extraction in staging. It supports GNU/PAX
  long names, regular files, directories, symlinks and hardlinks; writes use
  `openat`/`mkdirat`/`symlinkat`/`linkat` with `O_NOFOLLOW`, reject absolute/`..` paths and confine
  symlink targets to the destination. `ToolchainManager` parses a per-pack `format` (`zip` default,
  `tar.zst` supported), verifies SHA-256 before extraction, and keeps validation/smoke-test/rollback
  unchanged. The app now reads `manifest-v2.json`.
- **Rebuilt all 11 packs as deterministic `tar.zst`** (`scripts/package-tarzst.sh`, GNU tar with
  fixed mtime/owner sorted names + `zstd -22 --ultra`): total download size drops from **444,108,874
  bytes (423.5 MiB) to 283,816,502 bytes (270.7 MiB) — 160,292,372 bytes saved (36.1%)**. Per pack:
  clang 62.1→41.4 MiB, rust 82.5→57.9, go-tools 80.4→44.8, doc-tools 65.0→37.1, nodejs 37.0→26.4,
  build-tools 23.0→14.2, rust-tools 23.9→16.4, media-tools 32.8→20.2, debug-tools 11.8→8.6,
  shell-tools 5.1→3.6. Legacy zip assets and `manifest.json` stay published for `.12/.13`.
- **Faster pack downloads:** GitHub's release CDN throttles a single connection (~0.4 MB/s here),
  so `ToolchainManager.download` now probes the asset size and fetches large archives (≥1 MiB) with
  up to 8 parallel HTTP Range connections (512 KiB minimum chunks); each chunk resumes from its
  saved length and the final file is assembled only after every chunk has the expected size.
  Interrupted parallel downloads keep their `.chunks` directory and resume; small archives and
  existing legacy `.part` files use sequential Range resume; unsupported Range servers fall back
  automatically. On the debug phone: `shell-tools` 9.3→4.0 s, `clang` 153.6→30.0 s, `nodejs`
  108.5→30.1 s.
- **Verification:** host tests of the C extractor covered GNU long paths, PAX metadata, executable
  permissions, symlinks, hardlinks, and rejection of `../` paths and escaping symlink targets.
  On the debug package (Realme RMX3852 / Android 17) with `manifest-v2.json` from `packs-v2`:
  `toolchains_list` loaded 11 packs (tar.zst sizes); `shell-tools` 1.2 (3.6 MiB), `clang` 23.1.8-6
  (41.4 MiB) and `nodejs` 1.0 (26.4 MiB) installed successfully from tar.zst into 20.5 MB, 192.6 MB
  and 102.4 MiB in 4.0 s, 30.0 s and 30.1 s with parallel downloads; `toolchains_verify` checked
  all three in 676 ms (all ok); `node --version` → `v24.24.0`, `npm --version` → `12.2.3`,
  `npx --version` → `12.2.3` after extracting Node from tar.zst.
- **Release install/verification:** `OpenCode-Local-0.9.15-local.14-arm64.apk` installed in place
  over `.13` with `adb install -r`; versionCode 39 / versionName `0.9.15-local.14`,
  `firstInstallTime` and app data/sessions preserved; debug package removed afterwards; official
  `ai.opencode.mobilecode` untouched.

## 0.9.15-local.13 (versionCode 38) — Node.js pack, toolchain update/verify, backup/restore, cleanup and diagnostics

Released 2026‑12‑27 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.13>
(versionCode 38, versionName `0.9.15-local.13`); previous published release is
`v0.9.15-local.12`. APK `OpenCode-Local-0.9.15-local.13-arm64.apk`: 114826655 bytes, SHA-256
`c59048dd01b3c6a062b90edc8bae09d8f00241cf3f82fba36f7921ef6e73887b`, signed with the release key + v3 rotation lineage.

- **Node.js toolchain pack (`nodejs` 1.0, separate toolchains repository):** Node.js 24.24.0 LTS,
  npm 12.2.3, npx and corepack from Termux's bionic packages (NDK r30), bundled with ICU 79,
  OpenSSL 4.1.1, SQLite 3.55.0, c-ares 1.34.9, zlib 1.4 and `libc++_shared` (38,777,688 bytes).
  It requires `clang` for `oc-run`; wrappers preload the pack's libc++ (newer `__hash_memory` symbol)
  and set `NODE_EXTRA_CA_CERTS` to the app's extracted `toolchains/cert.pem`. Added
  `scripts/package-nodejs.sh` and `nodejs` to the app's smoke tests. Verified on debug on device:
  `node --version` → `v24.24.0`, `node -e` reports `android arm64` with ICU 79.1, `npm --version`
  → `12.2.3`, `npx --version` → `12.2.3`, `corepack --version` → `0.37.0`, HTTPS `fetch` to
  example.com → 200.
- **Toolchain management — Update all / Verify all:** `ToolchainManager.updateAllAsync` queues
  updates for every installed pack whose manifest version differs; `verifyAll` validates metadata,
  declared binaries/preloads, PATH wrapper links and runs each pack's version smoke test, returning
  a per-pack report. Compilers screen adds **Update all (N)** and **Verify all packs** buttons with
  inline results; MCP tools `toolchains_update_all` and `toolchains_verify` expose the same.
  Verified on debug: after lowering shell-tools metadata to 1.1, Update all started 1 update and it
  returned to 1.2; Verify all checked `clang` + `shell-tools` in ~0.45 s and reported a missing
  `shellcheck` PATH link as a failure.
- **Backup and restore:** new `BackupSettingsView` (Settings → Phone tools → Backup and restore)
  creates and restores ZIP archives via the system document picker. The archive contains
  `metadata.json` (format 1), app storage preferences (`datastore/app-storage.preferences_pb`),
  OpenCode HOME (config, credentials, sessions, database; excluding caches/npm/Cargo/Go/logs/tmp)
  and workspace (excluding `.pydeps`, `node_modules`, `.venv`, `__pycache__`, `.cache`). Restore
  checks zip-slip paths and format, stops the local server through `LocalServerControl`, writes a
  `files/backups/pre-restore-<stamp>.zip` safety copy, replaces data with rollback on error,
  restarts the server and restarts the app when settings were restored. MCP tools `backup_create`,
  `backup_restore`, `backup_list` use the external backups directory. Verified on debug: backup of
  5 files (593,139 B source) in 33 ms; after deleting a workspace file, restore brought it back,
  wrote a pre-restore safety ZIP and restarted the server on a new PID.
- **Auto cleanup:** new `AutoCleanup` with persisted `auto-cleanup-enabled` (on by default),
  toggle in Compilers → storage and MCP `auto_cleanup`. Runs at most daily on app start and after
  idle server shutdown: clears pip/uv/Cargo/Go and toolchain download/staging caches, temp files
  older than a day, old rotated/OpenCode logs, and trims diagnostics/internal backups to the newest
  3–5 files. Verified on debug: old temp file and excess old `pre-restore-*.zip` files were removed
  (223,456 B freed in the test).
- **Diagnostics upgrade:** new `DiagnosticsMonitor` samples app/server PSS (or RSS fallback) and CPU
  every 5 s into a 10-minute ring buffer; new Settings → Phone tools → Diagnostics page shows live
  charts, current values and buttons for text report or ZIP export. `DiagnosticsReport.generateZip`
  archives `metadata.txt`, `report.txt`, `samples.csv`, `server-log-tail.txt` and
  `opencode-log-tail.txt` (secrets redacted); MCP adds `diagnostics_export`. Verified on debug:
  ZIP contained all entries and samples showed server PSS settling ~188–228 MB and idle server CPU
  ~1–2.8% after the startup sample.
- **MCP surface:** 45 phone tools now (added `toolchains_update_all`, `toolchains_verify`,
  `diagnostics_export`, `auto_cleanup`, `backup_create`, `backup_restore`, `backup_list`).
- **Release install/verification:** `OpenCode-Local-0.9.15-local.13-arm64.apk` installed in place
  over `.12` with `adb install -r`; versionCode 38 / versionName `0.9.15-local.13`,
  `firstInstallTime` and app data/sessions preserved; debug package removed afterwards; official
  `ai.opencode.mobilecode` untouched.

## 0.9.15-local.12 (versionCode 37) — experimental AMOLED pure-black option

Released 2026‑12‑27 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.12>
(versionCode 37, versionName `0.9.15-local.12`); previous published release is
`v0.9.15-local.11`. APK `OpenCode-Local-0.9.15-local.12-arm64.apk`: 114765215 bytes, SHA-256
`e19c8d1672aae2a198085aa7e05a9ed4dda336cb57e05b07d4f39724462ee0fa`, signed with the release key + v3 rotation lineage.

- **Experimental AMOLED black toggle:** Settings → Appearance now has **AMOLED pure black
  (experimental)** (`ThemeSharedKeys.appearanceAmoledBlack`, persisted as
  `appearance-amoled-black`, off by default; reducer action `AmoledBlackChanged`). When dark mode is
  active it overrides `OpenCodeColors` for any selected theme, including dynamic System wallpaper
  colours: `canvas`/`groupedCanvas` become `#000000`, cards `#060606`, code bands `#030303`, user
  bubbles `#0C0C0C`, inline-code and neutral control fills `#121212`, and the resolved `ThemeVariant`
  surfaces plus Material `background`/`surface` roles follow the same black palette (so components
  reading `variant.surfaceStrong` directly, such as composer controls, also darken). Text fields mix
  the floating surface and user bubble (~`#090909`) and secondary buttons use `#121212`; the session
  drawer canvas and chrome are black. Accent, link, selection, syntax and diff colours stay from
  the selected theme. In light mode the option has no effect. `ThemeSharedKeys`/`rememberAppAppearance`/
  `OpenCodeTheme`/`DynamicSystemTheme.colors` carry the flag, and
  `ThemePaletteTests.amoledBlackOverridesOnlyDarkSurfaces` asserts the dark overrides and
  light-mode no-op.
- **Phone verification (debug package, Realme RMX3852 / Android 17):** with the toggle off, the
  Appearance screen background sampled RGB `(22, 22, 22)`; after enabling, it sampled `(0, 0, 0)`
  with cards `#060606` `(6, 6, 6)`. On the main screen the background and session drawer sampled
  `(0, 0, 0)`, the composer card `(14, 14, 14)` and the send/neutral button `(18, 18, 18)`
  (`#121212`); the switch state persisted across an APK reinstall + relaunch, and light mode kept
  the theme unchanged. Debug package removed after testing.
- **Release install/verification:** `OpenCode-Local-0.9.15-local.12-arm64.apk` installed in place
  over `.11` with `adb install -r`; versionCode 37 / versionName `0.9.15-local.12`,
  `firstInstallTime` and app data/sessions preserved; official `ai.opencode.mobilecode` untouched.

## 0.9.15-local.11 (versionCode 36) — toolchain compatibility, storage, diagnostics and release tooling

Released 2026‑12‑27 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.11>
(versionCode 36, versionName `0.9.15-local.11`); previous published release is
`v0.9.15-local.10`. APK `OpenCode-Local-0.9.15-local.11-arm64.apk`: 114761119 bytes, SHA-256
`d98d7b89f4e36bbeb3782d81e1bf9ead873e2c7beec0ed42fff483d47e1095cd`, signed with the release key + v3 rotation lineage.

- **`psutil` sdist auto-patch:** `opencode_python.py` and the generated `oc_android_site.py`
  (`PythonCliRuntime`) now patch known source builds that reject Python's Android platform string.
  When Python starts in an unpacked sdist (`pyproject.toml`/`setup.py` present), the hook rewrites
  `psutil/_common.py`'s `LINUX = sys.platform.startswith("linux")` to accept `"android"` as well,
  so `psutil` uses its Linux implementation and build path instead of failing with "platform android
  is not supported". Verified on the debug package: `python_pip install psutil
  --no-binary=:all:` built `psutil-7.2.2-cp36-abi3-android_24_arm64_v8a.whl` (117,147 bytes) in
  ~11.6 s with the Clang pack, installed it into `workspace/.pydeps`, and `python_run` imported
  `psutil` 7.2.2 with `cpu_count()` = 8, working `virtual_memory()` and `Process()`.
  `--only-binary=:all:` still fails fast with the existing "no compatible Android wheel" hint.
- **Safer toolchain installs:** `ToolchainManager` checks free space before downloading (roughly
  `2 × archive size + 32 MiB`), validates that every declared command binary and preload exists
  after unpacking, writes metadata and refreshes wrapper links, then runs a fast smoke test
  (`clang --version`, `rustc --version`, `go version`, `ffmpeg -version`, etc., 30 s timeout) through
  the installed wrapper. On validation or smoke-test failure the new/staged directory is removed,
  the previous directory and metadata are restored and links refreshed. Tested on the debug package
  with `clang` 23.1.8-6 (201,911,780 bytes installed) and `shell-tools` 1.2; resumable `.part`
  downloads and SHA-256 verification are unchanged.
- **Storage and cache management:** new `ToolchainStorageInfo` plus `ToolchainManager.storageInfo`
  and `clearCaches`. Settings → Phone tools → Compilers shows a storage card (free/total space,
  installed pack size vs. download/pip/uv/Cargo/Go cache size) with a one-tap cache cleanup. Two new
  MCP tools expose the same: `storage_status` and `storage_cleanup`. Cleanup removes download
  archives, stale staging/old pack directories and pip/uv/Cargo/Go download caches, but keeps
  installed packs and `workspace/.pydeps`. Verified on debug: `storage_status` reported `clang`
  at 201,911,780 bytes and 3,118,963 bytes of pip cache; `storage_cleanup` freed 3,118,963 bytes
  and left the installed pack intact.
- **Diagnostics report:** new `DiagnosticsReport` (Settings → Phone tools → **Generate diagnostics
  report**, or MCP `diagnostics_report`) writes a local plain-text report with app/device data,
  memory/PSS, server processes, storage breakdown, toolchain state and server/OpenCode log tails
  with API keys, bearer tokens and passwords redacted. Files are saved under
  `Android/data/ai.opencode.mobilecode.local/files/diagnostics/`. Verified on debug: 7,027-byte
  report with the expected sections and summary.
- **Update checks are opt-in:** new `SharedKeys.updateCheckOnStartup` (default **false**), a
  toggle and footer in Settings → Updates, and `OpenCodeApplication.startUp()` now calls
  `AppUpdater.checkOnStartup` only when enabled. The app makes no startup update request by
  default; the manual **Check for updates** button still works and opening the Updates screen no
  longer starts a check automatically (it only refreshes notification permission state).
- **One-command local release script:** `scripts/release-local.sh <version> <versionCode>` runs
  `android/scripts/check.sh`, the release Gradle build, `scripts/sign-release.sh`, APK badging/
  size/SHA-256 checks, tags the commit, pushes `main` and the tag to `fork`, creates the GitHub
  release with `gh`, and prints the resulting release JSON. Options: `--notes-file`, `--apk`
  (publish an already built/signed APK), `--skip-checks`, `--no-push`, `--draft`, `--remote`,
  `--repo`.
- **Lint fixes for the check gate:** explicit `@SuppressLint("MissingPermission")` on notification
  helpers that are guarded by `canPostNotifications`, and Compose `getString` calls now go through
  `LocalResources`; `android/scripts/check.sh` passes (translations, assembleDebug, lintDebug and
  the fork unit tests).
- **Release install/verification:** `OpenCode-Local-0.9.15-local.11-arm64.apk` installed in place
  over `.10` with `adb install -r`; versionCode 36 / versionName `0.9.15-local.11`,
  `firstInstallTime` and app data/sessions preserved; debug package removed after testing and the
  official `ai.opencode.mobilecode` untouched.

## 0.9.15-local.10 (versionCode 35) — lower foreground server memory

Released 2026‑12‑27 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.10>
(versionCode 35, versionName `0.9.15-local.10`); previous published release is
`v0.9.15-local.9`. APK `OpenCode-Local-0.9.15-local.10-arm64.apk`: 114,740,639 bytes, SHA-256
`24e5768e0699d9076ab759db442c7a23e323b7ed179758d291389124e9a8a848`, signed with the release key +
v3 rotation lineage.

- **Lazy per-provider models.dev catalog:** `scripts/build-opencode-android.sh` now applies
  `scripts/patches/opencode/lazy-models-catalog.patch` to the OpenCode source. The compiled catalog
  is split into a compact provider index and per-provider gzipped snapshots instead of one
  monolithic decoded catalog; with model fetching disabled (Android), `ModelsDevPlugin` still
  exposes all integration names/key/env metadata, but only decodes model snapshots for providers
  that are built-in active, connected by credential, or named in config. `Provider.snapshot()`
  ensures newly connected providers through a `ProviderCatalog` hook and reloads Provider state
  when new snapshots arrive; configurations with `disabled: true` models drop those models from
  Provider/Model state instead of retaining disabled entries; OpenAI subscription helpers load the
  OpenAI catalog only when it is already active; voice reads only the provider it needs. Custom
  `OPENCODE_MODELS_PATH` files, network fetching and desktop builds keep the full-catalog path.
- **Mobile discovery/GC environment:** `LocalServerRuntime` adds
  `OPENCODE_DISABLE_FILEWATCHER=1`, `OPENCODE_DISABLE_FFF=1` (file search falls back to ripgrep),
  `OPENCODE_DISABLE_CLAUDE_CODE=1` and `BUN_DISABLE_SOURCE_CODE_PREVIEW=1`, alongside the `.9`
  Bun GC/JIT/mimalloc/offline flags. This avoids failed watcher threads/errors and desktop-only
  discovery paths on Android.
- **File-backed server loader with idle page trimming:** `scripts/zstd_server_loader.c` now
  decompresses the raw server (159,189,256 bytes; container 46,662,842 bytes) into an unlinked
  temporary file under `TMPDIR`, `fsync`s it and loads it with `android_dlopen_ext` from the file
  fd; if creation/loading fails it falls back to the in-memory `memfd` path. A detached thread
  applies `madvise(MADV_DONTNEED)` to loaded non-writable read-only/executable mappings after 8 s
  and every 5 s, so unused code pages fault back from page cache on demand. The loader stub is
  ~61 KB. Cost: while the server runs, an unlinked ~159 MB temp file occupies app temp storage;
  it is removed when the process exits.
- **Phone measurements (release build, same data/config):**
  - `.9` foreground idle server PSS was ~284 MB after GC (mostly memfd code pages + decoded JS
    heap); app PSS ~63–75 MB.
  - `.10` foreground idle server PSS: 235.6 MB at t+10 (pre-GC; Other mmap 23.5 MB, Unknown
    211.2 MB), 215.7 MB at t+60 (Other mmap 33.5, Unknown 181.4), 200.7 MB at t+120 (Other mmap
    22.5, Unknown 177.4), 207.8 MB at t+170 (Other mmap 27.4, Unknown 179.5); later checks ranged
    ~200–215 MB. `Memfd` disappeared from the process map; file-backed Other mmap settled at
    ~20–37 MB instead of ~60–70 MB memfd. App PSS stayed ~61–66 MB.
  - Idle foreground CPU: server ~1.1–1.6% (includes the 5 s trim thread), app ~0–1% periodic.
  - Background idle shutdown verified: after HOME + 48 s the server process and foreground service
    were gone; app alone was ~63.5 MB PSS at ~0.08% CPU. Reopening the app restarted the server
    on port 4096 in ~1.1 s, restored the foreground notification and loaded the UI/data.
- **Compatibility/functional checks:** on the phone the local server still exposes all 341
  integrations; `/api/model` returns the same 138 models across `console-alibaba` (49), `alibaba`
  (47), `opencode-go` (32) and `opencode` (10). Standalone fresh-home test verified connecting a
  credential at runtime (`/api/integration/groq/connect/key`) triggers lazy catalog loading and
  makes the provider and its 7 models available without a restart. The loader also verified
  file-backed loading under the app's `untrusted_app` domain (no Memfd in dumpsys) and automatic
  fallback design; normal UI session view/new session and existing session history render.
- **Release install/verification:** `OpenCode-Local-0.9.15-local.10-arm64.apk` installed in place
  over `.9` with `adb install -r`; versionCode 35 / versionName `0.9.15-local.10`, `firstInstallTime`
  preserved (2026‑12‑23 21:32:13), sessions/settings/credentials preserved; debug package and test
  artifacts cleaned up. No toolchain pack changes.

## 0.9.15-local.9 (versionCode 34) — power optimization

Released 2026‑12‑26 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.9>
(versionCode 34, versionName `0.9.15-local.9`); previous published release is
`v0.9.15-local.8`. APK `OpenCode-Local-0.9.15-local.9-arm64.apk`: 114,580,895 bytes, SHA-256
`7804d16662bf9328f7fb2f76f29204cf123fc47242ad93f377aeafcf75136a21`, signed with the release key + v3 rotation lineage.

- **Server idle power tuning:** `LocalServerRuntime` now passes `BUN_GC_TIMER_INTERVAL=60000`,
  `BUN_IDLE_GC_SECONDS=60,300,900`, `BUN_JSC_useConcurrentJIT=0`, `MIMALLOC_PURGE_DELAY=30000`,
  `OPENCODE_DISABLE_MODELS_FETCH=1`, `OPENCODE_DISABLE_AUTOUPDATE=1` to the local OpenCode server.
  - Bun's GC timer default wakes every 1 s (then 30 s) and JSC concurrent JIT workers stayed
    active even when idle; spacing the timer to 60 s and disabling concurrent JIT removed the
    dominant idle CPU cost while retaining periodic full GC (`BUN_IDLE_GC_SECONDS` stays enabled;
    in a debug-server test the idle full GC reclaimed ~39 MB PSS).
  - The server cannot self-update on Android (the app has its own updater), and models are
    bundled; disabling remote catalog fetches/update checks avoids background network work.
- **Background idle shutdown:** `OpenCodeApplication` monitors `AppPhases`. Once the app is in the
  background for a 30 s grace period with no active session (`/api/session/active` empty), no
  active `python_pip` job, no toolchain install and no PC sync, it stops the local server child
  and the foreground service (`LocalServerService.stop`). Reopening the app starts the service
  again (`MainActivity.onStart`) and the server restarts on the saved port (port stored in
  `local_opencode_server` prefs), so cached app/server URLs stay valid. Active sessions keep the
  server and foreground notification alive.
- **Measurements (phone, 30–100 s CPU windows; PSS from dumpsys):**
  - Baseline `0.9.15-local.8` foreground idle: app ~0.6–0.9% CPU + server ~1.2–1.7% CPU
    (total ~1.8–2.6%); app PSS ~132 MB, server PSS ~244 MB (+29 MB swap).
  - Baseline background: app ~0.05–0.1% CPU; server stayed ~1.0–1.5% CPU and PSS ~249–312 MB
    (+ swap); foreground service notification stayed; total ~390–450 MB.
  - Release `0.9.15-local.9` foreground idle: app ~0–0.2% CPU, server ~0.9% CPU steady with one
    short GC burst (~3.5% over 10 s around the 60 s GC); app PSS ~63–75 MB, server PSS ~284 MB
    after GC (total ~347 MB, no swap).
  - Release `.9` background: server process and foreground notification gone within ~40–48 s
    after HOME; app only ~59 MB PSS (+23 MB swap) and ~0.07% CPU. Reopening the app restarted
    the server on port 4096 and reconnected the event streams; data preserved.
  - Debug build verification: same background shutdown with a non-default port (`45119`)
    preserved across restart; stopping only after active-session/pip/toolchain/PC-sync guards
    cleared.
  - Standalone server tests: default idle ~3.05% CPU (GC timer + JIT) vs tuned ~0.45–0.9% CPU,
    with PSS ~160–169 MB fresh.
- **Release installation/verification:** `OpenCode-Local-0.9.15-local.9-arm64.apk` installed over
  `0.9.15-local.8` with `adb install -r` (versionCode 33 → 34, `firstInstallTime` 2026-12-23
  21:32:13 preserved, data/sessions kept); release app + server verified; debug package
  uninstalled; official app untouched.

## 0.9.15-local.8 (versionCode 33) — C++ extensions and background pip jobs

Released 2026‑12‑26 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.8>
(versionCode 33, versionName `0.9.15-local.8`); previous published release is
`v0.9.15-local.7`. APK `OpenCode-Local-0.9.15-local.8-arm64.apk`: 114,576,799 bytes, SHA-256
`584e146fc4ae06e2aa9f86a64497f62baa3fe76b2d8498ed5f2fc21a95a9aec4`, signed with the release key + v3 rotation lineage.

- **C++ pip extensions in in-process `python_run`:** the APK now bundles NDK r28c
  `libc++_shared.so` in `jniLibs/arm64-v8a/` (1,253,080 bytes stripped, SHA-256
  `430f7cde7c1a88042bb9e39ae1c1f4b9f5819f3bd95acd1453d2e02c63ba1870`, identical to the Clang pack's
  `lib/libc++_shared.so`). `scripts/build-python-cli.sh` copies and strips it; `keepDebugSymbols`
  includes it. Android's app linker namespace searches `nativeLibraryDir`, and
  `ToolEnvironment`'s `LD_LIBRARY_PATH` includes it for CLI Python subprocesses — so
  `ujson.cpython-314-aarch64-linux-android.so` resolves `libc++_shared.so` inside the app process
  (previously only standalone CLI `python3` worked because it saw the Clang pack's `ul-libs`
  symlink).
- **Long pip builds / MCP timeout:** `python_pip` waits at most 30 s in the foreground. If pip is
  still working it returns `{"ok":true,"status":"running","running":true,"job":"N","elapsed_ms":...}`
  and pip continues in the background; the new MCP tool `python_pip_status` (arg `job`) returns
  running/elapsed JSON or the final pip JSON. Overall timeout default is 600 s (max 3600 s);
  `python_run` and another `python_pip` return a clear busy JSON with the active job id while a
  background job is running (avoids stdout/redirect races); console-script symlinks are synced in
  the job `finally` block.
- **Verification (phone debug package, then uninstalled):**
  - `python_pip install --no-cache-dir --no-binary=:all: --no-deps ujson` built
    `ujson-6.1.0-cp314-cp314-android_24_arm64_v8a.whl` (70,761 bytes) and installed it into
    `.pydeps`; `python_run` imported `ujson.cpython-314-aarch64-linux-android.so` and
    `ujson.dumps({"a":[1,2,3]})` returned `{"a":[1,2,3]}`.
  - The same 44.6 s ujson build returned job `1` after 30 s (`status=running`); two
    `python_pip_status` polls (41 s, 43 s) stayed running, and the next returned final
    `ok=true, exit_code=0, duration_ms=44613`; `python_run` then imported `ujson` successfully.
- **Release installation:** `OpenCode-Local-0.9.15-local.8-arm64.apk` installed in place over
  `0.9.15-local.7` with `adb install -r` (versionCode 32 → 33, `firstInstallTime` 2026-12-23
  21:32:13 preserved, data/sessions kept); release app + `libopencode_server.so` running; debug
  package uninstalled; official app untouched. Clang pack unchanged (`23.1.8-6` already ships the
  same `libc++_shared.so` for external builds).

## 0.9.15-local.7 (versionCode 32) — pip source builds

Released 2026‑12‑26 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.7>
(versionCode 32, versionName `0.9.15-local.7`); previous published release is
`v0.9.15-local.6`. APK `OpenCode-Local-0.9.15-local.7-arm64.apk`: 114,175,315 bytes, SHA-256
`8187688f15f2b07ad0337cabe0d77abf1b37351ba318dffa96dbe8c79af5d6ed`, signed with the release key + v3 rotation lineage.

- **Pip source builds / PEP 517 build isolation on Android:** `python_pip` (`opencode_python.pip_run`)
  no longer appends `--only-binary=:all:`; sdists now build with pip's isolated build environment.
  - Embedded JNI Python sets `sys.executable` (and `sys._base_executable`) to the standalone CLI
    launcher `files/local-opencode/bin/python3`, so pip hooks (which previously invoked
    `/system/bin/app_process64` and died with `Unable to find class
    com/android/internal/os/ApplicationSharedMemory`) run in a real CPython subprocess.
  - Chaquopy packages pip as sourceless `.pyc`; `PythonCliRuntime.ensureExtracted` now creates
    `pip/__pip-runner__.py -> __pip-runner__.pyc` and
    `pip/_vendor/pyproject_hooks/_in_process/_in_process.py -> _in_process.pyc` symlinks (falls
    back to copying the pyc bytes), and `opencode_python._patch_pip_for_android()` points embedded
    pip's `get_runnable_pip`/`_in_proc_script_path` at those filesystem paths.
  - New `scripts/build-python-headers.sh` downloads/verifies CPython 3.14.8, configures it for
    `aarch64-linux-android` API 24 with NDK r28c clang, and builds
    `assets/toolchains/python-include.zip` (516,351 bytes; `Include/` + generated `pyconfig.h`).
    `PythonCliRuntime` extracts it to `python/include/python3.14`; `fetch-native.sh` runs the
    script as step 7/7.
  - New `oc_android_site.py` + `oc_android.pth` in the extracted site-packages (and equivalent
    logic in embedded `opencode_python._configure_android_python`) fix Chaquopy's build-host
    sysconfig values point at the app's `include/python3.14`, `lib`, and Android compiler:
    `CC=clang`, `CXX=clang++`, `AR=ar`, `RANLIB=ranlib`, `CFLAGS/CXXFLAGS=-O3 -DNDEBUG`,
    `CCSHARED=-fPIC`, `LDSHARED="clang -shared -L<nativeLibDir>"` (setuptools appends
    `-lpython3.14`; `LD_LIBRARY_PATH` already includes `nativeLibraryDir`). The module deliberately
    leaves `prefix`/`exec_prefix` equal to `sys.prefix` so Python 3.14 `sysconfig` does not
    invalidate the config-var cache; paths use `realpath(OPENCODE_PYTHON_HOME)`.
  - `ToolEnvironment` exports the same compiler defaults (`CC`, `CXX`, `AR`, `RANLIB`, `CFLAGS`,
    `CXXFLAGS`, `LDSHARED`, `LDCXXSHARED`) for shell/CLI Python builds; `PythonRuntime.info` now
    applies the env before reporting `sys.executable`.
  - `python_pip` timeout default 180 s / max 600 s; updated build-failure hints now mention installing
    the Clang pack instead of claiming source builds are disabled.
- **Verified end-to-end on the phone (debug package `ai.opencode.mobilecode.local.debug`, then
  removed):** with the Clang `23.1.8-6` pack exposed, `python_run` subprocesses report
  `sys.executable=.../local-opencode/bin/python3` and `sysconfig CC=clang`,
  `INCLUDEPY=.../python/include/python3.14`; `python_pip install --no-binary=:all: markupsafe==3.0.3`
  built `markupsafe-3.0.3-cp314-cp314-android_24_arm64_v8a.whl` containing
  `_speedups.cpython-314-aarch64-linux-android.so`, and `python_run` imported
  `markupsafe._speedups` (`escape("<b>")` → `&lt;b&gt;`). Pure-Python PEP 517 sdist built in
  isolation too; `psutil` sdist reaches its setup script and stops on upstream
  `platform android is not supported` (package limitation, not build isolation).
- **Release installation:** `OpenCode-Local-0.9.15-local.7-arm64.apk` installed in place over
  `0.9.15-local.6` with `adb install -r` (versionCode 31 → 32, `firstInstallTime` 2026-12-23
  21:32:13 preserved, data/sessions kept); release app + `libopencode_server.so` running with
  foreground service id 4096; debug package uninstalled; official app untouched.

## 0.9.15-local.6 (versionCode 31) — loader identity, ld alias, CMake Templates and Go DNS

Released 2026‑12‑26 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.6>
(versionCode 31, versionName `0.9.15-local.6`); previous published release is
`v0.9.15-local.5`. APK `OpenCode-Local-0.9.15-local.6-arm64.apk`: 113,683,713 bytes, SHA-256
`e488992dfcbff3eda72258d5a0766ba73ac78e643635446a4c794845a58fa0ec`, signed with the release key + v3 rotation lineage.

- **Loader program identity / `argv[0]` / Perl `$^X`:** `scripts/tool_loader.c` now exports
  `readlink`/`readlinkat` and answers `/proc/self/exe` with the invoked multicall wrapper path
  (`local-opencode/bin/<tool>`, or the `oc-run <path>` payload), sets the loaded tool's `argv[0]`
  to that path, and exports `OC_PROGRAM_NAME` / `OC_PROGRAM_PATH`. `perl -e 'print $^X'` now prints
  the working `local-opencode/bin/perl` wrapper instead of `lib/libtool_loader.so`, fixing OpenSSL
  Makefiles that stored `$^X` in `PERL=`. Validated with bionic x86_64 runtime under qemu: a
  dynamically loaded payload calling `readlink("/proc/self/exe")` receives the wrapper path both
  when invoked by full path and by basename `argv[0]`.
- **`ToolEnvironment` DNS search:** exports `OPENCODE_DNS_SEARCH` from
  `LinkProperties.getDomains()` alongside `OPENCODE_DNS_SERVERS`.
- **Clang pack `23.1.8-6`** (`clang-23.1.8-6-arm64.zip`, 65,157,201 bytes, SHA-256
  `a6235f7e6149b35d7c7e84e35885fb8cc6405dc23240c6d701ddd9e1c6b9aab6`): manifest adds `ld` and
  `aarch64-linux-android-ld` commands backed by LLD (GNU flavor via argv[0]); `clang -print-prog-name=ld`
  resolves through PATH to an absolute wrapper path and curl/OpenSSL configure find the linker
  without `LD=.../ld.lld`. Wrapper/sysroot payload unchanged from `23.1.8-5`.
- **Build-tools pack `1.4`** (`build-tools-1.4-arm64.zip`, 24,084,638 bytes, SHA-256
  `0b04ba68398a32e18773ac153cbbec905ec2b6a7cfce7e668a0af9aa7e8d9714`): packages CMake 4.5.2
  `share/cmake-4.5/Templates/` (`CPack.GenericWelcome.txt`, etc.), fixing CPack configure failures
  such as fmt with `FMT_MASTER_PROJECT=ON`.
- **Go-tools pack `1.3`** (`go-tools-1.3-arm64.zip`, 84,334,473 bytes, SHA-256
  `600eb5a3350bad5b62451e2bb4fc2ba6327146b86aef82be58da4e1f355c59be`): Go 1.27.5 rebuilt with
  `patches/go/0004-android-dns-env.patch`; on Android the pure-Go DNS resolver reads
  `OPENCODE_DNS_SERVERS` / `OPENCODE_DNS_SEARCH` instead of `/etc/resolv.conf` (fixes
  `lookup proxy.golang.org: connection refused` for `CGO_ENABLED=0` programs / Go tools even when
  `GODEBUG=netdns=cgo` is ignored). `gh`, `shfmt`, `dlv` rebuilt with patched stdlib;
  `patches/go/0005-executable-env.patch` makes `os.Executable()` honor `OC_PROGRAM_PATH`.
- **`-static` note:** remapped to dynamic linking with the `oc-clang` warning remains intentional
  (bionic has no static libc); it does not block builds.
- **Verification:** release APK `aapt2` confirms versionCode 31 / versionName `0.9.15-local.6`; embedded
  `lib/arm64-v8a/libtool_loader.so` exports `readlink`/`readlinkat` and matches the rebuilt
  `jniLibs` binary; Go DNS patch exercised with overlaid host build (`OPENCODE_DNS_SERVERS=1.1.1.1`
  → `example.com` resolved) and `os.Executable()` env override tested. Packs uploaded to
  `packs-v1`; manifest pushed to `main` (`33d9d78`).

## 0.9.15-local.5 (versionCode 30) — exec/path shim for child processes

Released 2026‑12‑25 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.5>
(versionCode 30, versionName `0.9.15-local.5`); previous published release is
`v0.9.15-local.4`. APK `OpenCode-Local-0.9.15-local.5-arm64.apk`: 113,687,809 bytes, SHA-256
`01780828ce67aa0a62db83e1df7957466ae0ce8c503a86fbfde458317dd62a65`, signed with the release key + v3 rotation lineage.

- **LD_PRELOAD shim for all child processes:** new `liboc_exec_shim.so` built by
  `scripts/build-exec-shim.sh` and set in `ToolEnvironment` via `LD_PRELOAD` (alongside existing
  `OPENCODE_BIN`, `TMPDIR`, `PATH`, `LANG`/`LC_ALL`). It interposes `execve`, `execv`, `execvp`,
  `execvpe`, `execl/execlp/execle`, `posix_spawn/posix_spawnp`, `fexecve` and path calls. On
  app-private targets ELF routes to `$OPENCODE_BIN/oc-run`; `#!` scripts dispatch to their
  interpreter (env/PATH aware); text files run via bundled bash. App-private readable files report
  execute permission in `access()`/`stat` so mksh will attempt exec instead of refusing early.
  Path calls map `/tmp`→`$TMPDIR`, `/bin`→`/system/bin`, `/usr/bin`→`$OPENCODE_BIN`.
  This covers `/system/bin/sh -c './sc.sh'`, `make SHELL=/bin/sh`, `env ./tls5`,
  `python3 subprocess.run(['./tls5'])`, `perl system('./sc.sh')` — not just bundled bash.
- **Static coreutils + make exec fallback:** `scripts/patches/oc_path_shim.c` gained wrapped
  `execve/execv/execvp` and execute-bit/access compatibility; rebuilt coreutils (`env`, `touch`,
  `mktemp`, …), bash and **make 4.4.1** with the updated wrap set; `libcli_payloads.so` container
  rebuilt (3,769,013 bytes) and `libcli_loader.so` rebuilt. Tested `env ./sc.sh`, `env ./tls5`,
  `touch /tmp/...` via coreutils, Bash redirection, `/system/bin/sh -c`, and
  `make SHELL=/bin/sh` recipe with non-executable `./scripts/build.sh` (with and without
  `LD_PRELOAD`).
- **Clang/GCC packs (external):** Clang `23.1.8-5` (NDK r30 stable `30.0.16248370` API 37
  sysroot) and GCC `1.1` in `ZuzeTt/opencode-local-toolchains` provide header-free
  `oc_compat.h` (fixes `_GNU_SOURCE` → `cpu_set_t`/`sched_setaffinity`/`sync_file_range`),
  `liboc_compat.a` (`pthread_cancel*` stubs, `program_invocation_*`, `gnu_get_libc_version`,
  `sync_file_range` fallback), stub `-lrt/-lpthread/...`, android37 default, `-static`→dynamic
  translation. Installed old copies show **Update / Обновить** in Compilers; tap it after
  installing `.5` if still on an older Clang/GCC pack.

- **Phone release verification:** `OpenCode-Local-0.9.15-local.5-arm64.apk` installed over
  `0.9.15-local.4` with `adb install -r` (versionCode 29 → 30, `firstInstallTime` 2026-12-23
  21:32:13 and data preserved); app and `libopencode_server.so` start with `LD_PRELOAD` shim
  (foreground service id 4096); official app untouched.
## 0.9.15-local.4 (versionCode 29) — W^X script execution and /tmp shim

Released 2026‑12‑25 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.4>
(versionCode 29, versionName `0.9.15-local.4`); previous published release is
`v0.9.15-local.3`. APK `OpenCode-Local-0.9.15-local.4-arm64.apk`: 113,671,347 bytes, SHA-256
`c0562bdcb4e6f8bad921119b25ba1e361edaf921630dff444735f4b82a271a14`, signed with the release key + v3 rotation lineage.

- **W^X script execution / `make`:** bundled static Bash is patched in `shell_execve`: when
  `execve` returns `EACCES` it dispatches `#!` scripts to their interpreter (`/bin/sh`/`bash`→bundled
  `bash`, `/usr/bin/env X`→`X` from PATH, other paths via basename), ELF executables to `oc-run`,
  and plain text files to `bash`; `oc-run`/`oc-runner` itself now recognises `#!` and text scripts
  (previously tried to pass them to `linker64`). `libcli_loader.so` prepends `SHELL=$SHELL` when
  launching `make`, so GNU make recipes use the patched bundled Bash instead of Android mksh's
  `/bin/sh`. Direct `./script.sh`, `./mkreleasehdr.sh`, `./conftest`-style ELF tests and
  `make -j8` recipes now run from app-private storage without W^X errors.
- **`/tmp` for static userland:** `scripts/patches/oc_path_shim.c` linked with
  `-Wl,--wrap=open/openat/stat/lstat/fstatat/access/faccessat/fopen/fopen64/opendir/unlink/mkdir/rename`
  into rebuilt Bash and coreutils maps `/tmp`→`$TMPDIR`, `/bin`→`/system/bin`,
  `/usr/bin`→`$OPENCODE_BIN`. Shell redirections, `touch /tmp/...`, `mktemp /tmp/...` work under
  the app UID. `ToolEnvironment` exports `OPENCODE_BIN`; `TccRuntime`/`CliRuntimes` inherit the same
  environment.
- **Clang pack update visibility:** installed packs whose manifest version differs now show
  **Update / Обновить** instead of Download (needed for Clang `23.1.8-2` → `23.1.8-3` with the
  pthread/cancel compat header, stub `-lrt` etc). If still on Clang `23.1.8-2` or GCC `1.0`, tap
  Update on the Compilers screen (Clang 63 MB).
- **Re-verified shell chain:** rebuilt `libcli_payloads.so` (Bash 5.3 + coreutils 9.12 patched,
  container 3,763,433 bytes) — `bash -c 'echo ... > /tmp/f'`, `touch /tmp/f`, `mktemp /tmp/...`,
  `make` recipe `./scripts/build.sh` with non-executable script, `oc-run ./sc.sh` and
  `oc-run ./nohash.sh` all succeed. Rebuilt loader `libtool_loader.so` includes `#!` dispatch.
  Note: static payloads other than Bash/coreutils still lack the `/tmp` shim; Clang/GCC wrappers
  run through `libtool_loader` and already map `/tmp`.

## 0.9.15-local.3 (versionCode 28) — oc-run TLS fix, loader path shim and Clang compat

Released 2026‑12‑25 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.3>
(versionCode 28, versionName `0.9.15-local.3`); previous published release is
`v0.9.15-local.2`. APK `OpenCode-Local-0.9.15-local.3-arm64.apk`: 113,708,211 bytes, SHA-256
`62a448ba6d5317c26eff258971fd6613fd356b53b9c12f590479b1124aec0ff0`, signed with the release key + v3 rotation lineage. Contains `libtool_loader.so` fixes
and the clang 23.1.8-3 / gcc 1.1 compat packs.

- **`oc-run` TLS fix:** `oc-run`/`oc-runner` now execute dynamic PIE targets through
  `/system/bin/linker64` in a child process with the ELF copied to a memfd; argv[0]'s basename is
  preserved through a short-lived symlink in TMPDIR. This restores normal executable startup and
  static TLS: `static __thread int x=42` reads 42 under `oc-run` (previously garbage from local-exec
  TPIDR_EL0+0x40 reading bionic/TLS memory); static/ET_EXEC and Go binaries keep their existing
  loader paths.
- **Path compatibility shim in `libtool_loader.so`:** exported wrappers for
  `open/openat/stat/lstat/fstatat/access/faccessat/fopen/fopen64/opendir/unlink/mkdir/rename`
  (+ fortified `__open_2`/`__openat_2`) map `/tmp`→`$TMPDIR`, `/bin`→`/system/bin`,
  `/usr/bin`→`local-opencode/bin` for dynamically loaded pack tools; defaults `TMPDIR`, `HOME`,
  `LANG=C.UTF-8`, `LC_ALL=C.UTF-8`, `PATH` if missing. `clang /tmp/oc-tmp.c -o /tmp/oc-tmp`
  works via the shim. `ToolEnvironment`/`TccRuntime`/`CliRuntimes` explicitly carry the unified
  environment (`LC_ALL=C.UTF-8` added).
- **Clang pack 23.1.8-3** (`clang-23.1.8-3-arm64.zip`, 65,153,181 bytes, SHA-256
  `bbb577a2e28239cc48a499825d5e9f063dff2efc7ec40aec9f46d6a5a000fefa`): wrapper `bin/oc-clang-wrapper.sh` for `clang/clang++/cc/c++/gcc/g++` and
  triple-prefixed aliases. Default target `aarch64-linux-android37`; sysroot headers and API 36
  libs from NDK 30 copied to the API 37 sysroot (old API 33 libs kept); builtins/libunwind for
  android37; `compat/include/oc_compat.h` + `compat/lib/liboc_compat.a` force-included/linked
  (`pthread_cancel`, `pthread_setcancelstate`, `pthread_setcanceltype`, `pthread_testcancel` return
  `ENOSYS`/no-op with `PTHREAD_CANCEL_*` constants; `program_invocation_name` /
  `program_invocation_short_name`; `gnu_get_libc_version` returns `2.39`); bionic's existing
  `error/error_at_line/getprogname/setprogname/strlcpy/strlcat/mallinfo2/malloc_usable_size/
  execinfo` confirmed linked; stub `librt.so`, `libpthread.so`, `libutil.so`, `libcrypt.so`,
  `libnsl.so`, `libsocket.so`, `libresolv.so` as `INPUT(-lc)` linker scripts; `-static`/`-static-pie`/
  `-Wl,-Bstatic` translated to dynamic linking with a warning (no static libc bundled).
- **GCC pack 1.1** (`gcc-1.1-arm64.zip`, 426 bytes, SHA-256 `488eb3f8f73c10274a8628bddf918500f67da5fec29d29bedde8959515d116c6`): `gcc`/`g++` go through
  the Clang compat wrapper in GCC driver mode; `gcc-ar`/`gcc-ranlib` point at LLVM binutils; still
  a GCC-compatible driver, not GNU GCC.
- **Verified on phone shell with the loaded clang pack:** `clang --version` reports target
  `aarch64-linux-android37`; `/tmp` compile/link works; `oc-run` TLS test prints `x=42 y=7`;
  compat test links `-lrt -lpthread -lutil -lcrypt -lnsl -lsocket -lresolv` and prints
  `prog=... short=compat_test libc=2.39`, cancel stubs 38/ENOSYS, `str=hi!`, `bt=3`; C++
  `clang++` prints `cxxok`; `gcc`/`g++` compile/run; `clang -static` warns and links dynamically
  then runs. Known limit remains: kernel `execve` of app-private scripts/binaries by build systems
  (`./mkreleasehdr.sh`, `./conftest`, `#!` shebangs) is still blocked by Android W^X; path lookups
  via open/stat/access/opendir are mapped, but direct app-storage exec needs an exec interposer
  in the static-musl shell/make path.
- **Phone release verification:** `OpenCode-Local-0.9.15-local.3-arm64.apk` installed over
  `0.9.15-local.2` with `adb install -r` (versionCode 27 → 28, `firstInstallTime` 2026-12-23
  21:32:13 and data/sessions preserved). Debug package removed; official `ai.opencode.mobilecode`
  untouched.

## 0.9.15-local.2 (versionCode 27) — background toolchain installs, dependencies and GCC pack

Released 2026‑12‑25 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.2>
(versionCode 27, versionName `0.9.15-local.2`); previous published release is
`v0.9.15-local.1`. APK `OpenCode-Local-0.9.15-local.2-arm64.apk`: 113,704,115 bytes, SHA-256
`ff0511bf0f6575bb3657d0bae4ed5a324d3f1a78fe958a64c1f8e3d8fe70abe5`, signed with the release key + v3 rotation lineage.

- **Deeper / parallel toolchain dependencies:** `ToolchainManager` uses one single-flight job per
  pack. Tapping a pack starts its transitive dependencies too; all missing packs download in
  parallel into their own staging directories, and each commits its metadata/links only after its
  dependencies succeed. Tapping another pack while `clang` is already downloading no longer fails
  with “Could not install required pack” — the new job awaits the same dependency job.
- **Background installs + notifications:** the Compilers screen calls the manager's IO-scope
  `installAsync` instead of a screen-scoped coroutine, so leaving the page/backgrounding the app
  keeps downloads running. New channel `toolchain_downloads` posts per-pack ongoing progress
  (percent/size), installing stage, and completion/error notifications (channel + permission banner
  on the page). `formatSize` shows bytes/KB for tiny packs.
- **Cascade removal:** deleting a dependency removes all installed packs that transitively require
  it (dependents first), instead of refusing with “Required by installed pack”.
- **GCC pack:** new `gcc` 1.0 pack (`gcc-1.0-arm64.zip`, 426 bytes, SHA-256
  `cddf641eed30eb1d75048f14559b553472dcdf4f6c6bf1f960c75b550e724898`, requires `clang`) provides
  `gcc`, `g++`, `gcc-ar`, `gcc-ranlib` via Clang's GCC driver mode. This is a GCC-compatible
  driver, not GNU GCC (GNU cc1/as/ld subprocesses are blocked by Android W^X in app storage).
- **Debug verification (0.9.15-local.0 debug build):** tapped `gcc` → `clang` + `gcc` downloaded
  concurrently (`clang` progress + `gcc` installing, then both installed); tapped `rust` while
  `clang` was in flight → no error and all three completed; notifications `toolchain:clang/gcc/rust`
  observed; left Compilers page during `build-tools` download → it completed in background with a
  completion notification; removed `clang` → `gcc` and `rust` were removed too (metadata/packs
  empty, notifications cleared). Debug package uninstalled after testing.
- **Release update verification:** the phone release app on `0.9.15-local.1` (versionCode 26)
  opened Settings → Updates, detected `0.9.15-local.2`, downloaded the 113,704,115-byte APK with
  progress, and the release package updated to `0.9.15-local.2` (versionCode 27) preserving
  `firstInstallTime` (`2026-12-23 21:32:13`) and app data/sessions. Debug package uninstalled;
  the untouched official `ai.opencode.mobilecode` app remains installed alongside.

## 0.9.15-local.1 (versionCode 26) — in-app updates and base 0.9.15

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.1>
(versionCode 26, versionName `0.9.15-local.1`); previous published release is
`v0.9.11-local.25`. APK `OpenCode-Local-0.9.15-local.1-arm64.apk`: 113,699,963 bytes, SHA-256
`1fc27e11845b9facd083c3ff316640d7e96008cc99f05cd235bb50378ee7b54b`, signed with the release key + v3 rotation lineage. Base upstream `android/v0.9.15`
(latest official Android release; Android tree unchanged in upstream `dev`).

Local version scheme reset from `0.9.11-local.N` to `0.9.15-local.N`: the local counter resets
whenever the upstream main version bumps. This build is `0.9.15-local.1`; later builds on 0.9.15
increment `.2`, `.3`, … and the next upstream bump (e.g. 0.9.16) starts again at `.1`. The Android
`versionCode` stays globally monotonic (26, 27, …) so in-place updates always install. The in-app
updater compares the full version (main semver first, then local counter) and still verifies the
APK's actual `versionCode` before installing.

### In-app app updates

- **Settings → Updates** (also a row with an “Available” badge on the Settings root): shows the
  installed version, latest GitHub release version, status, release notes, and actions to check,
  download and install. Checks run on app start-up (throttled to 6 h) and when the page opens.
- **Download + verification:** downloads the `OpenCode-Local-*-arm64.apk` asset into app-private
  `files/updates/` with `Range` resume and `.part` cleanup; checks SHA-256 from the GitHub asset
  digest when present, then verifies package name, a matching signing certificate and a higher
  `versionCode` before installing. Installation uses `PackageInstaller` with a system confirmation
  (unknown-apps permission requested from the page); data and sessions stay intact with the same
  package/signing key. New manifest declarations: `REQUEST_INSTALL_PACKAGES` and non-exported
  `AppUpdateInstallReceiver`.
- **Notifications:** channel `app_updates`; posts an available-update alert (once per version),
  ongoing download progress (percent/bytes) and a ready-to-install notification. If notifications
  or install permission are missing, the page explains and links to the corresponding Android
  settings; the download runs on `AppUpdater`'s own IO scope, so leaving the page keeps it going.
- **Release verification:** debug build `0.9.11-local.24` (`ai.opencode.mobilecode.local.debug`)
  verified the check, exact 113,658,946-byte `.25` download, background continuation, progress/ready
  notifications and permission refresh; the debug package-name guard rejected the release APK as
  designed. The published `v0.9.15-local.1` APK was installed on the release app
  (`0.9.11-local.25`, versionCode 25 → `0.9.15-local.1`, versionCode 26) with `adb install -r`,
  preserving firstInstallTime and app data/sessions (`.25` predates the in-app updater). The
  release build's Settings → Updates page shows installed `0.9.15-local.1 (26)`, latest
  `0.9.15-local.1` and “up to date”. A successful PackageInstaller self-install on a shipped
  release still awaits the next version. Debug package was removed.

## 0.9.11-local.25 (versionCode 25)

- **Packs `doc-tools` 1.2 and `shell-tools` 1.2 (GHC-cross):** replaced static official pandoc/shellcheck with true GHC 9.12.2 cross-compiled aarch64-linux-android33 dynamic PIEs from termux/ghc-cross-tools + cabal-install 3.16.1.0. `doc-tools-1.2-arm64.zip` (65 MB, SHA-256 `eea261f4885c6269c8f65855948813020db5e1be16d368e7576e24afd7e1440c`): pandoc 3.15 + bundled libgmp/libffi/libiconv/liblua5.4/libz/android-* libs; `shell-tools-1.2-arm64.zip` (5.1 MB, SHA-256 `d68bd276e5f9732f876d1687377c2f8ca48169a6465a7c3ac9e5c1793513e442`): shellcheck 0.12.0 + bundled libs. Both verified on phone via MCP clean install. No new APK required (manifest-driven packs on release `.25`).



Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.25>
(versionCode 25, versionName `0.9.11-local.25`); previous published release is
`v0.9.11-local.24`. APK `OpenCode-Local-0.9.11-local.25-arm64.apk`: 113,658,946 bytes, SHA-256
`3ec2a16ebc5c98edc927702b8712af95ea040e9c4eda6b224489fa6425dc6732`, signed with the release key + v3 rotation lineage, installed in place over `.24`
(data/sessions preserved). Root READMEs/docs/notices updated to `.25`.

- **Static ET_EXEC support in `libtool_loader.so`:** `run_static` maps ET_EXEC PT_LOAD segments at
  fixed vaddrs (base 0), computes AT_PHDR from the containing LOAD, keeps the file mapped until the
  stack is built, zeroes all GPRs before entering the program (Linux static glibc uses incoming
  x0 as `rtld_fini`; loader leftovers had registered a stack address with `__cxa_atexit` and
  crashed at exit), and uses an 8MB initial stack. Needed for static `pandoc`/`shellcheck`.
- **`media-tools` 1.1** (`media-tools-1.1-arm64.zip`, 34,440,570 bytes, SHA-256
  `8359b911f51ee917a54e476cce9f79ca9f98de332dd10e2ef951d46f51f618dc`; requires `clang`):
  FFmpeg/ffprobe 9.1 (NDK clang -O3, static, zlib/PNG), Tesseract 5.5.6 + leptonica 1.87.0 +
  tessdata_fast eng/rus/osd, ImageMagick 7.1.2-38 (`magick`/`convert`/... static coders with
  freetype/jpeg/png/tiff/webp/lcms/zlib + DejaVuSans font).
- **`doc-tools` 1.1** (`doc-tools-1.1-arm64.zip`, 58,532,503 bytes, SHA-256
  `bb7154fa1a80a2e904881908cd2e4b99efc2ef78aefeaad07f73e7a7e6c5d083`): qpdf 12.4.4,
  poppler-utils 26.12.0 (`pdfattach`/`pdfdetach`/`pdffonts`/`pdfimages`/`pdfinfo`/`pdfseparate`/
  `pdftohtml`/`pdftoppm`/`pdftops`/`pdftotext`/`pdfunite`), pandoc 3.15 official static
  aarch64 build (`+server +lua`).
- **`shell-tools` 1.1** (`shell-tools-1.1-arm64.zip`, 2,235,021 bytes, SHA-256
  `ae9c02f9190f1596a779b16a6c711e4982466522ce428c0073c7720fb16e032a`): ShellCheck 0.12.0
  official static aarch64 build, with blocked Android-app-seccomp syscalls (`set_robust_list`
  x8=99, `rseq` x8=293) patched to harmless returns so static glibc startup/threads work.
- **Verification:** phone debug app: FFmpeg lavfi testsrc→PNG, `magick` PNG→JPG/annotate with
  bundled DejaVuSans, `tesseract ocr.png stdout -l eng` → `HELLO OCR 123`, languages eng/osd/rus;
  qpdf/pdftotext/pdftoppm/pdfinfo on ImageMagick-generated PDF, qpdf check/linearize; pandoc
  markdown→HTML; shellcheck version/lint exit codes 0/1.

## 0.9.11-local.24 (versionCode 24)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.24>
(versionCode 24, versionName `0.9.11-local.24`); previous published release is
`v0.9.11-local.23`. APK `OpenCode-Local-0.9.11-local.24-arm64.apk`: 113,658,946 bytes, SHA-256
`30aade74d37a09df4de45f7f9336b2a3724a60b734307babc743d8b5a9a1ee76`, signed with the release key + v3 rotation lineage, installed in place over `.23`
(data/sessions preserved). Root READMEs/docs/notices updated to `.24`.

- **Go PIE execution in `libtool_loader.so`:** detects Go binaries by `.gopclntab`/`.note.go.buildid`,
  maps them via `android_dlopen_ext`, reads `e_entry`/phdrs from the file (Go's first LOAD starts at
  vaddr 0x10000), enters Go `rt0` with a crafted Linux startup stack **on the current pthread
  stack** (mmap stack broke `runtime/cgo` bounds for cgo/net binaries), supporting Go and cgo
  binaries and `oc-run ./prog`.
- **`go-tools` 1.2 pack** (`go-tools-1.2-arm64.zip`, 84,334,681 bytes, SHA-256
  `39f76cc034c6cb1e18054407b476eb7e9e2f45b97ee930459c39c1f9021702ce`; requires `clang`):
  Go 1.27.5 toolchain built from source for Android arm64 with Termux netlink/pidfd patches,
  plus gh 2.108.0, shfmt 3.15.0, delve 1.28.0 (`dlv`/`delve`).
- **`go` wrapper:** sets `GOFLAGS -toolexec=@BIN@/oc-run -exec=@BIN@/oc-run` (preserving user
  flags), exports `OC_GO_EXEC_WRAPPER` for `go vet`/`go fix` flag probing (Go patch
  `patches/go/0003-vet-oc-run-wrapper.patch`), and routes `go tool <name>` via oc-run. Manifest
  env supplies `GOROOT`, `GOTOOLCHAIN=local`, `CC/CXX/AR`, `CGO_ENABLED=1`, `PKG_CONFIG`.

## 0.9.11-local.23 (versionCode 23)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.23>
(versionCode 23, versionName `0.9.11-local.23`); previous published release is
`v0.9.11-local.22`. APK `OpenCode-Local-0.9.11-local.23-arm64.apk`: 113,654,850 bytes, SHA-256
`5e4aec1b0c6013b4da83fd85dad976b53eab8fe545bdd4cc949a151560c122df`, signed with the release key + v3 rotation lineage, installed in place over `.22`
(data/sessions preserved). Root READMEs/docs/notices updated to `.23`.

- **Downloadable `build-tools` 1.3 pack** (`ZuzeTt/opencode-local-toolchains` release `packs-v1`,
  `build-tools-1.3-arm64.zip`, 23,944,471 bytes, SHA-256
  `a9402c7efe0dbfd3106ba28767000fada7f7e31a28e80a5eebc7298ee358499f`): CMake 4.5.2, Ninja 1.13.2,
  Meson 1.13.0, m4 1.4.21, Perl 5.44.0, Autoconf 2.73, Automake 1.20, Libtool 2.6.2 (18 commands).
  CMake/Ninja/m4/Perl built with NDK r28c clang `-O3 -DNDEBUG -flto=thin`; Meson + Autotools
  scripts/m4 packaged with `@PACK@` relocation.
- **Script tools in `libtool_loader.so`:** `type=script` + `interpreter=` runs pack shell/Python/
  Perl scripts via an interpreter in PATH (Android W^X forbids executing scripts from app-private
  storage). `ToolchainManager` expands `@PACK@`/`@ROOT@`/`@BIN@` placeholders in small text files
  during unpack (Perl Config, autotools scripts, Meson wrapper/cross file).
- **CMake Android fixes** (`patches/cmake/0001-android-build.patch`): libarchive `android_lf.h` stub,
  cmzstd no-`qsort_r` fallback, cmlibuv Android/Linux backend + `sched_setaffinity`, env overrides
  `OC_CMAKE_ROOT`/`OC_CMAKE_COMMAND`, and disabling PIE `thread_local` (bionic TLS corruption when
  the loader maps the PIE via `android_dlopen_ext`). Manifest cmake env also sets
  `PREFIX=@PACK@` for CMake 4.5's host-Android `$PREFIX/include/android/api-level.h` probe.
- **Meson wrapper:** `meson setup` defaults to bundled `share/meson/android-cross.ini`
  (`cc`/`c++`/`llvm-ar`/`llvm-strip`, `exe_wrapper=oc-run`, host android/aarch64,
  `needs_exe_wrapper=true`, `-O3 -DNDEBUG`) unless the user passes `--cross-file`.
- **Autotools env:** `AUTOM4TE`/`AUTOCONF`/`AUTOHEADER`/`ACLOCAL`/`AUTOMAKE`/`LIBTOOLIZE` point to
  PATH commands so autoreconf children use the loader wrappers rather than unexecutable pack paths;
  host `/usr/bin/sed`, `/usr/bin/m4`, `/usr/bin/perl` references rewritten to `sed`/`m4`/`perl`.


## 0.9.11-local.22 (versionCode 22)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.22>
(versionCode 22, versionName `0.9.11-local.22`); previous published release is
`v0.9.11-local.21`. APK `OpenCode-Local-0.9.11-local.22-arm64.apk`: 113,642,562 bytes, SHA-256
`c70385bf9aa2cdf11594f9431b6236f09b985788a57a061f6f9ea07ef3db3d83`, signed with the release key + v3 rotation lineage, installed in place over `.21`
(data/sessions preserved). Root READMEs/docs/notices updated to `.22`.


- **MCP toolchain download bridge:** new Android MCP tools `toolchains_list`, `toolchains_install`
  and `toolchains_remove` (visible to the local agent as `android_toolchains_*`). The agent can
  list downloadable packs (id, title, version, size, license, `requires`, installed state,
  progress/error), start a background install by id — missing dependencies are installed
  automatically — poll `toolchains_list` while downloading, and remove packs. Installs use the
  same `ToolchainManager` pipeline as Settings → Compilers (SHA-256, zip unpack, symlinks/conf,
  `OC_TOOLCHAINS_DIR`), and `toolchains_install` marks the pack busy synchronously before
  returning so immediate polling is race-free. Verified on phone via the debug app's local MCP
  endpoint: `tools/call toolchains_list` returned clang/rust status, `tools/call
  toolchains_install {"id":"clang"}` returned `status: started`, polling showed progress
  13→21→25→31→37→43→71% and then `installed: true, installed_version: "23.1.8-2"`. Manifest and package HTTP requests now
  disable caching (`useCaches=false` + `Cache-Control: no-cache`) so a freshly pushed manifest/tool
  update is picked up immediately instead of a stale cached `manifest.json`.
- **First staged pack — `rust-tools` 1.100.1-3:** built from the same Rust 1.100.1 tree with
  `-O3`/ThinLTO: `rustfmt`/`cargo-fmt`, `cargo-clippy`/`clippy-driver`, `rustdoc`,
  `rust-analyzer` + `rust-analyzer-proc-macro-srv` (pack zip 25,023,031 bytes, SHA-256
  `0a2fa689a5dfa9704b1313578754c3ae3debae5ed64cae47d8367f61fd662451`; requires `rust`).
  Patches 0016 (bootstrap tools link target LLVM libdir) and 0017 (`OC_CLIPPY_DRIVER` override
  because the in-process loader's `current_exe` is the loader stub); cargo-fmt gets
  `RUSTFMT=@BIN@/rustfmt`. Pack preloads `libc++_shared.so`, `libLLVM.so`, `librustc_driver`.

## 0.9.11-local.21 (versionCode 21)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.21>
(versionCode 21, versionName `0.9.11-local.21`); previous published release is
`v0.9.11-local.20`. APK `OpenCode-Local-0.9.11-local.21-arm64.apk`: 113,638,466 bytes, SHA-256
`b10773870137c0f0295c4b214d8fc6d7110fe994d15cdbe5c90c7e1c0457d08e`, signed with the dedicated release key + v3 rotation lineage, installed in place over
`.20` (data/sessions preserved). Root READMEs and docs updated to `.21`.

- **`pip` / `pip3` / `pip3.14` commands in PATH:** `CliRuntimes.syncPythonConsoleScripts` creates
  symlinks in `local-opencode/bin` to `libpython_cli.so`; the launcher dispatches those basenames
  to `python -m pip`, so `pip --version` works out of the box without `python -m pip`.
- **Console scripts from both Python locations:** the launcher and `CliRuntimes` now expose
  scripts from `PYTHONHOME/bin` and `workspace/.pydeps/bin` (pip `--target`, used by the
  `python_pip` MCP tool) as `local-opencode/bin/<name>` symlinks; `PythonRuntime.pip` refreshes
  the symlinks after each call. `pytest`/`py.test` become working commands immediately after
  installation into either location; `pip install`/`python -m pip` also syncs after each Python
  command.
- **TinyCC header re-extraction fix:** runtime marker bumped `.ready-v2` → `.ready-v3`, so
  installations updated from `.19`/`.20` (where `.ready-v2` prevented re-extraction) now unpack the
  patched `limits.h`/`math.h`/`uchar.h` headers on the next app start.
- **Phone verification (debug over existing app data):** simulated old state with `.ready-v2` +
  overwritten `math.h`/`uchar.h`; after restart `.ready-v3` existed and all three headers
  contained the `OpenCode Local TCC fix` blocks; `pip --version`, `pip3 --version`,
  `pip3.14 --version` → pip 26.3.1; `python -m pip install --target .pydeps pytest` produced
  `.pydeps/bin/pytest`, and `pytest`/`py.test` symlinks appeared in `local-opencode/bin`;
  `pytest --version` → 9.2.0, `pytest -q` → `1 passed`.

## 0.9.11-local.20 (versionCode 20)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.20>
(versionCode 20, versionName `0.9.11-local.20`); previous published release is
`v0.9.11-local.19`. APK `OpenCode-Local-0.9.11-local.20-arm64.apk`: 113,638,466 bytes, SHA-256
`a62603bd82b5c882eeab1ccbd86e0cabe59d1b4a561595b5cab279a665d85e88`, signed with the dedicated release key + v3 rotation lineage, installed in place over
`.19` (data/sessions preserved). Root `README.md`/`README.ru.md`, `docs/*` and
`THIRD_PARTY_NOTICES.md` updated to `.20`.


- **ThinLTO toolchains:** `opencode-local-toolchains` Clang/LLVM 23.1.8 + LLD rebuilt with
  `-DLLVM_ENABLE_LTO=Thin` and Rust 1.100.1 (`rustc`, `cargo`, std) rebuilt with
  `[rust] lto = "thin"`. Pack versions bumped (`clang` 23.1.8-2, `rust` 1.100.1-3).
- **Automatic toolchain dependencies:** `ToolchainManager.install` now downloads/installs missing
  `requires` packs first (Rust automatically installs/updates Clang/LLVM), propagates dependency
  failures with context and keeps install-state progress on both cards. The Compilers screen no
  longer blocks Rust behind a manual “Требуется: …” row.
- **Compact Compilers screen:** all packs now fit into one grey card; each pack is a single row
  with title, one `version · size` / `installed · size` line and a trailing text action
  (`Скачать` / `Удалить`). Manifest descriptions, license strings and page headers/footers were
  dropped from the UI (descriptions/licence remain in `manifest.json` and pack notices); unused
  `settings_toolchains_requires` strings removed.
- **Python CLI + persistent `python_run` (phone-agent follow-up):** new `libpython_cli.so`
  standalone `python`/`python3` launcher (`scripts/python_cli.c`, `scripts/build-python-cli.sh`,
  memfd `dlopen` interposer for app-private extension modules) using Chaquopy's
  `libpython3.14.so` and a filesystem `PYTHONHOME` extracted from `.imy` assets once per APK
  update (`PythonCliRuntime.kt`); `OPENCODE_PYTHON_HOME` in the tool env and
  `workspace/.pydeps` on `PYTHONPATH`. pip console scripts (e.g. `pytest`) are exposed as
  `local-opencode/bin/<name>` symlinks to the launcher, which dispatches to `PYTHONHOME/bin/<name>`
  (since Android W^X denies executing scripts from app data); `python/bin` is also in `PATH`.
  `python_run` now keeps globals between calls in the same process and its timeout limit is raised
  from 120 s to 600 s (default 30 s).
- **Userland additions:** GNU make 4.4.1 and pkgconf 2.5.1 (`pkg-config`/`pkgconf`) built as
  static musl PIE with Zig, added to `userland-map.txt` and the zstd CLI payload container;
  `rg` is symlinked into `local-opencode/bin` -> `librg.so` (no longer only
  `$OPENCODE_RIPGREP_PATH`).
- **Cleanup fixes from the phone agent:** `Userland.ensureInstalled` removes stale `bin`/`ul-libs`
  symlinks pointing to a previous `nativeLibraryDir` or missing targets before recreating current
  links; `ToolchainManager` deletes cached pack zip/part files after successful install or removal
  instead of leaving `toolchains/downloads` behind.
- **TinyCC runtime header fixes:** `scripts/build-selfbuilt-userland.sh` now patches the staged
  bionic headers in `tcc-runtime.zip`: `limits.h` gets the C99 integer-limit macros
  (`LLONG_MAX/MIN`, `ULLONG_MAX`, `CHAR_BIT`, `*_MIN/MAX`, `MB_LEN_MAX`) that clang normally
  provides; `math.h` maps `__builtin_huge_val*`/`__builtin_inff`/`__builtin_nanf` to constant
  expressions under `__TINYC__`; `uchar.h` defines `__CHAR16_TYPE__`/`__CHAR32_TYPE__` before the
  `char16_t`/`char32_t` typedefs. The checked-in `assets/toolchains/tcc-runtime.zip` was patched
  the same way (fixes building Lua with `<limits.h>`).
- **On-device verification (debug package, Realme GT Neo 6 / Android 17):** ThinLTO Clang
  23.1.8-2 + Rust 1.100.1-3 packs downloaded/installed in the debug UI; tapping Rust installed
  Clang automatically first and `toolchains/downloads` was empty afterwards; `gcc`/`g++`/`clang`
  and `rustc`/`cargo` compiled and ran (`oc-run`, `C_THIN_OK`, `CPP_THIN_OK`, `RUST_THIN_OK 42`,
  `CARGO_THIN_OK build_ok`); standalone `python` 3.14.8 worked (`python script.py`, background
  script, `python -m pip`), extension modules `ssl`/`sqlite3`/`ctypes` imported through the
  memfd `dlopen` interposer; `pip install pytest` + `pytest` symlink dispatch worked
  (`pytest 9.2.0`, 1 passed) and survived an APK update; `make 4.4.1` + `pkg-config 2.5.1`
  worked (Makefile build, `.pc` modversion/cflags/libs); `rg 16.0.0` in PATH worked; TCC
  `limits.h`/`math.h`/`uchar.h` fixes worked (`LLONG_MAX`, `HUGE_VAL`→`inf`, `NAN`, `char16_t`);
  stale old-`nativeLibraryDir` symlinks were cleaned after APK update (0 old refs, 143 current);
  compact one-card Compilers screen verified (installed/remove and not-installed/download rows).

## 0.9.11-local.19 (versionCode 19)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.19>
(versionCode 19, versionName `0.9.11-local.19`); previous published release is
`v0.9.11-local.18`. Root `README.md`/`README.ru.md`, `docs/*` and
`THIRD_PARTY_NOTICES.md` updated to `.19`. APK
`OpenCode-Local-0.9.11-local.19-arm64.apk`: **113,351,670 bytes**, SHA-256
`dd3cc1fd57886427be3638aadcf6c554c26f83b937f4a8cbc7c9a50299498727`, signed with the dedicated
release key + v3 rotation lineage, installed in place over `.18` (data/sessions preserved).

- **Optional downloadable self-built compiler toolchains (Variant A).** The in-APK stack
  (OpenCode server, Python/Chaquopy, TinyCC, QuickJS, userland) is unchanged; heavy compilers are
  optional packs published in the separate public repo
  [`ZuzeTt/opencode-local-toolchains`](https://github.com/ZuzeTt/opencode-local-toolchains)
  (`main` manifest, release `packs-v1`):
  - `clang-23.1.8-arm64.zip` — 64,142,328 bytes, SHA-256
    `14573f143da0c49e60c695141413358ec37484994c3f534cba9cb990f460adf0`; self-built LLVM/Clang/LLD
    23.1.8 + NDK r28c API 33 sysroot/resource headers. Provides `clang`, `clang++`, `cc`, `c++`,
    `gcc`, `g++`, `ld.lld`, LLVM binutils, triple-prefixed clang/ar/ranlib aliases, and `oc-run`.
  - `rust-1.100.1-arm64.zip` — 84,251,635 bytes, SHA-256
    `52a21f31eac9100fc736e62928fcf3812c91131e2249fefe846c6bc2962de114`; self-built Rust 1.100.1
    `rustc` + `cargo` + `std` for `aarch64-linux-android` (host = target) from source + Termux
    Android patches, linked against LLVM 23 from the Clang pack; requires `clang`.
  - **Loader (`scripts/tool_loader.c` → `libtool_loader.so`, ~14 KB):** generic in-process loader
    for packs; dynamic tools/libs loaded from `memfd` via `android_dlopen_ext` with `dlsym("main")`
    / bionic x2 GOT fallback, RTLD_GLOBAL preloads, per-command prepended args/env, static PIE
    mapping, `dlopen()` interposer remapping app-private plugin `.so` files (rustc proc-macros)
    through memfd, and `oc-run`/`oc-runner <binary>` runner for compiled binaries and cargo build
    scripts. Paths in configs support `${ROOT}`; Kotlin expands `@ROOT@`/`@PACK@`/`@BIN@`.
  - **App:** `ToolchainManager.kt` (manifest download, SHA-256 verification, download progress,
    zip install into `files/toolchains/packs/<id>`, remove, `requires` dependency gating both
    ways, `<tool>.conf` + `local-opencode/bin/<tool>` symlink refresh, `OC_TOOLCHAINS_DIR` env,
    pack lib dirs in `LD_LIBRARY_PATH`, `libc++*.so` symlinks in `ul-libs`) and
    `ToolchainsSettingsView.kt` (Settings → Phone tools → Compilers; download/installed/remove
    states, dependency notice, Russian/English strings). New hooks in `ToolEnvironment`,
    `Userland`, `LocalServerRuntime`, `AndroidManifest`/JNI libs, `fetch-native.sh`.
  - **Pack build pipeline** in toolchains repo: `build-llvm.sh`, `package-clang.sh`,
    `build-rust.sh`, `package-rust.sh`, Rust patches 0011–0015 (unused crate deps, target
    llvm-config selection, `OC_RUST_SYSROOT`, cargo `OC_HOST_RUNNER` for build scripts, vendored
    OpenSSL stdio on Android so crates.io HTTPS works).
  - **Verified on Realme GT Neo 6:** fresh install + download/install of both packs from the UI
    in a debug build (`.debug`, uninstalled afterwards) and in the release `.19` build itself;
    SHA-256 verification; update flow 1.100.1-1 → 1.100.1-2; remove dependency guard
    (`Required by installed pack: rust`), remove/reinstall from cached zips; inside the real
    `untrusted_app` shell: `rustc --version`, `cargo --version`, `rustc` hello world, `cargo run`
    with `build.rs` + proc-macro crate, crates.io download and `cc` crate compiling C and linking
    into Rust (`CC_GEN_OK 42`), `gcc`/`g++`/`aarch64-linux-android33-clang` compile and
    `oc-run` execution (`CPP_UNTRUSTED_OK`, exit code 7), C++ `libc++_shared.so` via `ul-libs`.
- **Release `.19` verified:** release build installed in place over `.18` via `adb install -r`
  (firstInstallTime preserved, sessions shown), versionCode 19 / versionName `0.9.11-local.19`;
  Settings → Compilers loads the remote manifest, shows `Требуется: Clang/LLVM 23.1.8 + LLD` for
  Rust when Clang is absent, and both packs installed successfully from the release UI.

## 0.9.11-local.18 (versionCode 18)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.18>
(versionCode 18, versionName `0.9.11-local.18`); previous published release is
`v0.9.11-local.17`. Root `README.md`/`README.ru.md` updated to `.18`; `THIRD_PARTY_NOTICES.md`
unchanged.

- **Confirmation gate narrowed and reworked** (`ToolConfirmation.kt` + `ToolConfirmationActivity`):
  - `DANGEROUS_TOOLS` is now exactly `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`. The other 11
    previously listed tools (`clipboard_set`, `notify`, `open_url`, `launch_app`, `share_text`,
    `open_settings`, `media_control`, `vibrate`, `tts_speak`, `tts_stop`, `torch`) no longer
    require confirmation.
  - Dialog has three buttons: Allow once / Allow for this session / Deny. `allowedForSession` is an
    in-memory per-tool set; "Allow for this session" skips the dialog for that tool until app
    process restart. Deny → `User denied confirmation for android_<name>`; timeout 90 s →
    `Confirmation timed out for android_<name> (no response from user)`.
  - Settings → Phone tools adds "Confirm dangerous tools" (`SharedKeys.toolConfirmationEnabled`,
    default ON; OFF makes `requireApproval` a no-op). Android 14+ shows "Allow full-screen
    confirmations" when `canUseFullScreenIntent()` is false, opening
    `ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT` (fallback app notification settings).
    `requireApproval` fails fast with a clear `ToolException` if notifications are disabled,
    permission is missing, or full-screen intent is not allowed.
  - Launch replaced direct `startActivity` with a high-priority `NotificationCompat` notification
    (channel `tool_confirmations` `IMPORTANCE_HIGH`, category call, ongoing, `timeoutAfter` 90 s,
    tag `tool_confirmation` id 4100) carrying `setFullScreenIntent(pendingIntent, true)` +
    `contentIntent`; manifest adds `USE_FULL_SCREEN_INTENT`. On Android 17, where FGSI is suppressed
    with screen on/unlocked, the same notification PendingIntent is sent explicitly when
    `PowerManager.isInteractive && !KeyguardManager.isKeyguardLocked`; locked/screen-off is handled
    by the full-screen intent.
  - `ToolConfirmationActivity` is `android:launchMode="singleTop"` (`noHistory`, excludes recents,
    `exported=false`) and implements `onNewIntent`; requests are serialized via a FIFO queue (one
    active notification/dialog, next posted on resolve/cancel, notification cancelled on
    resolve/timeout).
  - Device verification on Realme GT Neo 6 (Android 17, debug build
    `ai.opencode.mobilecode.local.debug` installed separately; release `.17` app/data untouched
    during the debug test, debug package uninstalled afterwards; `.18` release then installed in
    place over `.17`): app minimized to Home; MCP `sms_send` while backgrounded → full dialog
    `Разрешить android_sms_send?` with all three buttons; Deny returned JSON-RPC error
    `User denied confirmation for android_sms_send`; "Разрешить на эту сессию" resolved
    `approved=true` in logs.
- **Tests**: new `ToolConfirmationTests.kt` (5 tests: exact 4 dangerous tools; requiresConfirmation
  true/false for old tools/benign; per-tool session allowance + reset; summarize relevant
  args/truncation/no args). 24 `PcSyncTests` remain. `android/scripts/check.sh` runs translations
  ru, `assembleDebug`, `lintDebug` and `:app:testDebugUnitTest --tests PcSyncTests --tests
  ToolConfirmationTests`. `@SuppressLint("MissingPermission")` on `postNotification` (permission
  checked in `confirmationBlocker`). Full `:app:testDebugUnitTest` still has 18 legacy upstream
  app-test failures (remote-only Home assumptions), excluded as before.
- **CI**: `.github/workflows/ci.yml` is now the fast fork gate only (push/PR `main` +
  `workflow_dispatch`; ubuntu-24.04, JDK 21, SDK platform 37.1 + build-tools 37.0.0; no NDK, Zig,
  Rust, host deps, `fetch-native`, lint or translations; runs `:app:assembleDebug
  :app:testDebugUnitTest --console=plain --tests 'ai.opencode.app.sync.PcSyncTests' --tests
  'ai.opencode.app.local.ToolConfirmationTests'`). Verified locally with `jniLibs` and
  `assets/toolchains` temporarily hidden → `BUILD SUCCESSFUL`.
  New `.github/workflows/native-payloads.yml` (tags `v*` + `workflow_dispatch`) holds the heavy
  pipeline: SDK platform/build-tools + NDK 28.2.13676358, host deps incl. zstd/cmake/clang/etc,
  Zig 0.17.1, Rust stable + `aarch64-linux-android`, cache, `JOBS=4 scripts/fetch-native.sh`,
  `:app:assembleDebug -x lint`, uploads `native-payloads-<ref>` artifact with `jniLibs` +
  `assets/toolchains` and a debug APK artifact. `.github/workflows/close-outside-prs.yml` deleted.
- **Android-only cleanup**: the entire upstream `ios/` tree removed (2139 files, ~43 MB) and
  `.github/workflows/ios-release.yml` deleted. Issue templates and
  `.github/workflows/label-issue-platform.yml` made Android-only; root `AGENTS.md` refreshed (no
  iOS link, release signing notes, confirmation gate note). Upstream `android-release.yml`,
  `relay-deploy.yml` and `label-issue-platform.yml` remain; `relay/` and `packages/` remain.
- **Release signing**: dedicated release key + v3 rotation lineage (`scripts/sign-release.sh`),
  same as `.17`; v3 signer cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`.
- **Build / device**: `OC_VERSION_NAME=0.9.11-local.18 OC_VERSION_CODE=18 ./gradlew
  :app:assembleRelease -x lint` + `scripts/sign-release.sh` produced
  `OpenCode-Local-0.9.11-local.18-arm64.apk` (**113,318,825 bytes**, SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`; versionName
  `0.9.11-local.18`, versionCode 18, Android 13+/arm64-v8a, package
  `ai.opencode.mobilecode.local`). Installed on Realme GT Neo 6 (Android 17) with `adb install -r`
  over `.17`; versionCode=18/versionName `0.9.11-local.18` verified, data/sessions preserved, app
  + local server running (no uninstall/clear).
- **APK**: `OpenCode-Local-0.9.11-local.18-arm64.apk`, **113,318,825 bytes** (~108 MiB), SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`.
- **Status: published as release `v0.9.11-local.18`** (latest published). Previous published
  release: `v0.9.11-local.17` (versionCode 17, APK 113,310,633 bytes, SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`); older:
  `v0.9.11-local.16` (128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`).

## 0.9.11-local.17 (versionCode 17)

- **Custom zstd loader — compressed server + CLI payloads loaded in-process** (new
  `scripts/build-zstd-loaders.sh`, `scripts/zstd_server_loader.c`, `scripts/zstd_cli_loader.c`):
  - Server payload (raw 158,992,648 bytes) compressed with `zstd -22 --ultra` into
    `libopencode_server_payload.so` (**46,504,634-byte container**); `libopencode_server.so` is
    now a ~59 KB loader stub. The stub validates the `OCZSTD1` footer, decompresses into a
    `memfd`, loads it with `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`, finds the loaded
    image base, resolves `main` via the entry GOT (`ADRP`+`LDR`) and calls it directly — **no
    `execve`**.
  - Static musl PIE CLI tools (18 payloads, 129 command aliases) compressed into
    `libcli_payloads.so` (**3,519,851-byte container**); `libcli_loader.so` stub maps the
    requested ELF segments into anonymous memory and starts musl `_start` with a crafted auxv.
    `assets/toolchains/userland-map.txt` rewrites static commands to `libcli_loader.so`; raw
    static `libcli_*.so` payloads are no longer shipped.
  - Solves the `.15/.16` blocker where `memfd`/app-storage `execve` was denied by Android 17
    W^X/SELinux (in-process execution is allowed; TinyCC `-run` had already proved anonymous
    exec memory works). `scripts/fetch-native.sh` now runs three steps: `build-opencode` →
    `build-selfbuilt-userland` → `build-zstd-loaders`. Host `zstd` is a build prerequisite.
  - APK savings vs `.16`: **−15,377,556 bytes (−11.95%; 128,688,189 → 113,310,633 bytes)**.
  - Verified in the release app on the phone: server starts, and `grep -E`, `sed s///`, `qjs`,
    `git --version`, `tar --version` work through the zstd loader.
- **Release signing with dedicated key + rotation lineage**: release is now signed with dedicated
  PKCS12 key `keystore/release.p12` (`keystore/` is gitignored; cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`) using a v3 proof-of-rotation
  lineage from the previous debug certificate (`523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`).
  New `scripts/sign-release.sh` signs Gradle's `app-release.apk` with the release key + lineage
  (`--rotation-min-sdk-version 33`; v1/v2 off, v3 on); `android/app/build.gradle.kts` uses the
  release keystore config when `keystore/release.properties` exists, otherwise leaves release
  unsigned (no debug fallback). Verified `adb install -r` from `.16` (debug-key-signed) to `.17`
  succeeds with data preserved. Key files/passwords are local gitignored and must be backed up:
  losing them breaks future in-place updates. `.17` is the first release-key-signed build.
- **Confirmation gate for dangerous phone tools (`.17` as shipped; superseded by `.18`)**: new
  `ToolConfirmation.kt` + `ToolConfirmationActivity`; `.17` dangerous tool set
  had 15 tools: `clipboard_set`, `notify`, `open_url`, `launch_app`, `share_text`,
  `open_settings`, `media_control`, `vibrate`, `tts_speak`, `tts_stop`, `torch`, `sms_send`,
  `ui_tap`, `ui_swipe`, `ui_type`. MCP `AndroidTools.call` blocked on an in-app Allow once / Deny
  dialog for those tools; 90 s timeout → error; denial/timeout returned a tool error without
  executing. Verified on phone: dialog showed `Разрешить android_vibrate?`, Deny returned
  `User denied confirmation for android_vibrate`. Tool descriptions from MCP note the
  confirmation requirement; strings added in English + Russian.
- **Tests / CI rewrite (`.17` as shipped; CI replaced in `.18` by the fast gate +
  `native-payloads.yml`)**: `PcSync.kt` refactored with internal `safeTarget` (now rejects blank
  paths), `isDeniedConfigPath`, `isDeniedFile`, `safeSkillDir`, and pure
  `planCredential`/`CredentialAction`/`CredentialPlan` helpers. New
  `android/app/src/test/kotlin/ai/opencode/app/sync/PcSyncTests.kt` with 24 tests (path
  traversal/symlink escape/denied paths/skill dir/all credential merge branches + activation).
  `android/scripts/check.sh` now runs `translations.py ru` (fork UI maintained in English +
  Russian; other locales fall back to English) and the default gate
  `assembleDebug lintDebug :app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests'`;
  legacy upstream onboarding/live-activity app tests (18) are excluded because they assume a
  remote-only Home and are not updated yet. `check.sh` passed locally (`BUILD SUCCESSFUL`).
  `.17` `.github/workflows/ci.yml` was rewritten for the fork: triggers `main` push/PR +
  dispatch, `ubuntu-24.04`, JDK 21, Android SDK 37.1/build-tools 37.0.0 + NDK 28.2.13676358, host
  deps including `zstd`/cmake/clang/perl/patch/curl/git/file, Zig 0.17.1, Rust stable +
  `aarch64-linux-android`, cache, `JOBS=4 scripts/fetch-native.sh`, `android/scripts/check.sh`,
  uploads debug APK artifact; upstream relay/dev-latest/release jobs removed from `ci.yml`.
  In `.18`, `ci.yml` is the fast fork gate without native payloads and the heavy pipeline moved
  to `native-payloads.yml`; `close-outside-prs.yml` deleted; `ios/` + `ios-release.yml` removed.
  Lint fixes: added camera/telephony `<uses-feature required=false>` and
  `@SuppressLint("MissingPermission")` on location (existing runtime checks preserved).
- **GPL/LGPL compliance**: new root `THIRD_PARTY_NOTICES.md` + `docs/licenses/` (GPL-2.0,
  GPL-3.0, LGPL-2.1, Apache-2.0, MIT variants, BSD/0BSD, bzip2, curl, jq, PCRE2, zlib,
  Unlicense) with corresponding source URLs, build scripts/patches, written offer, TinyCC LGPL
  notice and Maven third-party note. README Provenance links to it.
- **README trimmed to a human showcase**: root README is now only `README.md` (English) +
  `README.ru.md` (Russian); the other translations were removed. Detailed verification log now
  lives in `docs/VERIFICATION.md` (existing content preserved; `.17` section appended).
- **LTO remains from `.16`** (static musl tools except QuickJS).
- **APK**: `OpenCode-Local-0.9.11-local.17-arm64.apk`, **113,310,633 bytes** (~108 MiB), SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`; versionCode 17 /
  versionName `0.9.11-local.17`; Android 13+/arm64; installed on the phone via `adb install -r`
  preserving data; server running.
- **Status: published as release `v0.9.11-local.17`** (previous published release; superseded by
  `.18`; APK `OpenCode-Local-0.9.11-local.17-arm64.apk`, 113,310,633 bytes, SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`). Previous published at the
  time: `v0.9.11-local.16` (128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`).

## 0.9.11-local.16 (versionCode 16)

- **All remaining CLI/runtime binaries are now self-built from source** (in `.15` only
  `libopencode_server.so` was self-built; it remains self-built at 158,992,648 bytes):
  - **static musl PIE (Zig 0.17.1)**: zstd 1.6.0, sed 4.10, gzip 1.15 (with `gzip-head.patch`,
    `head`→`gzip_head`), diffutils 3.12 (`diff`/`diff3`/`sdiff`/`cmp`), grep 3.12 (no PCRE2),
    findutils 4.11 (`find`/`xargs`), tar 1.35, gawk 5.4.2, bzip2 1.0.8, xz 5.8.5 (+`xzdec`),
    coreutils 9.12 multicall (101 applets), bash 5.3 (`-std=gnu17`), jq 1.8.2 + oniguruma 6.9.10,
    QuickJS-NG 0.18.0 `libqjs_cli.so` (single static-PIE; `libqjs.so` removed).
  - **NDK r28c bionic dynamic network tools/libs**: zlib 1.3.1 static, OpenSSL 4.1.1
    (`libul_libcrypto.so`, `libul_libssl.so`), pcre2 10.50 static (for wget), libcurl 8.24.0
    (`libul_libcurl.so`), `curl`, `wget` 1.25.0 (`wget-openssl4.patch`, `wget-tmpdir.patch`),
    git 2.98.0 (`libcli_git.so` + `git-remote-http` + `git-sh-i18n--envsubst`; `NO_RUST`,
    `NO_PTHREADS`, `NO_GECOS_IN_PWENT`, `SHELL_PATH=/system/bin/sh`, `SHELL=/bin/bash`, and
    `git-build-shell.patch` for `Makefile`/`shared.mak` build-time shell).
  - **ripgrep 16.0.0** Rust bionic `librg.so`, no PCRE2, NEEDED only `libdl`/`libc`.
  - **TinyCC 0.9.28** (commit `0f004a0`): `libtcc_cli.so` bionic dynamic (NDK clang, 291 K);
    self-built `libtcc1.a` + backtrace objects from host cross-TCC; `libtcc_wrap.so` from
    `scripts/tccwrap.c`; runtime zip `assets/toolchains/tcc-runtime.zip` = Termux
    `ndk-sysroot_30_aarch64.deb` headers/CRT + self-built TinyCC internals;
    `TccRuntime.MARKER = .ready-v2` refreshes the unpacked runtime. `tcc -run`, file link and shared
    object verified; `libtcc.so` removed.
  - Removed legacy libs: `libpcre2-8.so`, `libtcc.so`, `libqjs.so`.
- **Build system**: new `scripts/build-selfbuilt-userland.sh` (complete self-build + packaging) and
  patches `scripts/patches/{gzip-head,wget-openssl4,wget-tmpdir,git-build-shell}.patch`; manifest
  template `scripts/userland-map.txt` (135 BIN + 2 GIT + 3 LIB); `scripts/fetch-native.sh` now calls
  `build-opencode-android.sh` and `build-selfbuilt-userland.sh`; old `scripts/fetch-userland.py`
  and `scripts/build-userland.py` deleted. Requirements: Zig 0.17.x, NDK r28c, Rust stable with
  `aarch64-linux-android` target, clang, cmake, make, perl, patch, curl, git. Chaquopy/CPython 3.14,
  AndroidX and WebRTC/Jingle native libs remain third-party Maven artifacts.
- **Fixes**: earlier git segfault on Android caused by `pw_gecos == NULL` fixed with
  `NO_GECOS_IN_PWENT`; TCC rebuilt as bionic dynamic with self-built internals + refreshed runtime
  zip (marker `.ready-v2`). Static musl GNU tools also patch gnulib `xmalloc.c` so zero-sized
  `xreallocarray`/`xnmalloc` calls allocate one byte: musl returns `NULL` from
  `reallocarray(NULL, 0, …)` unlike glibc, which made `grep`/`sed` regexes fail with
  `memory exhausted`. Re-verified `grep -E`, `grep` alternation notes and `sed s///` on the phone.
- **LTO for static musl tools**: `scripts/build-selfbuilt-userland.sh` passes `-flto` in
  `CFLAGS`/`LDFLAGS` for the Zig 0.17.1 static musl PIE set; QuickJS is built without LTO (LTO makes
  it ~26 KB larger). Measured saving across the static set: ~443 KB (443,136 bytes). Final `.16` APK:
  128,688,189 bytes (SHA-256 `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`);
  the LTO binaries were verified on the phone (`grep -E`, `sed s///`, `bash` from the APK).
- APK: `132,922,008` → `128,688,189` bytes (~123 MB), SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; built locally, installed on
  Realme GT Neo 6 (Android 17) via `adb install -r` preserving data/sessions.
- Verified on phone: `android_c_run` C=42; shell `tcc` compiles linked executable and shared
  library (`tcc -run` too); `qjs -e 'print(42)'` → 42; bash/sed/awk/tar/xz/zstd/diff/grep/jq
  versions print; gzip/bzip2/xz/zstd round-trip + `diff` work; `curl` HTTPS HTTP=200; `wget
  example.com`; git local init/commit/push/clone/log and
  `git ls-remote https://github.com/git/git.git HEAD` work. The zstd loader was still blocked by
  Android 17 W^X/SELinux in `.16` (solved in `.17` with in-process loading).
- **Status: published as release `v0.9.11-local.16`** (older published release; superseded by
  `.17`/`.18`; APK `OpenCode-Local-0.9.11-local.16-arm64.apk`, 128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`).
  Previous at the time: `v0.9.11-local.15` (commit `f2381a4`, APK SHA-256
  `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`).

## 0.9.11-local.15 (versionCode 15)

- App weight reduction via self-building the bundled OpenCode server from source:
  - cloned upstream OpenCode v2.6.7 + `bd-loser/opencode-bionic` config/patches, built with host
    Bun 1.4.5 targeting the bionic `bun-termux` 1.4.5-patched aarch64 runtime;
  - headless build (`--skip-web-ui`, `--skip-ripgrep`), TUI native package stub (phone only runs
    `opencode serve`; removes both Android 25.6 MB and host 7.8 MB libopentui assets); bionic
    bun-pty .so + persistent pty daemon + Android arm64 `libfff_c.so` kept;
  - `libopencode_server.so`: 199,231,752 → 158,992,648 bytes (−40.2 MB); APK: 159,988,940 →
    132,922,008 bytes (−27,066,932 bytes, −16.9%; ~153 MB → ~127 MB);
  - new `scripts/build-opencode-android.sh` reproduces the build; `scripts/fetch-native.sh` uses it
    by default (`OPENCODE_PREBUILT=1` restores the old prebuilt deb fallback).
- Custom zstd loader experiment (not shipped in `.15`; fixed with in-process loading in `.17`):
  tested executing an anonymous `memfd_create` binary
  from the app UID via Python `subprocess.run(['/proc/self/fd/N'])` on the phone; Android 17
  returned `PermissionError: [Errno 13] Permission denied` (W^X/SELinux blocks exec'ing
  memfd/app-storage binaries for targetSdk 37). Per plan, stopped at self-build in `.15`;
  in-process loading was implemented in `.17`.
- Verified on phone `.15` via in-place `adb install -r` (data/sessions preserved): server starts,
  chat works, MCP tool `android_runtimes_status` returns “SELF BUILD OK” and Python/Chaquopy is
  available.

## 0.9.11-local.14 (versionCode 14)

- Attached images are now stored as files too. The local OpenCode server is launched with
  `OPENCODE_FLAGS=media_blob` (LocalServerRuntime), so OpenCode's built-in `media_blob` feature
  deduplicates user media into the blob store and names the saved read-only path in the model
  request (`The attached file "..." is also saved, read-only, at "<path>" (image/jpeg)`). No app-side
  upload changes needed; PC sync config cannot turn it off because the env override wins.
- Verified on phone by attaching a 64×64 solid red test PNG through the composer (Photos picker) and
  asking “What color is the attached image? Also report the exact saved file path…”. The model
  answered “solid red square” and gave the path
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/dadb95afa5cfdde0baa1172761b80f242c9807734b4a5eeda3fa92e4b6e68552`
  (existing inline attachments in old messages remain inline; new sends use the blob/path flow).
- APK `.14`: 159,988,940 bytes (~153 MB), versionCode 14; installed in place preserving data.

## 0.9.11-local.13 (versionCode 13)

- Fixed local git transport + tar compressor failures: Termux binaries embed
  `/data/data/com.termux/files/usr/bin/sh` as SHELL_PATH. `scripts/build-userland.py` now patches
  that string in-place to `/system/bin/sh` (NUL-padded, applied to copied `libcli_*.so`/`libul_*.so`);
  `Userland.kt` also creates `git-upload-pack`, `git-receive-pack`, `git-upload-archive` symlinks in
  git exec-path and PATH. Verified local git init/commit/push → clone → commit/push; tar -czf/-xzf.
- Unified tool environment (`ToolEnvironment.kt`): server + embedded Python now share HOME/XDG/TMPDIR,
  PATH with GNU userland + native libs, LD_LIBRARY_PATH (nativeLibraryDir + ul-libs),
  OPENCODE_RIPGREP_PATH, OPENCODE_TCC_RUNTIME/BIN, SHELL, git/SSL/WGET env. `PythonRuntime` calls
  `opencode_python.configure_env()` before `run`/`pip_run`; verified `subprocess.run(["bash"/"git"/"tcc"])`
  from Python and env vars present.
- dnspython fix: `opencode_python._configure_dns()` monkeypatches `dns.resolver.Resolver` to use
  Android DNS servers (from `ConnectivityManager`, passed as `OPENCODE_DNS_SERVERS`) instead of the
  missing `/etc/resolv.conf`; verified `dns.resolver.resolve('example.com','A')` → 8.6.112.7.
- freezegun fix: timeout trace hook now uses a saved real monotonic clock (`_MONOTONIC`, immune to
  `freeze_time` monkeypatching) and only line-traces user code (not `.pydeps`/stdlib, avoiding
  tracing overhead); verified `freeze_time('2020-01-01').start()` completes instantly and
  `datetime.now().year` → 2020.
- Known limitation (unchanged): PyJWT HS256 works; RS256 needs `cryptography`, which has no
  cp314 Android/bionic wheel in Chaquopy/PyPI yet. Options: wait for wheel, bundle a cp313 build
  with Python 3.13, or use HS256/pure-Python alternatives.
- APK `.13`: 159,988,888 bytes (~153 MB), versionCode 13; installed in place preserving data.

## 0.9.11-local.12 (versionCode 12)

- Fixed runtime pip source-build crash: `android_python_pip` now adds `--only-binary=:all:` for
  `install` by default (unless a binary policy flag is supplied), so pip never launches its broken
  Android build-isolation subprocess (`/system/bin/app_process64 ... -> Unable to find class
  com/android/internal/os/ApplicationSharedMemory`) and never tries to build sdists. When no
  compatible wheel exists, pip fails fast with a clear `hint` explaining that source builds are
  disabled and to bundle native packages at build time via Chaquopy. Verified: `pip install numpy`
  now succeeds with numpy 2.6.0rc1 cp314 android_arm64_v8a in `.pydeps`, and `python_run` imports it
  (`np.arange(6).reshape(2,3).sum()` → 15).
- Added GNU CLI userland from Termux bionic packages (`bash`, GNU coreutils multicall, sed, gawk,
  findutils, tar, xz, zstd, diffutils, jq, git 2.98 + https remote helper, curl, wget, grep, gzip,
  bzip2):
  - executables in `jniLibs/arm64-v8a/libcli_*.so`, shared libs in `libul_*.so` (generated by
    `scripts/build-userland.py` from Termux `Packages` + debs via `scripts/fetch-userland.py`);
  - `assets/toolchains/userland-map.txt` drives symlinks in `local-opencode/bin` (first in PATH,
    135 command names) and `local-opencode/ul-libs` (SONAME links for `LD_LIBRARY_PATH`);
  - git layout in `local-opencode/libexec/git-core` (`GIT_EXEC_PATH`), empty templates dir
    (`GIT_TEMPLATE_DIR`), `GIT_PAGER=cat`, bundled `cert.pem` for curl/wget/git, `WGETRC`;
  - `SHELL` now points to bundled bash when present; `android_runtimes_status` reports userland
    availability/examples.
  - Verified on phone: bash 5.3.20, coreutils 9.12, sed 4.10, gawk 5.4.2, tar 1.35, xz 5.8.5,
    zstd 1.6.0, diff 3.12, grep 3.12, git 2.98.0 init/add/commit/log, curl HTTP 200 on https,
    wget fetched example.com, gzip round-trip. APK 159,985,640 bytes (~153 MB).

## 0.9.11-local.11 (versionCode 11)

- Python runtime packaging tools:
  - Chaquopy now bundles `pip` 26.3.1 and `setuptools` 84.2.1 (`OpenCodePlugins.kt` pip block);
  - added an `ensurepip` compatibility shim (`app/src/main/python/ensurepip/`): `version()` reports
    embedded pip 26.3.1, `bootstrap()` is a no-op because pip/setuptools are already present;
  - new tool `android_python_pip` runs pip in-process; `install ...` defaults to
    `--target <workspace>/.pydeps`, and `python_run` automatically adds `.pydeps` to `sys.path`.
    Pure-Python wheels work; native wheels built for other platforms are not loadable on bionic.
- TinyCC C compiler runtime (arm64 bionic, Termux `tcc` 0.9.28 + `ndk-sysroot` subset):
  - `libtcc_cli.so`, `libtcc.so`, compiled launcher `libtcc_wrap.so` in `jniLibs/arm64-v8a`;
    runtime headers/crt/tcc internals in `assets/toolchains/tcc-runtime.zip` (generated and
    gitignored, unpacked to `filesDir/toolchains/tcc` on first start);
  - `tcc` symlink in `local-opencode/bin` + `PATH` via launcher (injects `-B`/`-I`/`-L` and
    bionic crt objects/`-lc -lm -ldl` when linking);
  - new tool `android_c_run` compiles and runs C source in memory via `tcc -run` (avoids W^X);
  - `android_runtimes_status` now also reports TinyCC.
- `scripts/fetch-native.sh` downloads TinyCC + ndk-sysroot, builds the runtime zip, and compiles
  `scripts/tccwrap.c` when an NDK clang is available. `assets/toolchains/` added to `.gitignore`.
- Verified on phone `.11` via in-place `adb install -r` (data preserved): pip/setuptools/ensurepip
  versions; `android_python_pip install six` + import in `python_run`; `android_python_pip
  --version`; `android_c_run` output `C=42`; shell `tcc -run` output `T=42`; `tcc -o` links but
  executing `./t` is blocked by Android W^X (expected; use `tcc -run`/`android_c_run`).

## 0.9.11-local.10 (versionCode 10)

- Added hybrid scripting runtimes for the agent (no Termux app/environment required):
  - **JNI**: embedded CPython 3.14 via Chaquopy (in-process), exposed as `android_python_run`
    (code + timeout, captured stdout/stderr JSON, workspace cwd, trace-based timeout) and
    `android_python_info`; worker module `app/src/main/python/opencode_python.py`.
  - **CLI**: QuickJS-NG 0.18.0 (`libqjs_cli.so` + `libqjs.so` from Termux bionic debs) placed in
    `jniLibs/arm64-v8a`, exposed in `PATH` as `qjs` via symlink in `local-opencode/bin` (created by
    `CliRuntimes`), plus MCP tool `android_js_run`; `android_runtimes_status` reports both runtimes.
  - Chaquopy is applied by `opencode.android.application` convention plugin (shares build-logic
    classloader with AGP); `abiFilters` is now arm64-v8a only, removing ~15 MB of unused
    x86/x86_64/armeabi-v7a libjingle libs from the APK.
  - `scripts/fetch-native.sh` downloads/verifies QuickJS-NG alongside opencode/rg/pcre2.

## 0.9.11-local.9 (versionCode 9)

- Added native Android agent tools via an in-app Kotlin MCP server (`AndroidMcpServer` +
  `AndroidTools`):
  - loopback `127.0.0.1:4097` (or next free), random per-install Bearer token, MCP legacy
    Streamable HTTP (`POST /mcp`: initialize / tools/list / tools/call); injected into the local
    OpenCode server with `OPENCODE_CONFIG_CONTENT` so PC sync config overwrites never remove it;
  - old orphan local server from a previous process is restarted on cold start so it picks up the
    new env/MCP config;
  - 25 tools (`android_*`): device_info, clipboard_get/set, notifications_list, notify, apps_list,
    open_url, launch_app, share_text, open_settings, media_control, vibrate, tts_speak/stop, torch,
    contacts_search, sms_list/send, calendar_events, location, permissions_status,
    ui_dump/tap/swipe/type;
  - NotificationListenerService + AccessibilityService added (user enables in system settings);
    new manifest permissions (`MODIFY_AUDIO_SETTINGS`, `CAMERA`, `READ_CONTACTS`, `READ_SMS`,
    `SEND_SMS`, `READ_CALENDAR`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`), `<queries>` for
    launcher apps and TTS.
- Tested on phone `.9` via `adb install -r` (data preserved): model called `android_device_info`
  (device RMX3852/realme, Android 17, battery 89%) and `android_permissions_status` successfully.
  Build `.8` was cancelled mid-build (tool names were prefixed twice; fixed to unprefixed MCP names
  so model sees `android_<tool>`).

Versions are stamped with `OC_VERSION_NAME=0.9.11-local.N OC_VERSION_CODE=N`; Android package
`ai.opencode.mobilecode.local` (debug: `.local.debug`). Builds `.1`–`.16` were signed with the
local debug keystore; from `.17` releases are signed with the dedicated release key + v3 rotation
lineage so `adb install -r` preserves data. Upstream base: `anomalyco/opencode-mobile` `dev`
(2026‑12‑23), OpenCode server 2.6.7 bionic arm64.

## 0.9.11-local.7 (versionCode 7)

- Fixed slow/hanging PC sync on real configurations:
  - prune `bin/` (avoided 271 MB `~/.opencode/bin/opencode`), binary/media dirs (`visuals/` etc.)
    and binary extensions, 1 MiB per-file cap;
  - `getBytesLimited` in `PcSync` checks Content-Length and aborts stream over cap;
  - removed scanning of arbitrary PC project locations via `/api/skill?location=...` (was booting
    PC plugins/MCP servers for 44 projects); only default PC `/api/skill` is read;
  - concurrent directory listing (Semaphore 6) and file downloads (Semaphore 8);
  - overall 120 s sync timeout with localized error; 150 ms progress ticker.
- Verified on real PC via OpenTunnel: 57 config files, 10 skills, 6 credentials in ~10–15 s;
  progress observed `Проверка связи с ПК…` → `Файлы конфигурации: 49 из 57` → … →
  `Синхронизировано: файлов 57, навыков 10, подключений 6`; local sessions/data preserved.
- README translated to ru/es/de/fr/zh-CN/ja with language switcher, pushed to GitHub
  `ZuzeTt/opencode-local`; release `v0.9.11-local.7` has APK asset.
- Added maintainer docs in `docs/` and fork rules in root `AGENTS.md` (this change).

## 0.9.11-local.6 (versionCode 6)

- Added live sync progress to `PcSync`/`AppSyncSheet`: stages Connecting, ConfigFiles, Skills,
  Credentials, Applying with current/total; strings English+Russian.
- Parallel directory listing/download; removed arbitrary project-location skill scan.
- Removed timeout wrapper's blocking issue via `runInterruptible`/`runBlocking`.
- Found remaining hang at `Файлы конфигурации: 58 из 59`: was downloading 271 MB binary from
  `~/.opencode/bin/opencode` before size check; fixed in `.7`.

## 0.9.11-local.5 (versionCode 5)

- Performance pruning for sync (directories visuals/screenshots/images/...; binary extensions;
  1 MiB per-file cap; total bytes cap; project scan reduced to default + 4 recent concurrently).
- Overall timeout + localized `sync_error_timeout`; still sequential file download.
- Installed in place; data preserved. Still felt slow on real PC due project location boot and
  large file handling.

## 0.9.11-local.4 (versionCode 4)

- Final non-debuggable release after cleanup testing; still initial sync implementation (copied
  all config files up to 64 MB / 3000 files sequentially, queried up to 50 PC projects).
- Tested synthetic PC sync and cleaned fake test data; published first GitHub repo/release
  (`OpenCode-Local-0.9.11-local.4-arm64.apk`, sha `f3ddfff9…`), then superseded.

## 0.9.11-local.3 (versionCode 3, temporary debuggable)

- Temporarily `isDebuggable = true` release only to use `run-as` for inspecting/cleaning local
  test artifacts and reading local server password during tests. Never shipped as final.
- Reverted before `.4`.

## 0.9.11-local.2 (versionCode 2)

- Added PC → phone background sync feature:
  - `PcSync` engine (configs, skills, `/api/credential` providers, local `/api/location/reload`);
  - `AppFeaturePcSync`, sync UI `AppSyncSheet`, Settings → Синхронизация с ПК, drawer/settings
    delegate plumbing;
  - Resonance pairing re-enabled only for explicit pairing while local Home active; successful
    health probe of non-loopback PC while local Home active goes to `finishPcSyncPairing` (saves
    PC as secondary source, keeps local server active, opens sync sheet, starts sync);
  - auto-sync on app launch (`Action.Task` merges local start + `PcSyncRequested`) and on foreground
    return; manual «Синхронизировать» / «Забыть»; offline error status.
- Verified local data preserved across `.2` update and existing session continued working.

## 0.9.11-local (versionCode 1)

- Initial standalone fork:
  - bundled OpenCode 2.6.7 bionic aarch64 server as `jniLibs/arm64-v8a/libopencode_server.so`
    (from `bd-loser/opencode-bionic` v2.6.7), plus Termux `librg.so`/`libpcre2-8.so` for search;
  - `LocalServerRuntime` spawns server on 127.0.0.1 with private HOME/XDG/workspace, random Basic
    password, `OPENCODE_PASSWORD`, env for ripgrep; health polling;
  - `LocalServerService` foreground service (`specialUse`) + notification;
  - `AppFeature` `Action.Task` auto-starts/connects local server; onboarding hidden; new session
    opened on first run; boot/error screen; local retry;
  - package id `ai.opencode.mobilecode.local`, label `OpenCode Local`, teal icon, release signed
    with debug keystore;
  - build-logic `jvmToolchain(21)`.
- Verified on Realme GT Neo 6: fresh launch, chat pong/OK streaming, title generation, `bash` and
  `grep` tools, separate install next to official OpenCode 0.9.15.