# Release verification log

This log records on-device verification for OpenCode Local releases. Build/APK metadata and full
change descriptions live in [CHANGELOG.md](CHANGELOG.md); hashes for older releases are kept there
and in GitHub Releases.

## Test environment and policy

- Device used for fork verification: Realme GT Neo 6 (RMX3852), Android 17 / API 37, arm64-v8a.
- The official `ai.opencode.mobilecode` app stayed installed and untouched. The fork is installed
  alongside it as `ai.opencode.mobilecode.local`.
- Release updates are always installed with `adb install -r` using the same package and release
  signing key; `firstInstallTime`, sessions, local database, keys and synced config were preserved.
  Debug builds (`ai.opencode.mobilecode.local.debug`) are installed separately for permission-gate
  testing and removed afterwards.
- Network/tool tests use the phone's local server and MCP bridge; temporary test credentials, adb
  forwards and test files are cleaned up after testing.

## `0.9.15-local.14` — compact `tar.zst` toolchain packs (versionCode 39)

**Artifact:** `OpenCode-Local-0.9.15-local.14-arm64.apk`, 114875879 bytes, SHA-256
`62580b3a566e741292e7dbb9c993e0b74f19dfa695d60b7efd94a89b03a27ea3`, signed with the release key + v3 rotation lineage. Installed in place over `.13`
with `adb install -r`; versionCode 39 / versionName `0.9.15-local.14`, `firstInstallTime`
(2026‑12‑23 21:32:13) and app data/sessions preserved. Debug package removed afterwards; official
`ai.opencode.mobilecode` untouched.

**Changes verified:**

- **Native extractor (`libtarzst.so`, 88 KB):** host tests extracted a GNU/PAX tar.zst containing
  a 250-char-long path, executable script, regular files, symlink and hardlink; permissions and
  links matched. Crafted archives with `../evil.txt` and symlink target `../../evil.txt` were
  rejected before writing (`unsafe tar path...`, `unsafe symlink target...`).
- **Pack assets:** `manifest-v2.json` lists 11 packs with `format: "tar.zst"`; GitHub release
  `packs-v2` asset sizes/digests match `manifest-v2.json` (legacy zip assets remain in `packs-v1`). Total size 444,108,874 → 283,816,502 bytes
  (36.09% smaller); legacy zip assets remain in the same release.
- **On-device tar.zst install with parallel Range downloads (debug package, MCP bridge):**
  `toolchains_list` loaded 11 packs from `manifest-v2.json` (assets in `packs-v2`); installed
  `shell-tools` 1.2 (20,482,725 B extracted, 4.0 s), `clang` 23.1.8-6 (201,911,780 B extracted,
  30.0 s), `nodejs` 1.0 (107,377,563 B extracted, 30.1 s), compared with 9.3 s, 153.6 s and 108.5 s
  before parallel downloads; `toolchains_verify` checked the 3 installed packs in 676 ms, all ok;
  `node --version` → `v24.24.0`, `npm --version` → `12.2.3`, `npx --version` → `12.2.3`.
- **Release build/install:** `android/scripts/check.sh` passed; APK built with
  `scripts/release-local.sh`, signed, badging checked (versionCode 39 / versionName
  `0.9.15-local.14`) and installed with `adb install -r` over `.13`.

## `0.9.15-local.13` — Node.js pack, update/verify, backup/restore, cleanup and diagnostics (versionCode 38)

**Artifact:** `OpenCode-Local-0.9.15-local.13-arm64.apk`, 114826655 bytes, SHA-256
`c59048dd01b3c6a062b90edc8bae09d8f00241cf3f82fba36f7921ef6e73887b`, signed with the release key + v3 rotation lineage. Installed in place over `.12`
with `adb install -r`; versionCode 38 / versionName `0.9.15-local.13`, `firstInstallTime`
(2026‑12‑23 21:32:13) and app data/sessions preserved. Debug package removed afterwards; official
`ai.opencode.mobilecode` untouched.

**Changes verified (debug package, Realme RMX3852 / Android 17; MCP bridge over adb forward):**

- **MCP surface:** `tools/list` returns 45 tools including `toolchains_update_all`,
  `toolchains_verify`, `diagnostics_export`, `auto_cleanup`, `backup_create`, `backup_restore`,
  `backup_list`.
