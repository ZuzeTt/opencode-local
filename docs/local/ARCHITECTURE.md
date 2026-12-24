# Architecture of OpenCode Local (fork)

## Big picture

```
┌──────────────────────────── Android app process (ai.opencode.mobilecode.local) ────────────────────────────┐
│                                                                                                             │
│  MainActivity ──starts──► LocalServerService (foreground, specialUse, notification id 4096)                │
│       │                        │ ensureStarted()                                                           │
│       │ AppView LaunchedEffect│                                                                            │
│       ▼                        ▼                                                                            │
│  AppFeature store ──Action.Task──► LocalServerRuntime.ensureStarted(context)                              │
│       │                                   │ spawns child process                                           │
│       │                                   ▼                                                                │
│       │                       libopencode_server.so (zstd loader stub, ~59 KB) → payload → memfd           │
│       │                       → android_dlopen_ext → OpenCode 2.6.7 serve --hostname 127.0.0.1             │
│       │                         --port 4096 (Bun/bionic arm64, app UID, private dirs; raw payload)         │
│       │                                   ▲                                                                │
│       │  normal OpenCodeClient/SSE         │ HTTP Basic auth opencode:<random prefs password>              │
│       └───────────────► http://127.0.0.1:4096 ─────────────────────────────────────────────────────────────┘│
│                                                                                                             │
│  AppFeaturePcSync ──► PcSync.sync(context, pcServer) ──► PC OpenCode server (paired, LAN or OpenTunnel)    │
│       ▲  progress / status / counts                                                                         │
│  AppSyncSheet (ModalBottomSheet, Settings → «Синхронизация с ПК»)                                           │
└─────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
```

The official app's entire UI (sessions, transcript, SSE, models, connections, permissions, files,
voice) is unchanged. The fork replaces "connect to a PC" with "run a server on this phone and
connect the UI to loopback", and adds an optional PC pull-sync path.

## Key source files (all under `android/app/src/main/kotlin/ai/opencode/app/`)

