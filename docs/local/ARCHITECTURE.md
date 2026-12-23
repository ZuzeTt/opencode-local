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
| `app/src/main/AndroidManifest.xml` | `android:extractNativeLibs="true"`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` permissions, `LocalServerService` declaration, `ToolConfirmationActivity` (`Theme.OpenCode.Confirm`, not exported, no history/excluded from recents), camera/telephony `<uses-feature required=false>`. Debug app id suffix `.debug`, label `OpenCode Local Dev`. |
| `local/ToolConfirmation.kt` | Confirmation gate for dangerous `android_*` tools: `DANGEROUS_TOOLS` set, `requireApproval` blocks MCP worker on Allow once / Deny dialog (90 s timeout), `ToolConfirmationActivity`. |
| `local/AndroidMcpServer.kt` / `local/AndroidTools.kt` | MCP tools/list description appends confirmation note for dangerous tools; `AndroidTools.call` invokes `ToolConfirmation.requireApproval` before the handler. |
| `build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)` (upstream uses 17) so local builds work with JDK 21/25 daemon. |
| `app/src/main/jniLibs/arm64-v8a/` (gitignored) | Self-built payloads from `scripts/fetch-native.sh` (`.17`): `libopencode_server.so` ~59 KB zstd loader stub + `libopencode_server_payload.so` (46,504,634-byte `OCZSTD1` container, raw OpenCode 2.6.7 bionic arm64 158,992,648 bytes); `libcli_loader.so` + `libcli_payloads.so` (3,519,851-byte `OCZCLI1` container with 18 static musl PIE payloads, 129 aliases); `librg.so` ~3.5 MB (self-built ripgrep 16.0.0 Rust bionic, **no PCRE2**); `libqjs_cli.so` (self-built QuickJS-NG 0.18.0 static-PIE); `libtcc_cli.so` + `libtcc_wrap.so` + `assets/toolchains/tcc-runtime.zip` (self-built TinyCC 0.9.28; no `libtcc.so`); bionic dynamic `libcli_*.so` for curl/wget/git and `libul_*.so` (`libul_libcrypto.so`/`libul_libssl.so` OpenSSL 4.1.1, `libul_libcurl.so` libcurl 8.24.0). Removed in `.16`: `libpcre2-8.so`, `libqjs.so`, `libtcc.so`; raw static `libcli_*.so` no longer shipped since `.17`. |

## Native payload compression — zstd loaders (`.17`)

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

## Release signing, confirmation gate and CI (`.17`)

- **Release signing**: `.1`–`.16` used the local debug keystore. Since `.17`, when
  `keystore/release.properties` exists, `app/build.gradle.kts` configures the release signing config
  from the dedicated PKCS12 keystore `keystore/release.p12` (gitignored `keystore/`); otherwise the
  release APK is unsigned (no debug fallback). `scripts/sign-release.sh` signs Gradle's
  `app-release.apk` in place with the release key + v3 proof-of-rotation lineage (`rotation.lin`,
  `--rotation-min-sdk-version 33`, v1/v2 off, v3 on) and verifies. Release cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`; lineage chains from old debug
  cert `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`. Back up `keystore/`; a
  changed key without lineage would break `adb install -r` data preservation.
- **Confirmation gate**: `AndroidMcpServer` exposes 31 tools; `AndroidTools.call` checks
  `ToolConfirmation.requiresConfirmation(name)` and blocks on `ToolConfirmation.requireApproval`
  (`ToolConfirmationActivity`: Allow once / Deny, 90 s timeout) for `clipboard_set`, `notify`,
  `open_url`, `launch_app`, `share_text`, `open_settings`, `media_control`, `vibrate`,
  `tts_speak`, `tts_stop`, `torch`, `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`. Deny/timeout
  returns a tool error without invoking the handler. See [TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md).
- **Tests/CI**: `PcSync.kt` exposes internal pure helpers (`safeTarget`, `isDeniedConfigPath`,
  `isDeniedFile`, `safeSkillDir`, `planCredential`/`CredentialAction`/`CredentialPlan`) covered by
  24 `PcSyncTests`; `android/scripts/check.sh` runs `scripts/translations.py ru` then
  `assembleDebug lintDebug :app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests'`.
  Legacy upstream onboarding/live-activity tests (18) are excluded. `.github/workflows/ci.yml`
  runs on `main` push/PR + dispatch: `ubuntu-24.04`, JDK 21, Android SDK 37.1/build-tools 37.0.0,
  NDK 28.2.13676358, host deps incl. `zstd`, Zig 0.17.1, Rust stable + `aarch64-linux-android`,
  caches, `JOBS=4 scripts/fetch-native.sh`, `android/scripts/check.sh`, debug APK artifact upload.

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