- **Node.js pack (manual install of the built pack + clang 23.1.8-6):** `node --version` →
  `v24.24.0`; `node -e "console.log(process.version, process.platform, process.arch)"` → `v24.24.0
  android arm64`; `node -e` reports ICU 79.1; `npm --version` → `12.2.3`; `npx --version` →
  `12.2.3`; `corepack --version` → `0.37.0`; `node -e "fetch('https://example.com')..."` → `HTTPS
  200` (cert bundle via `NODE_EXTRA_CA_CERTS`). Required fix: preload node pack `libc++_shared.so`
  before clang's `oc-run` libc++ (Node 24 needs `__hash_memory`).
- **Update all / verify all:** `toolchains_verify` checked `clang` + `shell-tools` in 449 ms, both
  ok; after removing the `shellcheck` wrapper link it correctly reported `Command 'shellcheck' is
  not linked in PATH`. After editing shell-tools metadata version to 1.1 and restarting,
  `toolchains_update_all` returned `started: 1`, updated shell-tools to 1.2 and verify passed again.
- **Backup/restore:** `backup_create` wrote a 5-file (593,139 B source, 33 ms) ZIP; after removing
  `backup-test.txt` from workspace, `backup_restore` restored it (`hello-backup`), wrote
  `files/backups/pre-restore-20261227-125348.zip`, reported `restored_home/workspace/settings=true`,
  and the local server restarted on a new PID (26656).
- **Auto cleanup:** created a 3-day-old 123,456 B temp file and old `pre-restore-*.zip` files;
  `auto_cleanup` freed 223,456 B (temp 120.6 KB, old backups 97.7 KB) and trimmed backups to the
  newest 3.
- **Diagnostics:** `diagnostics_export` produced a 5,341 B ZIP with `metadata.txt`, `report.txt`,
  `samples.csv`, `server-log-tail.txt`, `opencode-log-tail.txt`; samples showed server PSS settling
  from 228.7 MB to ~188.5 MB, app CPU 0.8–8.8% after startup, server CPU 1.0–2.8%.
- **Release build/install:** `android/scripts/check.sh` passed; release APK built with
  `scripts/release-local.sh`, signed, badging checked (versionCode 38 / versionName
  `0.9.15-local.13`) and installed with `adb install -r` over `.12`.

## `0.9.15-local.12` — experimental AMOLED pure-black option (versionCode 37)

**Artifact:** `OpenCode-Local-0.9.15-local.12-arm64.apk`, 114765215 bytes, SHA-256
`e19c8d1672aae2a198085aa7e05a9ed4dda336cb57e05b07d4f39724462ee0fa`, signed with the release key + v3 rotation lineage. Installed in place over `.11`
with `adb install -r`; versionCode 37 / versionName `0.9.15-local.12`, `firstInstallTime`
(2026‑12‑23 21:32:13) and app data/sessions preserved. Debug package removed afterwards; official
`ai.opencode.mobilecode` untouched.

**Changes verified (debug package, Realme RMX3852 / Android 17):**

- Navigation via UI automation: hamburger → Settings → Appearance shows the new **AMOLED pure black
  (experimental)** toggle row with footer text, default off.
- Pixel sampling before enabling (dark mode, OpenCode theme): Appearance screen background RGB
  `(22, 22, 22)`. After enabling: background `(0, 0, 0)`, cards `#060606` `(6, 6, 6)`, switch shown
  on while keeping the blue accent. After going back, the main screen background sampled `(0, 0, 0)`,
  the composer card `(14, 14, 14)` and the send/neutral control `(18, 18, 18)` (`#121212`); the
  opened session drawer canvas/chrome sampled `(0, 0, 0)` after the drawer overrides.
- Persistence: after reinstalling the debug APK and relaunching, the main screen was still pure
  black (saved `appearance-amoled-black` value in DataStore); toggle remains user-controlled.
- Light mode is unaffected by design (`amoledBlack = amoledBlack && isDark`); unit test
  `ThemePaletteTests.amoledBlackOverridesOnlyDarkSurfaces` passes via `:core:testDebugUnitTest`.
- Release build/install: APK built with `scripts/release-local.sh`, signed, badging checked
  (versionCode 37 / versionName `0.9.15-local.12`), installed with `adb install -r` over `.11`.