| File | Responsibility |
| --- | --- |
| `local/LocalServerRuntime.kt` | Singleton runtime that starts/reuses `nativeLibraryDir/libopencode_server.so`. Creates `files/local-opencode/{home,workspace,tmp,logs}`, sets env, picks port (4096 if free, else ephemeral), generates 32-char URL-safe password in `shared_prefs/local_opencode_server.xml`, health-checks `GET /api/info` every 150 ms up to 30 s, returns `LocalServerHandle.asServer()` (`OpenCodeServer` with name `On This Phone`). Exposes `localConfigDir(context)` for sync. |
| `local/LocalServerService.kt` | Foreground service (`foregroundServiceType="specialUse"`, permission `FOREGROUND_SERVICE_SPECIAL_USE`, channel `local_opencode_server`, id 4096) keeping the app process alive while the agent works in background / screen is off. Calls `LocalServerRuntime.ensureStarted` on start. |
| `sync/PcSync.kt` | The PC → phone pull engine; see [PC_SYNC.md](PC_SYNC.md). |
| `AppFeaturePcSync.kt` | Sync state (`PcSyncUiState`, `PcSyncPhase`, `PcSyncProgress`), `startPcSync` effect + progress ticker, `finishPcSyncPairing`, `rememberSyncSource`, `removeSyncSource`, `pcSyncProgressUpdated`, `pcSyncFinished`, `pcSyncSources()`, `OpenCodeServer.isLocalServer`. |
| `AppSyncSheet.kt` | Compose bottom sheet: description, per-PC status/progress/counts, «Синхронизировать», «Забыть», «Подключить ПК». |
| `AppFeature.kt` | State adds `localServerStarting/localServerError`, `syncSources`, `isSyncSheetOpen`. Actions: `LocalServerReady`, `LocalServerRetryTapped`, `SyncSheetClosed`, `SyncPairPcTapped`, `PcSyncRequested/Finished/ProgressUpdated`, `SyncSourceRemoved`. `Action.Task` → `localServerTask()` merges local start + auto-sync effects. `localServerReady` → `selectServer(local, arrival = firstComputer when no saved servers)`. `healthResponse` intercepts a successful non-loopback target while local Home is active → `finishPcSyncPairing`. `ForegroundChanged(true)` also queues `PcSyncRequested` for saved PCs. |
| `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | `showsResonance` is true only for explicit overlay (`resonance.isPresented`), active landing, or first-run (which the fork never triggers automatically). `beginPairing`/`pair` keep a local Home alive and set `resonance.isPresented = true` so pairing a PC over local Home works through the normal Resonance pairing UI (scan / paste `…/auth/connect/<code>` / manual address / deep link) but lands in sync-pairing, never switching servers. |
| `AppView.kt` | Observes local boot state; shows `LocalServerBootView` while starting/connecting or on error with Retry (English + Russian strings). Renders `AppSyncSheet` when `isSyncSheetOpen && !showsResonance`. |
| `MainActivity.kt` | `onStart()` calls `LocalServerService.start(this)` (wrapped in `runCatching`; `Action.Task` is the fallback starter). |
| `ai/opencode/feature/settings/...` | `SettingsView` adds row «Синхронизация с ПК» / "Sync with PC" sending `SettingsDelegate.OpenSync`; `SettingsFeature.SettingsDelegate.OpenSync` added. |
| `ai/opencode/feature/drawer/HomeFeature*.kt` | `HomeFeature.DelegateAction.SyncRequested` added and wired from `SettingsDelegate.OpenSync`; AppFeature opens the sheet. Existing `AddServerRequested` from drawer/server switcher still opens Resonance, which now becomes sync-pairing when local Home is active. |
| `app/build.gradle.kts` | `applicationId = "ai.opencode.mobilecode.local"`, `packaging.jniLibs.useLegacyPackaging = true`, `keepDebugSymbols` for bundled native libs (`libopencode_server.so`, `libopencode_server_payload.so`, `libcli_loader.so`, `libcli_payloads.so`, `librg.so`, `libqjs_cli.so`, …), release signed with the dedicated release keystore when `keystore/release.properties` exists (otherwise unsigned; never debug fallback). |
| `app/src/main/AndroidManifest.xml` | `android:extractNativeLibs="true"`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT` permissions, `LocalServerService` declaration, `ToolConfirmationActivity` (`android:launchMode="singleTop"`, `Theme.OpenCode.Confirm`, not exported, no history/excluded from recents), camera/telephony `<uses-feature required=false>`. Debug app id suffix `.debug`, label `OpenCode Local Dev`. |
| `local/ToolConfirmation.kt` | Confirmation gate for dangerous `android_*` tools: `DANGEROUS_TOOLS` (exactly `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`), `requireApproval` (high-priority notification/FGSI, FIFO queue, 90 s timeout, three-button `ToolConfirmationActivity`, per-tool in-memory `allowedForSession`, Settings toggle `toolConfirmationEnabled`, `confirmationBlocker` fail-fast, explicit PendingIntent on unlocked screen). |
| `local/AndroidMcpServer.kt` / `local/AndroidTools.kt` | MCP tools/list description appends confirmation note for dangerous tools; `AndroidTools.call` invokes `ToolConfirmation.requireApproval` before the handler (no-op for non-dangerous tools or when the Settings toggle is OFF). |
| `build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)` (upstream uses 17) so local builds work with JDK 21/25 daemon. |
| `app/src/main/jniLibs/arm64-v8a/` (gitignored) | Self-built payloads from `scripts/fetch-native.sh` (`.17`, unchanged in `.18`): `libopencode_server.so` ~59 KB zstd loader stub + `libopencode_server_payload.so` (46,504,634-byte `OCZSTD1` container, raw OpenCode 2.6.7 bionic arm64 158,992,648 bytes); `libcli_loader.so` + `libcli_payloads.so` (3,519,851-byte `OCZCLI1` container with 18 static musl PIE payloads, 129 aliases); `librg.so` ~3.5 MB (self-built ripgrep 16.0.0 Rust bionic, **no PCRE2**); `libqjs_cli.so` (self-built QuickJS-NG 0.18.0 static-PIE); `libtcc_cli.so` + `libtcc_wrap.so` + `assets/toolchains/tcc-runtime.zip` (self-built TinyCC 0.9.28; no `libtcc.so`); bionic dynamic `libcli_*.so` for curl/wget/git and `libul_*.so` (`libul_libcrypto.so`/`libul_libssl.so` OpenSSL 4.1.1, `libul_libcurl.so` libcurl 8.24.0). Removed in `.16`: `libpcre2-8.so`, `libqjs.so`, `libtcc.so`; raw static `libcli_*.so` no longer shipped since `.17`. |

## Native payload compression — zstd loaders (`.17`, unchanged in `.18`)

Android 17 W^X/SELinux blocks `execve` of binaries from app storage or `memfd` for targetSdk 37
(the `.15/.16` blocker), but in-process execution of anonymous executable memory is allowed.
Since `.17` all bulky self-built executables are stored compressed in gitignored `jniLibs`:

- **Server loader**: `libopencode_server.so` is a ~59 KB stub (`scripts/zstd_server_loader.c`)
  linked with the zstd 1.6.0 decompressor amalgamation. On start it reads the sibling
  `libopencode_server_payload.so`, validates the trailing `OCZSTD1` footer
  (`magic, offset, comp_size, raw_size`), creates a `memfd` (`memfd_create("ocserver")`),
  `ftruncate`s it to `raw_size` (158,992,648 bytes), `mmap`s and `ZSTD_decompress`es the `zstd -22
  --ultra` payload (container total 46,504,634 bytes including dummy ELF prefix + footer), then
  loads it with `android_dlopen_ext("libopencode_server.so", RTLD_NOW | RTLD_GLOBAL,
  ANDROID_DLEXT_USE_LIBRARY_FD)` on the memfd. It finds the loaded base via `dl_iterate_phdr`
  (`memfd:ocserver`), scans the ELF entry stub for `ADRP`+`LDR` to resolve `main` from the GOT,
  and invokes `main(argc, argv, envp)` directly. No `execve` of the server payload.
- **CLI loader**: static musl PIE tools (bash, coreutils, sed, grep, gzip, tar, xz/zstd, diffutils,
  findutils, gawk, bzip2, jq — 18 payloads / 129 command aliases) are compressed with `zstd -22
  --ultra` into `libcli_payloads.so` (`OCZCLI1` container, 3,519,851 bytes: dummy ELF prefix +
  frames + index + footer). `assets/toolchains/userland-map.txt` maps those commands to
  `libcli_loader.so` instead of the raw `libcli_*.so`. `scripts/zstd_cli_loader.c` looks up the
  requested basename (or `OC_PAYLOAD` override; `OC_PAYLOAD_CONTAINER` selects container),
  decompresses into heap memory, maps the ELF `PT_LOAD` segments into anonymous memory with
  segment protections and jumps to the musl `_start` entry with a crafted auxv. No `execve` and
  no file written to disk. Bionic dynamic network tools/libs (curl/wget/git helpers, `libul_*`),
  QuickJS (`libqjs_cli.so`), ripgrep (`librg.so`) and TinyCC (`libtcc_cli.so`/`libtcc_wrap.so`)
  remain regular `jniLibs` files executed from `nativeLibraryDir`.
- Build: `scripts/fetch-native.sh` = `build-opencode-android.sh` → `build-selfbuilt-userland.sh` →
  `build-zstd-loaders.sh`; host `zstd` is required. `build.gradle.kts` keeps payload containers in
  `keepDebugSymbols` so AGP does not strip/rename them. Details & failure modes in
  [BUILD_TEST.md](BUILD_TEST.md) and [TROUBLESHOOTING.md](TROUBLESHOOTING.md).

## Release signing, confirmation gate and CI (`.18`, latest published; signing from `.17`)