## `0.9.15-local.11` — toolchain compatibility, storage, diagnostics and release tooling (versionCode 36)

**Artifact:** `OpenCode-Local-0.9.15-local.11-arm64.apk`, 114761119 bytes, SHA-256
`d98d7b89f4e36bbeb3782d81e1bf9ead873e2c7beec0ed42fff483d47e1095cd`, signed with the release key + v3 rotation lineage. Installed in place over `.10`
with `adb install -r`; versionCode 36 / versionName `0.9.15-local.11`, `firstInstallTime`
(2026‑12‑23 21:32:13) and data/sessions preserved. Debug package installed separately for the
tests below and removed afterwards; official `ai.opencode.mobilecode` untouched.

**Changes verified (debug package, Realme RMX3852 / Android 17 / API 37; MCP bridge over adb
forward):**

- **psutil sdist auto-patch:**
  - `python_pip install psutil --only-binary=:all:` failed fast in 1.7 s with the existing hint
    ("No compatible Android wheel was found...").
  - `python_pip install psutil --no-binary=:all:` downloaded `psutil-7.2.2.tar.gz`, built with
    the Clang pack (`clang 23.1.8-6`) and produced
    `psutil-7.2.2-cp36-abi3-android_24_arm64_v8a.whl` (117,147 bytes) in 11.6 s; pip reported
    `Successfully installed psutil-7.2.2`.
  - `python_run` then printed `7.2.2 8 True ode.local.debug` from `psutil.__version__`,
    `psutil.cpu_count()`, `psutil.virtual_memory().total > 0` and `psutil.Process().name()`.
- **Toolchain smoke tests/rollback:** `clang` 23.1.8-6 installed (201,911,780 bytes) and passed
  file validation + `clang --version` smoke test; `shell-tools` 1.2 installed and passed
  `shellcheck --version`. Installed packs remained listed and `storage_status` matched.
- **Storage/cache:** `storage_status` reported 171,465,555,968 free bytes, `clang` pack
  201,911,780 bytes and 3,118,963 bytes of pip cache; `storage_cleanup` freed 3,118,963 bytes,
  pip cache became 0 and the installed pack stayed at 201,911,780 bytes.
- **Diagnostics report:** `diagnostics_report` created a 7,027-byte report under
  `Android/data/ai.opencode.mobilecode.local.debug/files/diagnostics/` with summary
  `OpenCode Local 0.1.0 (1) · realme RMX3852 · Android 17 (API 37)`; report sections include app/
  device, memory, storage, toolchains and redacted logs.
- **MCP surface:** `tools/list` now exposes 38 tools (was 35), including `storage_status`,
  `storage_cleanup` and `diagnostics_report`.
- **Update check:** `SharedKeys.updateCheckOnStartup` defaults to false; debug package started
  with no update check; manual check code path unchanged.
- **Release build/install:** `android/scripts/check.sh` passed; release APK built, signed and
  verified with `aapt2` badging (versionCode 36, versionName `0.9.15-local.11`), installed with
  `adb install -r` over `.10`; local server started on port 4096 and app data/sessions remained.

## `0.9.15-local.10` — lower foreground server memory (versionCode 35)

**Artifact:** `OpenCode-Local-0.9.15-local.10-arm64.apk`, 114,740,639 bytes, SHA-256
`24e5768e0699d9076ab759db442c7a23e323b7ed179758d291389124e9a8a848`, signed with the release key +
v3 rotation lineage. Installed in place over `.9` with `adb install -r`; versionCode 35 /
versionName `0.9.15-local.10`, `firstInstallTime` (2026‑12‑23 21:32:13) and data/sessions preserved.

**Changes verified:**

- **Lazy models.dev catalog:** compiled provider index + per-provider gzip snapshots
  (`scripts/patches/opencode/lazy-models-catalog.patch`, applied by build script).
  - Fresh standalone server with `OPENCODE_DISABLE_MODELS_FETCH=1`: `/api/integration` lists 341
    provider integrations from the lightweight index; `/api/provider` initially exposes only
    `opencode` (10 free models). Connecting a credential at runtime
    (`POST /api/integration/groq/connect/key`) returned 204; within 2 s `groq` appeared in
    `/api/provider` and `/api/model` grew from 10 to 17 models (`opencode` 10 + `groq` 7) without
    restarting the server.
  - Phone config: `/api/model` still returns 138 models (`console-alibaba` 49, `alibaba` 47,
    `opencode-go` 32, `opencode` 10), and `/api/provider` still lists all enabled providers.
  - Disabled models (`providers.opencode.models[*].disabled=true`, 108 entries in the synced
    config) are removed from Provider/Model state rather than retained disabled.
- **Mobile flags:** `OPENCODE_DISABLE_FILEWATCHER=1`, `OPENCODE_DISABLE_FFF=1`,
  `OPENCODE_DISABLE_CLAUDE_CODE=1`, `BUN_DISABLE_SOURCE_CODE_PREVIEW=1` added to the local server
  environment; failed watcher errors/threads no longer appear and file search uses ripgrep.
- **File-backed loader + idle trim:** on the phone release build, `dumpsys meminfo <server>`
  showed `Other mmap` (~20–37 MB clean/dirty) and no `Memfd` entry, confirming file-backed loading
  under `untrusted_app` (memfd fallback stays available). Loader stub 61,016 bytes; raw server
  159,189,256 bytes, payload container 46,662,842 bytes.
- **Phone measurements (release build, same data/config):**

  | Point | Server PSS | Other mmap | Unknown | App PSS |
  | --- | --- | --- | --- | --- |
  | t+10 s (pre-idle GC) | 235.6 MB | 23.5 MB | 211.2 MB | ~65.6 MB |
  | t+60 s | 215.7 MB | 33.5 MB | 181.4 MB | ~61.3 MB |
  | t+120 s | 200.7 MB | 22.5 MB | 177.4 MB | ~63.8 MB |
  | t+170 s | 207.8 MB | 27.4 MB | 179.5 MB | ~61.2 MB |

  Later checks ranged ~200–215 MB server PSS; `.9` was ~284 MB after GC (memfd ~60–70 MB +
  decoded heap). Foreground idle CPU: server ~1.1–1.6%, app ~0–1% periodic.
- **Background/reopen:** HOME + 48 s → server process and foreground service stopped; app alone
  ~63.5 MB PSS at ~0.08% CPU. Reopening the app restarted `libopencode_server.so` on port 4096 in
  ~1.1 s, restored the foreground notification and loaded a session/new-session UI over existing
  data.
- **Functional/UI checks:** existing session view and new-session workspace list rendered in
  screenshots; app launched with local server on port 4096; no FATAL/ANR entries in logcat.
  Test artifacts/standalone servers/forwards cleaned; `.10` left installed; official package
  untouched.

## `0.9.15-local.9` — power optimization (versionCode 34)

**Artifact:** `OpenCode-Local-0.9.15-local.9-arm64.apk`, 114,580,895 bytes, SHA-256
`7804d16662bf9328f7fb2f76f29204cf123fc47242ad93f377aeafcf75136a21`, signed with the release key +
v3 rotation lineage. Installed in place over `.8` with `adb install -r`; versionCode 34 /
versionName verified, `firstInstallTime` (2026-12-23 21:32:13) and data/sessions preserved.

**Verified on device:**

- Release build launches, foreground service runs, local server starts on `127.0.0.1:4096` and the
  existing session history loads.
- Idle CPU and memory measurements (`dumpsys meminfo`, `/proc/<pid>/stat` over 10–100 s windows):

  | State | App CPU | Server CPU | App PSS | Server PSS |
  | --- | --- | --- | --- | --- |
  | `.8` foreground idle (baseline) | ~0.6–0.9% | ~1.2–1.7% | ~132 MB | ~244 MB (+29 MB swap) |
  | `.8` background (baseline) | ~0.05–0.1% | ~1.0–1.5% | — | server stayed running |
  | `.9` foreground idle | ~0–0.2% | ~0.9% steady, short GC burst ~3.5% over 10 s at 60 s | ~63–75 MB | ~284 MB after GC |
  | `.9` background after ~40–48 s | ~0.07% | stopped | ~59 MB (+23 MB swap) | stopped |

  In `.8` background the combined app + server PSS was ~390–450 MB and the foreground notification
  stayed; in `.9` both the server process and the notification were gone.

- Background idle shutdown: pressing Home with no active session/pip/toolchain/PC-sync job stopped
  the server process and foreground notification within ~40–48 s. Reopening the app restarted the
  server on the saved port `4096`; event streams reconnected and data was preserved.