- **Release signing** (unchanged from `.17`): `.1`–`.16` used the local debug keystore. Since `.17`, when
  `keystore/release.properties` exists, `app/build.gradle.kts` configures the release signing config
  from the dedicated PKCS12 keystore `keystore/release.p12` (gitignored `keystore/`); otherwise the
  release APK is unsigned (no debug fallback). `scripts/sign-release.sh` signs Gradle's
  `app-release.apk` in place with the release key + v3 proof-of-rotation lineage (`rotation.lin`,
  `--rotation-min-sdk-version 33`, v1/v2 off, v3 on) and verifies. Release cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`; lineage chains from old debug
  cert `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`. Back up `keystore/`; a
  changed key without lineage would break `adb install -r` data preservation. `.18` is signed with
  the same release key (`54da7a7b…`) and installed in place over `.17` with data/sessions
  preserved.
- **Confirmation gate (shipped in `.18`)**: `AndroidMcpServer` exposes
  31 tools; `AndroidTools.call` checks `ToolConfirmation.requiresConfirmation(name)` and calls
  `ToolConfirmation.requireApproval`. `DANGEROUS_TOOLS` is narrowed to exactly **4 tools**:
  `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`. The other 11 tools that `.17` listed
  (`clipboard_set`, `notify`, `open_url`, `launch_app`, `share_text`, `open_settings`,
  `media_control`, `vibrate`, `tts_speak`, `tts_stop`, `torch`) no longer require confirmation
  since `.18`.
  - **Dialog & session allowance**: `ToolConfirmationActivity` shows three buttons — **Allow once /
    Allow for this session / Deny**. `ToolConfirmation` keeps an in-memory per-tool
    `allowedForSession` set; "Allow for this session" adds that tool so later calls of that tool
    skip the dialog until app process restart. Deny returns
    `User denied confirmation for android_<name>`; 90 s timeout returns
    `Confirmation timed out for android_<name> (no response from user)`.
  - **Settings**: Settings → Phone tools has **"Confirm dangerous tools"** (`SharedKeys.
    toolConfirmationEnabled`, default ON). When OFF, `requireApproval` is a no-op (tools run without
    prompting); when ON it asks unless the tool is allowed for the session. On Android 14+, if
    `NotificationManager.canUseFullScreenIntent()` is false, Settings shows **"Allow full-screen
    confirmations"** opening `ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT` (fallback: app notification
    settings). `requireApproval` calls `confirmationBlocker` and fails fast with a clear
    `ToolException` if notifications are disabled, `POST_NOTIFICATIONS` permission is missing, or
    full-screen intent is not allowed — instead of waiting 90 s.
  - **Launch mechanism**: no direct `startActivity`. `ToolConfirmation` posts a high-priority
    `NotificationCompat` notification on channel `tool_confirmations` (`IMPORTANCE_HIGH`), category
    call, ongoing, `timeoutAfter` 90 s, tag `tool_confirmation` id `4100`, with
    `setFullScreenIntent(pendingIntent, true)` + `contentIntent`; manifest declares
    `USE_FULL_SCREEN_INTENT`. On Android 17 the system suppresses full-screen intents while the
    screen is on/unlocked, so when `PowerManager.isInteractive && !KeyguardManager.
    isKeyguardLocked` the code also sends the same notification PendingIntent explicitly; when
    locked/screen off the full-screen intent handles it.
  - **Single-top + FIFO**: `ToolConfirmationActivity` is `android:launchMode="singleTop"`
    (`noHistory`, excludes recents, `exported=false`) and implements `onNewIntent` (reuses the
    instance and replaces the dialog). Requests are serialized through a FIFO queue: only one
    active notification/dialog at a time; the next is posted when the active one resolves or
    cancels, and the notification is cancelled on resolve/timeout.
  - **Device verification** (Realme GT Neo 6, Android 17, debug build
    `ai.opencode.mobilecode.local.debug` installed separately; release `.17` app/data untouched
    during the debug test, debug package uninstalled afterwards): app minimized to Home, MCP
    `sms_send` call triggered while backgrounded → full dialog appeared with title
    `Разрешить android_sms_send?` and all three buttons; tapping Deny returned JSON-RPC error
    `User denied confirmation for android_sms_send`; tapping "Разрешить на эту сессию" resolved
    `approved=true` in logs. No broader device claim. The `.18` release was then installed via
    `adb install -r` over `.17` (data/sessions preserved, versionCode 18, server running).
  See [TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md) and [VERIFICATION.md](VERIFICATION.md).
- **Tests/CI (in `.18`)**: `PcSync.kt` exposes internal pure helpers
  (`safeTarget`, `isDeniedConfigPath`, `isDeniedFile`, `safeSkillDir`,
  `planCredential`/`CredentialAction`/`CredentialPlan`) covered by 24 `PcSyncTests`; new
  `ToolConfirmationTests` has 5 tests (exact 4 dangerous tools, requiresConfirmation true/false for
  old tools/benign, per-tool session allowance + reset, summarize relevant args/truncation/no
  args). `android/scripts/check.sh` runs `scripts/translations.py ru`, `assembleDebug`, `lintDebug`
  and `:app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests' --tests
  'ai.opencode.app.local.ToolConfirmationTests'`. `@SuppressLint("MissingPermission")` on
  `postNotification` because notification permission/enabled state is checked in
  `confirmationBlocker`. Full `:app:testDebugUnitTest` still has 18 legacy upstream app-test
  failures (remote-only Home assumptions), excluded from the fork gate as before.
  `.github/workflows/ci.yml` is the **fast fork gate only**: push/PR `main` +
  `workflow_dispatch`, `ubuntu-24.04`, JDK 21, Android SDK platform 37.1 + build-tools 37.0.0 (no
  NDK, Zig, Rust, host deps, `fetch-native`, lint or translations), runs
  `./gradlew :app:assembleDebug :app:testDebugUnitTest --console=plain --tests
  'ai.opencode.app.sync.PcSyncTests' --tests 'ai.opencode.app.local.ToolConfirmationTests'`.
  Verified locally with `jniLibs` and `assets/toolchains` temporarily hidden → `BUILD SUCCESSFUL`.
  `.github/workflows/native-payloads.yml` (tags `v*` + `workflow_dispatch`) carries the heavy
  pipeline: SDK platform/build-tools + NDK 28.2.13676358, host deps incl.
  zstd/cmake/clang/etc, Zig 0.17.1, Rust stable + `aarch64-linux-android`, cache, `JOBS=4
  scripts/fetch-native.sh`, `:app:assembleDebug -x lint`, uploads `native-payloads-<ref>` artifact
  with `jniLibs` + `assets/toolchains` and a debug APK artifact.
  `.github/workflows/close-outside-prs.yml` was deleted.
- **Android-only cleanup (`.18`)**: the entire upstream `ios/` tree was removed (2139 files,
  ~43 MB) and `.github/workflows/ios-release.yml` was deleted. Issue templates and
  `.github/workflows/label-issue-platform.yml` are Android-only; root `AGENTS.md` refreshed.
  Remaining upstream workflows: `android-release.yml`, `relay-deploy.yml`,
  `label-issue-platform.yml` (Android-only); `relay/` and `packages/` remain.
  `.17` as shipped had the 15-tool list, two-button Allow once / Deny dialog, no Settings toggle,
  and a heavier `ci.yml`; those `.17` historical notes are superseded by `.18` (latest published
  release, versionCode 18, APK 113,318,825 bytes, SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`).