- Debug build verified the same shutdown with a non-default port (`45119`) preserved across
  restart, and verified that active-session/pip/toolchain/PC-sync guards keep the server alive.
- Standalone server tests: default idle ~3.05% CPU vs tuned ~0.45–0.9% CPU; fresh PSS
  ~160–169 MB. Server power env values are in [ARCHITECTURE.md](ARCHITECTURE.md).

## `0.9.15-local.8` — C++ extensions + background pip jobs (versionCode 33)

**Artifact:** `OpenCode-Local-0.9.15-local.8-arm64.apk`, 114,576,799 bytes, SHA-256
`584e146fc4ae06e2aa9f86a64497f62baa3fe76b2d8498ed5f2fc21a95a9aec4`.

- Bundled NDK r28c `libc++_shared.so` in `jniLibs/arm64-v8a/` so C++ pip extensions load in
  in-process `python_run` as well as CLI Python.
- Verified on phone: `ujson` 6.1.0 sdist built and imported in `python_run` (`ujson.dumps` works).
- A 44 s pip build returned a background job after ~30 s and completed through
  `python_pip_status` polling. Default timeout 600 s / max 3600 s verified.
- Installed in place over `.7`; debug/test artifacts cleaned up afterwards.

## `0.9.15-local.7` — pip source builds (versionCode 32)

**Artifact:** `OpenCode-Local-0.9.15-local.7-arm64.apk`, 114,175,315 bytes, SHA-256
`8187688f15f2b07ad0337cabe0d77abf1b37351ba318dffa96dbe8c79af5d6ed`.

- `python_pip` builds sdists with PEP 517 build isolation instead of forcing `--only-binary=:all:`.
  Embedded `sys.executable` points to the standalone CLI Python for hook subprocesses; pip runner
  symlinks, CPython 3.14.8 Android headers, `oc_android_site.py`/`.pth` sysconfig fixes and compiler
  environment exports were verified.
- Verified on phone: `markupsafe` sdist produced a `cp314-android_24_arm64_v8a` wheel and the
  compiled `_speedups` extension imported. Installed in place over `.6`, data preserved.

## `0.9.15-local.6` — loader identity, `ld`, CMake Templates and Go DNS (versionCode 31)

**Artifact:** `OpenCode-Local-0.9.15-local.6-arm64.apk`, 113,683,713 bytes, SHA-256
`e488992dfcbff3eda72258d5a0766ba73ac78e643635446a4c794845a58fa0ec`.

- `libtool_loader.so` reports the multicall wrapper path for `/proc/self/exe`, normalizes `argv[0]`
  and exports `OC_PROGRAM_NAME`/`OC_PROGRAM_PATH`, fixing Perl `$^X` in OpenSSL Makefiles;
  `ToolEnvironment` exports `OPENCODE_DNS_SEARCH` alongside `OPENCODE_DNS_SERVERS`.
- Pack updates verified: Clang `23.1.8-6` adds `ld`/`aarch64-linux-android-ld` through LLD's GNU
  driver (`-print-prog-name=ld` returns an absolute path); build-tools `1.4` bundles CMake
  `Templates/` for CPack; go-tools `1.3` reads `OPENCODE_DNS_SERVERS`/`OPENCODE_DNS_SEARCH` in its
  patched pure-Go resolver and makes `os.Executable()` honor `OC_PROGRAM_PATH`.
- Installed in place over `.5`, data preserved.

## Earlier `0.9.15-local` releases

| Release | versionCode | Verified behaviour |
| --- | --- | --- |
| `0.9.15-local.5` | 30 | `liboc_exec_shim.so` injected via `LD_PRELOAD` for all app-spawned processes; emulated exec/spawn and `/tmp`/`/bin`/`/usr/bin` mapping; static coreutils/bmake exec fallback; verified `/system/bin/sh -c './sc.sh'`, `make SHELL=/bin/sh`, `env ./tls5`, Python `subprocess`, Perl `system`. |
| `0.9.15-local.4` | 29 | W^X script fallback in bundled Bash, `oc-run` shebang handling, `make` forced to patched Bash, `/tmp` path shim for static bash/coreutils; verified redirections, `touch /tmp/...`, `mktemp /tmp/...`, `make` recipes and `oc-run ./sc.sh`. |
| `0.9.15-local.3` | 28 | `oc-run` TLS `.tdata` fix via `/system/bin/linker64` + memfd; loader path shim; Clang `23.1.8-3`/GCC `1.1` compat packs; verified on release app. |
| `0.9.15-local.2` | 27 | Parallel background toolchain downloads with dependency staging, cascading removal and GCC-compatible pack; verified through Settings. |
| `0.9.15-local.1` | 26 | Reset local counter on upstream `android/v0.9.15`; in-app updater verified: GitHub release check, progress, SHA-256/package/signature verification and system installer handoff with data preserved. |