## Server process environment

Working directory: `<app filesDir>/local-opencode/workspace` (default project shown in the app as
`workspace`). Env set by `LocalServerRuntime`:

```
HOME=<filesDir>/local-opencode/home
XDG_CONFIG_HOME=$HOME/.config
XDG_DATA_HOME=$HOME/.local/share
XDG_STATE_HOME=$HOME/.local/state
XDG_CACHE_HOME=$HOME/.cache
TMPDIR=<filesDir>/local-opencode/tmp
OPENCODE_PASSWORD=<random 32-char secret>
OPENCODE_RIPGREP_PATH=<nativeLibraryDir>/librg.so
LD_LIBRARY_PATH=<nativeLibraryDir>
PATH=<nativeLibraryDir>:/system/bin:/system/xbin:/vendor/bin:/product/bin:/apex/com.android.runtime/bin
SHELL=/system/bin/sh TERM=dumb NO_COLOR=1 LANG=C.UTF-8
```

- Why `OPENCODE_RIPGREP_PATH`: the server's own extracted ripgrep is a glibc binary
  (`/lib/ld-linux-aarch64.so.1`) that Android cannot execute; the bundled bionic `rg` is packaged as
  `librg.so` in `jniLibs`. Since `.16` it is **self-built from Rust source** (ripgrep 16.0.0,
  `aarch64-linux-android`, no PCRE2; `NEEDED` only `libdl`/`libc`), so `libpcre2-8.so` is no longer
  shipped (legacy Termux pcre2 removed).
- Server logs: `<filesDir>/local-opencode/logs/server.log` (stdout+stderr; truncated per fresh start).
- OpenCode runtime logs/DB/config: `files/local-opencode/home/`:
  - `.config/opencode/` — configs, skills, agents, commands synced from a PC
  - `.local/share/opencode/opencode-stable.db`, `log/opencode.log`
  - `.cache/opencode/` — tool caches
- Password is app-private; server only binds `127.0.0.1` and requires Basic auth username
  `opencode`. App connects with the normal `OpenCodeClient`/`ServerLink` stack (round-tripping via
  `OpenCodeServer(url = "http://127.0.0.1:PORT", username = "opencode", password = ..., name = "On This Phone")`).
- Foreground service notification channel `local_opencode_server`, notification id 4096, low
  importance, ongoing, opens the app on tap.

## Startup / navigation flow

1. `OpenCodeApplication.startUp()` installs dependencies; `MainActivity.onStart()` starts
   `LocalServerService`; `AppView` sends `AppFeature.Action.Task`.
2. `Action.Task` → `localServerTask`:
   - `startLocalServer`: sets `localServerStarting = true`, runs `LocalServerRuntime.ensureStarted`
     on `Dispatchers.IO` (effect), sends `Action.LocalServerReady`.
   - in parallel, for every saved non-loopback server sends `Action.PcSyncRequested`.