Hashes and full descriptions for these releases are in [CHANGELOG.md](CHANGELOG.md).

## Earlier `0.9.11-local` releases

| Release | versionCode | Verified highlights |
| --- | --- | --- |
| `.25` | 25 | `media-tools` 1.1 (ffmpeg/ffprobe, ImageMagick, Tesseract eng/rus/OCR), `doc-tools` 1.2 (qpdf, poppler, pandoc), `shell-tools` 1.2 (ShellCheck); static ET_EXEC loader mapping; installed in place. |
| `.24` | 24 | `go-tools` 1.2 (Go 1.27.5, `gh`, `shfmt`, `dlv`); verified `go build` + `oc-run`, `go run`, cgo, DNS lookup, `go test`, `go vet` on phone. |
| `.23` | 23 | `build-tools` 1.3 (CMake, Ninja, Meson, m4, Perl, Autoconf, Automake, Libtool); verified CMake/Meson/Autotools sample projects and libtoolize. |
| `.22` | 22 | MCP `toolchains_list/install/remove` bridge; `rust-tools` 1.100.1-3 (`rustfmt`, clippy, rustdoc, rust-analyzer) verified on phone. |
| `.21` | 21 | `pip`/`pip3`/`pip3.14` commands in PATH; `pytest` console scripts from `.pydeps`; TCC `.ready-v3` marker re-extraction verified. |
| `.20` | 20 | ThinLTO Clang/Rust packs, automatic dependencies, standalone Python CLI, `make`/`pkg-config`, 600 s `python_run` timeout, stale symlink cleanup; extensive debug/release checks. |
| `.19` | 19 | First downloadable Clang/Rust packs in the release app; Rust/Cargo build scripts, proc macros, crates.io and C dependencies through `oc-run`. |
| `.18` | 18 | Confirmation gate narrowed to `sms_send`/`ui_tap`/`ui_swipe`/`ui_type` with Allow once/Allow for session/Deny; background dialog verified with debug build; Android-only cleanup. |
| `.17` | 17 | Zstd in-memory server/CLI loaders, release signing key + v3 rotation lineage (in-place update over debug-signed `.16`), 24 `PcSyncTests`. |
| `.16` | 16 | All remaining CLI/runtime binaries self-built from source with LTO; no Termux packages; APK 128,688,189 bytes. |
| `.15` | 15 | Self-built OpenCode server; confirmed `execve` of memfd/app-storage binaries is blocked on Android 17, motivating `.17`'s in-process loaders. |
| `.14` | 14 | Image attachments stored as deduplicated media blobs and exposed as file paths to the model. |
| `.10`–`.13` | 10–13 | Hybrid Python/QuickJS/TinyCC runtimes, GNU userland and pip fixes verified on phone (earlier Termux-based binaries were replaced by self-built ones in `.16`). |
| `.9` | 9 | First Android MCP tools; `android_device_info` and `android_permissions_status` verified via chat. |

## Cross-release checks

- **Data preservation:** every release update verified that app data and session history survived
  `adb install -r` with `firstInstallTime` unchanged.
- **Signing:** release APK signature and v3 rotation lineage checked with `apksigner verify
  --print-certs`; in-place update from debug-signed `.16` to release-key-signed `.17` worked via
  lineage. Later releases use the same release key.
- **Cleanup:** after each device test, the debug package, temporary adb forwards, test files and
  synthetic credentials were removed; the release app was left installed and the official package
  untouched.
- **Known exclusions:** legacy upstream onboarding/live-activity tests (about 18) still assume a
  remote-only Home and are excluded from the fork test gate; full details are in
  [MAINTAINERS.md](MAINTAINERS.md) and [BUILDING.md](BUILDING.md).