3. `LocalServerReady(success)` → `selectServer(localServer, arrival = PairingArrival.firstComputer
   if savedServers empty)`. First run opens a ready session; subsequent runs reconnect to local
   server and keep sessions/history in its private DB.
4. `LocalServerReady(failure)` → `LocalServerBootView` error + «Повторить» (`LocalServerRetryTapped`).
5. Cold start with cached Home renders the local Home immediately; `localServerReady` reconnects.
6. Pairing a PC while local Home is active:
   - Entry points: Sync sheet «Подключить ПК» (`SyncPairPcTapped`), Settings → Servers/Add Server
     (`AddServerRequested`), drawer server switcher Add/Pair, or a pairing deep link.
   - Resonance overlay shows the official pair flow. `pair()`/`beginPairing()` keep the local Home
     and force `resonance.isPresented = true`; `redeem()` / manual `ConnectButtonTapped` runs normal
     `connect()` health probing (PC health response stays in `Connection.Connecting`).
   - `healthResponse` succeeds: if `state.localHomeActive && !server.isLocalServer` →
     `finishPcSyncPairing`: remembers PC in `savedServers` only (never changes active
     `savedServer`), clears Resonance state/connectionAttempt, keeps local Home, opens Sync sheet,
     starts `PcSync` (force). Failure keeps Resonance error UI and local Home underneath.
7. `SyncSheetClosed` hides sheet; `SyncPairPcTapped` hides sheet while Resonance shows
   (`!showsResonance` condition) and is visible again afterwards.

## Important invariants / gotchas

- `OpenCodeServer.remember()` sets `savedServer` to the paired server. Sync pairing deliberately
  uses a custom `rememberSyncSource` instead so the active saved server stays the local phone.
- `State.initial()` loads the saved local server and cached Home; `localServerStarting = true`
  initially makes the first frame show the boot view rather than the connection screen.
- `OpenCodeServer.endpoint(path, query)` percent-encodes query names/values (`location[directory]`
  → `location%5Bdirectory%5D`) and `authorize()` adds Basic auth/custom headers — reuse it for any
  new PC/local HTTP call instead of hand-building URLs.
- `LocalServerRuntime.ensureStarted` is blocking; always call from IO, never main. `ReentrantLock`
  serializes concurrent callers (foreground service + local start + PcSync).
- `LocalServerRuntime.localConfigDir(context)` = `files/local-opencode/home/.config/opencode`.
- Android watcher limitation: server logs `watcher backend not supported` / EACCES for `/` and
  `/data`; harmless. Because inotify doesn't work, sync writes files then calls
  `POST /api/location/reload` to make the local server re-read config/skills.
- On Android 10+ executing binaries from app data is blocked; only `nativeLibraryDir` (`lib*.so`
  via `jniLibs` + `useLegacyPackaging`/`extractNativeLibs`) or system binaries work by `execve`.
  Since `.17` compressed server/CLI payloads are instead decompressed/loaded **in-process** (memfd
  + `android_dlopen_ext` for the server; anonymous segment mapping + musl `_start` for static CLI
  tools) because Android 17 also denies `execve` on memfd binaries. Do not try to execute bundled
  payloads from app storage; add new native payloads via the loader patterns.
- Userland split (`build-selfbuilt-userland.sh`): most CLI tools
  (bash/coreutils/sed/gzip/tar/xz/zstd/diff/grep/jq/gawk/bzip2/findutils, and QuickJS CLI without
  LTO) are self-built **static musl PIE** executables (Zig 0.17.1; LTO enabled for all except
  QuickJS). In `.17` the 18 static payloads are compressed into `libcli_payloads.so` and launched
  through `libcli_loader.so` via rewritten `userland-map.txt` entries; network tools that need
  Android DNS/bionic sockets (curl, wget, git + curl/git helpers) are built with **NDK r28c
  bionic dynamic** against bundled `libul_libssl.so` / `libul_libcrypto.so` (OpenSSL 4.1.1) /
  `libul_libcurl.so` (libcurl 8.24.0), with zlib 1.3.1 and pcre2 10.50 linked statically. TinyCC
  (`libtcc_cli.so` + wrapper + extracted runtime zip) provides in-memory `tcc -run` and
  object/shared-lib compilation; linked executables in app storage cannot be exec'd on Android 17
  (W^X), so `android_c_run`/`tcc -run` are used. See `BUILD_TEST.md` for
  `scripts/build-selfbuilt-userland.sh` / `scripts/build-zstd-loaders.sh` and patches.
