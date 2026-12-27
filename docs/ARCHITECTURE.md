# Architecture

## Overview

```
┌──────────────────────────── Android app process (ai.opencode.mobilecode.local) ─────────────────────────────┐
│                                                                                                              │
│  MainActivity ──starts──► LocalServerService (foreground, specialUse, notification id 4096)                 │
│       │                        │ ensureStarted()                                                            │
│       │ AppView LaunchedEffect│                                                                             │
│       ▼                        ▼                                                                             │
│  AppFeature store ──Action.Task──► LocalServerRuntime.ensureStarted(context)                               │
│       │                                   │ spawns child process                                            │
│       │                                   ▼                                                                 │
│       │                       libopencode_server.so (zstd loader stub, ~61 KB) → payload → temp file/memfd  │
│       │                       → android_dlopen_ext → OpenCode 2.6.7 serve --hostname 127.0.0.1              │
│       │                         --port 4096 (Bun/bionic arm64, app UID, private dirs)                       │
│       │                                   ▲                                                                 │
│       │  OpenCodeClient / SSE             │ HTTP Basic auth opencode:<random prefs password>               │
│       └────────────────────────┬──────────┴─────────────────────────────────────────────────────────────────┘
│                                │  http://127.0.0.1:4096                                                      │
│  AndroidMcpServer (127.0.0.1:4097, bearer token) ◄── injected as "android" MCP server in OPENCODE_CONFIG_CONTENT
│                                                                                                              │
│  OpenCodeApplication ── AppPhases(Background) ──► 30 s idle monitor ──► stopIdle() + LocalServerService.stop()
│       │  busy guards: active session / pip job / toolchain install / PC sync                                │
│       ▼                                                                                                      │
│  PcSync.sync(context, pcServer) ──► paired PC OpenCode server (LAN or OpenTunnel)                          │
│  AppSyncSheet (Settings → Sync with PC)                                                                     │
└──────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
```

The official app UI (sessions, transcript, SSE, models, connections, permissions, files, voice) is
kept. The fork replaces "connect to a PC" with "run a server on this phone and connect the UI to
loopback" and adds an optional PC pull-sync path. Since `0.9.15-local.9`, the server and
foreground service are also stopped after a short grace period when the app is backgrounded and
nothing needs them. Since `0.9.15-local.10`, the server is loaded from a file-backed mapping with
idle page trimming and its models.dev catalog is decoded lazily per provider to cut idle PSS.

## Key source files

All app paths below are under `android/app/src/main/kotlin/ai/opencode/app/` unless noted.

| File | Responsibility |
| --- | --- |
| `local/LocalServerRuntime.kt` | Starts/reuses `nativeLibraryDir/libopencode_server.so`. Creates `files/local-opencode/{home,workspace,tmp,logs}`, sets the environment (including power-tuning flags), chooses the port (`4096` if free, else an ephemeral port; saved in `shared_prefs/local_opencode_server.xml`), generates a random 32-char Basic-auth password, health-checks `GET /api/info`, and returns `LocalServerHandle.asServer()` (`OpenCodeServer` named `On This Phone`). `stopIdle()` stops the child and any leftover process on the saved port. |
| `local/LocalServerService.kt` | Foreground service (`foregroundServiceType="specialUse"`, permission `FOREGROUND_SERVICE_SPECIAL_USE`, channel `local_opencode_server`, id 4096) keeping the app/server alive while work is active or the app is in the foreground. Starts the local runtime and can be stopped by the idle monitor. |
| `OpenCodeApplication.kt` | Watches `AppPhases`. On `Background` it launches `monitorIdleBackground()`: checks every 10 s, and after a 30 s grace period with no active work it calls `LocalServerRuntime.stopIdle` and `LocalServerService.stop`. Returns without stopping if a session, pip job, toolchain install or PC sync is active or if the check cannot be answered safely. |
| `sync/PcSync.kt` | The one-way PC → phone pull engine; see [PC_SYNC.md](PC_SYNC.md). Exposes `hasActiveSync()` for the idle guard. |
| `AppFeaturePcSync.kt` | Sync state (`PcSyncUiState`, `PcSyncPhase`, `PcSyncProgress`), sync effects, pairing completion, source management and progress updates. |
| `AppSyncSheet.kt` | Compose bottom sheet with per-PC status/progress/counts, Sync, Forget and Connect PC actions. |
| `AppFeature.kt` | State for local server start/error, sync sources and sheet visibility. `Action.Task` merges local server start with auto-sync; `LocalServerReady` selects the local Home; `healthResponse` intercepts successful non-loopback servers while the local Home is active and turns pairing into sync-source pairing. |
| `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | Keep the local Home active while the Resonance pairing UI scans/pastes/connects a PC; pairing never switches the active server away from the phone. |
| `AppView.kt`, `MainActivity.kt` | Observe boot state, show `LocalServerBootView` while starting or on error with Retry, render `AppSyncSheet`; `MainActivity.onStart()` starts `LocalServerService`. |
| `local/ToolConfirmation.kt`, `ToolConfirmationActivity.kt` | Confirmation gate for the four dangerous `android_*` tools; details in [TOOLS_AND_TOOLCHAINS.md](TOOLS_AND_TOOLCHAINS.md). |
| `local/AndroidMcpServer.kt`, `AndroidTools.kt` | In-process MCP bridge and tool definitions/handlers. |
| `local/PythonRuntime.kt`, `PythonCliRuntime.kt`, `src/main/python/opencode_python.py` | Embedded Python, pip jobs and standalone Python CLI support. |
| `local/ToolchainManager.kt`, `feature/settings/.../ToolchainsSettingsView.kt` | Download, verify, install, update, remove and link optional toolchain packs. |
| `local/AndroidAccessibilityService.kt`, `AndroidNotificationListener.kt` | Android service hooks used by phone tools. |
| `app/build.gradle.kts` | `applicationId = "ai.opencode.mobilecode.local"`, `useLegacyPackaging = true`, `extractNativeLibs="true"`, `keepDebugSymbols` for loader/payload libraries, release signing from `keystore/release.properties`. Debug builds use suffix `.debug` and label `OpenCode Local Dev`. |
| `build-logic/.../OpenCodePlugins.kt` | Shared Android configuration; uses `jvmToolchain(21)` for the fork build. |

## Native payloads and zstd loaders

Android 17 W^X/SELinux blocks `execve` of binaries from app storage or `memfd` for targetSdk 37,
while in-process execution of anonymous executable memory is allowed. Large bundled executables
are therefore stored compressed and loaded in memory:

- **Server loader:** `libopencode_server.so` is a ~61 KB stub linked with the zstd 1.6.0
  decompressor. It reads the sibling `libopencode_server_payload.so`, validates the `OCZSTD1`
  footer and decompresses the `zstd -22 --ultra` payload (raw ELF 159,189,256 bytes; container
  46,662,842 bytes including dummy ELF prefix and footer) into a temporary file in `TMPDIR`
  (`mkstemp`, then the directory entry is unlinked and the fd is kept open). After `fsync` it loads
  the image with `android_dlopen_ext(..., ANDROID_DLEXT_USE_LIBRARY_FD)` from that file fd; if
  file creation or file-backed `dlopen` fails (for example due to SELinux or storage constraints),
  it falls back to the in-memory `memfd` path (`memfd_create("ocserver")`). A detached trimmer
  thread calls `madvise(MADV_DONTNEED)` on the loaded non-writable read-only/executable segments
  after 8 s and every 5 s, so idle code pages fault back cheaply from page cache on demand and
  process PSS stays lower. The loader locates the loaded base via `dl_iterate_phdr`, finds `main`
  from the entry GOT (`ADRP`+`LDR`) and calls `main(argc, argv, envp)` directly. No `execve` of the
  server payload. While the server runs, its unlinked file still occupies up to ~159 MB of app temp
  storage; it is deleted when the process exits.
- **CLI loader:** 20 static musl PIE tools (bash, coreutils, sed, grep, gzip, tar, xz/zstd,
  diffutils, findutils, gawk, bzip2, jq, make, pkgconf) are compressed into
  `libcli_payloads.so` (`OCZCLI1` container, currently 3,769,013 bytes). `libcli_loader.so` looks up
  the requested command (or `OC_PAYLOAD` override; `OC_PAYLOAD_CONTAINER` selects a container),
  decompresses into heap memory, maps the ELF segments with correct protections and enters the musl
  `_start` with a crafted auxv. `assets/toolchains/userland-map.txt` maps static commands to this
  loader.
- **Regular native libraries:** bionic dynamic network tools/libraries (curl, wget, git helpers,
  `libul_libssl.so`, `libul_libcrypto.so`, `libul_libcurl.so`), QuickJS (`libqjs_cli.so`), ripgrep
  (`librg.so`), TinyCC (`libtcc_cli.so` + `libtcc_wrap.so` + `tcc-runtime.zip`), standalone Python
  CLI (`libpython_cli.so`), `liboc_exec_shim.so`, `libc++_shared.so` and the generic
  `libtool_loader.so` remain regular `jniLibs` files.
- **Exec/path compatibility:** `liboc_exec_shim.so` is injected through `LD_PRELOAD` into
  app-spawned processes. It emulates `execve`/`execvp`/`posix_spawn` family calls for app-private
  targets (ELF → `oc-run`, scripts → interpreter) and maps `/tmp` → `$TMPDIR`, `/bin` →
  `/system/bin`, `/usr/bin` → `$OPENCODE_BIN`. Patched static bash/coreutils and the toolchain
  loader provide matching path/exec fallbacks.

Build details and failure modes are in [BUILDING.md](BUILDING.md) and
[TROUBLESHOOTING.md](TROUBLESHOOTING.md).

## Lazy models.dev catalog

Since `0.9.15-local.10`, `scripts/build-opencode-android.sh` applies
`scripts/patches/opencode/lazy-models-catalog.patch` to the OpenCode source before compiling the
server. The bundled catalog is split into a lightweight provider index plus per-provider gzipped
snapshots rather than one monolithic decoded catalog:

- When model fetching is disabled (the Android app sets `OPENCODE_DISABLE_MODELS_FETCH=1`),
  `ModelsDev` implements a lazy mode: provider metadata still comes from the compact index, but
  model snapshots are decoded only for providers that the app needs (free/connected/configured
  providers). `ModelsDevPlugin` registers integration metadata for all providers, while
  `Provider.snapshot()` ensures the snapshots for connected providers on credential changes and
  reloads the Provider state when new snapshots arrive.
- The OpenAI/Codex subscription helpers (`OpenAISubscriptionModels.track`) read the OpenAI catalog
  only if it was already loaded, avoiding that catalog on devices without an OpenAI connection.
  Voice code reads only the provider it needs.
- `ConfigProviderPlugin` removes models explicitly marked `disabled: true` by config from the
  Provider/Model state instead of keeping them in memory as disabled entries.
- Custom `OPENCODE_MODELS_PATH` files, network catalog fetching and the desktop build keep the
  regular full-catalog path.

## Release signing

Releases through `0.9.11-local.16` used the old debug keystore. Since `.17`, when
`keystore/release.properties` exists, `app/build.gradle.kts` configures release signing from the
dedicated PKCS12 keystore `keystore/release.p12`; otherwise the release APK is unsigned (no debug
fallback). `scripts/sign-release.sh` signs Gradle's APK in place with the release key and v3
proof-of-rotation lineage (`rotation.lin`, `--rotation-min-sdk-version 33`, v1/v2 off, v3 on) and
verifies it.

The release certificate SHA-256 is
`54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`; the lineage chains from the old
debug certificate
`523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`. Back up `keystore/`; a changed
key without a valid lineage breaks `adb install -r` data preservation. Full signing instructions are
in [BUILDING.md](BUILDING.md#release-signing).

## Confirmation gate

`AndroidMcpServer` exposes 38 tools; `AndroidTools.call` checks
`ToolConfirmation.requiresConfirmation(name)` before running a handler.
`ToolConfirmation.DANGEROUS_TOOLS` is exactly **four tools**: `sms_send`, `ui_tap`, `ui_swipe` and
`ui_type`. All other tools do not prompt.

- `ToolConfirmationActivity` shows **Allow once / Allow for this session / Deny**. Session
  allowance is kept in memory per tool until the app process restarts. Deny returns
  `User denied confirmation for android_<name>`; no answer for 90 s returns
  `Confirmation timed out for android_<name> (no response from user)`.
- Settings → Phone tools has **Confirm dangerous tools** (default ON; OFF makes
  `requireApproval` a no-op). On Android 14+, a shortcut to allow full-screen confirmations is shown
  when needed.
- The dialog is launched via a high-priority notification (`tool_confirmations` channel,
  `setFullScreenIntent` + `contentIntent`, `USE_FULL_SCREEN_INTENT`). On Android 17 with the screen
  on and unlocked, the same PendingIntent is sent explicitly. `ToolConfirmationActivity` is
  `singleTop` with `onNewIntent`; requests are serialized through a FIFO queue.
- If notification permission is missing/disabled or full-screen confirmation is not allowed,
  `requireApproval` fails fast with a `ToolException` instead of waiting for the timeout.

See [TOOLS_AND_TOOLCHAINS.md](TOOLS_AND_TOOLCHAINS.md) for tool names and the full device
verification notes in [VERIFICATION.md](VERIFICATION.md).

## Server process environment

Working directory: `<app filesDir>/local-opencode/workspace` (shown as `workspace` in the app).
`LocalServerRuntime` and `ToolEnvironment.baseVariables` provide:

```
HOME=<filesDir>/local-opencode/home
XDG_CONFIG_HOME=$HOME/.config
XDG_DATA_HOME=$HOME/.local/share
XDG_STATE_HOME=$HOME/.local/state
XDG_CACHE_HOME=$HOME/.cache
TMPDIR=<filesDir>/local-opencode/tmp
OPENCODE_PASSWORD=<random 32-char secret>
OPENCODE_CONFIG_CONTENT=<Android MCP bridge config>
OPENCODE_RIPGREP_PATH=<nativeLibraryDir>/librg.so
OPENCODE_FLAGS=media_blob
OPENCODE_BIN=<filesDir>/local-opencode/bin
OC_TOOLCHAINS_DIR=<filesDir>/toolchains
LD_LIBRARY_PATH=<nativeLibraryDir>
PATH=<nativeLibraryDir>:<filesDir>/local-opencode/bin:/system/bin:/system/xbin:/vendor/bin:/product/bin:/apex/com.android.runtime/bin
SHELL=/system/bin/sh TERM=dumb NO_COLOR=1 LANG=C.UTF-8
```

Power-tuning and mobile-discovery variables set for the server:

```
BUN_GC_TIMER_INTERVAL=60000
BUN_IDLE_GC_SECONDS=60,300,900
BUN_JSC_useConcurrentJIT=0
MIMALLOC_PURGE_DELAY=30000
BUN_DISABLE_SOURCE_CODE_PREVIEW=1
OPENCODE_DISABLE_MODELS_FETCH=1
OPENCODE_DISABLE_AUTOUPDATE=1
OPENCODE_DISABLE_FILEWATCHER=1
OPENCODE_DISABLE_FFF=1
OPENCODE_DISABLE_CLAUDE_CODE=1
```

Notes:

- `OPENCODE_RIPGREP_PATH` points to the self-built ripgrep 16.0.0 (`librg.so`, no PCRE2; only
  `libdl`/`libc` dependencies). The server's own extracted ripgrep is a glibc binary and cannot run
  on Android.
- `OPENCODE_CONFIG_CONTENT` injects the local `android` MCP server so syncing a PC config cannot
  remove it.
- `OPENCODE_FLAGS=media_blob` stores attached media as deduplicated blobs and names their saved
  read-only paths in the model request.
- File watching is broken on Android app storage, so `OPENCODE_DISABLE_FILEWATCHER=1` avoids failed
  watcher threads; `OPENCODE_DISABLE_FFF=1` makes file search use the bundled ripgrep path, and
  `OPENCODE_DISABLE_CLAUDE_CODE=1` skips desktop `.claude`/`CLAUDE.md` discovery.
- The file-backed server loader creates an unlinked ~159 MB temporary file under `TMPDIR` while
  running and trims mapped non-writable pages every 5 s; if file-backed loading fails it falls back
  to memfd.
- Server logs: `<filesDir>/local-opencode/logs/server.log` (truncated per fresh start).
- Runtime data lives in `files/local-opencode/home/`: `.config/opencode/` (config, skills, agents,
  commands), `.local/share/opencode/opencode-stable.db` and logs, `.cache/opencode/`.
- The server binds only `127.0.0.1` and requires Basic auth (username `opencode`, random password
  stored in private prefs). The app connects through the normal `OpenCodeClient`/`ServerLink`
  stack (`OpenCodeServer(url = "http://127.0.0.1:PORT", username = "opencode", password = ...,
  name = "On This Phone")`).
- Foreground notification: channel `local_opencode_server`, id 4096, low importance, ongoing,
  opens the app on tap.

## Startup, background shutdown and navigation

1. `OpenCodeApplication.startUp()` installs dependencies and starts background monitors;
   `MainActivity.onStart()` starts `LocalServerService`; `AppView` sends `AppFeature.Action.Task`.
2. `Action.Task` → `localServerTask`:
   - `startLocalServer` sets `localServerStarting = true`, calls
     `LocalServerRuntime.ensureStarted` on `Dispatchers.IO`, then sends `LocalServerReady`.
   - for every saved non-loopback server, queues `PcSyncRequested` in parallel.
3. `LocalServerReady(success)` selects the local server (`selectServer`) and opens/reconnects the
   local Home. On failure, `LocalServerBootView` shows the error and Retry.
4. Pairing a PC while the local Home is active uses the normal Resonance flow (QR, pasted
   `…/auth/connect/<code>` link, manual address, deep link), but `healthResponse` intercepts the
   successful connection, stores the PC as a sync source only, keeps the local Home and opens the
   sync sheet.
5. When the app moves to the background, `OpenCodeApplication` starts `monitorIdleBackground()`.
   It waits at least 30 s (checking every 10 s). If `LocalServerRuntime.isRunning()` is true and
   none of the busy guards (`hasActiveSessions`, `PythonRuntime.hasActivePipJob`,
   `ToolchainManager.hasActiveInstall`, `PcSync.hasActiveSync`) is active, it stops the server with
   `LocalServerRuntime.stopIdle` and stops `LocalServerService`. An unreadable/failed
   `/api/session/active` check is treated as busy (conservative).
6. Reopening the app starts the service again. `LocalServerRuntime` reuses the saved port so cached
   local URLs and event streams keep working; the server gets a fresh process with the current
   config/token.

## Invariants and gotchas

- `OpenCodeServer.remember()` sets `savedServer`; sync pairing deliberately uses a separate
  `rememberSyncSource` so the active saved server remains the local phone.
- `State.initial()` loads the saved local server and cached Home; `localServerStarting = true`
  initially shows the boot view instead of the connection screen.
- `OpenCodeServer.endpoint(path, query)` percent-encodes query names/values and `authorize()` adds
  Basic auth/custom headers — reuse it for local and PC HTTP calls.
- `LocalServerRuntime.ensureStarted` is blocking; call it from IO, never the main thread. A
  `ReentrantLock` serializes concurrent callers.
- `LocalServerRuntime.localConfigDir(context)` is
  `files/local-opencode/home/.config/opencode`.
- Android watcher limitations: the server logs `watcher backend not supported` / EACCES for `/` and
  `/data`; this is harmless. Because inotify-style watching is unavailable, PC sync writes files
  and calls `POST /api/location/reload` to make the server re-read config/skills.
- Do not execute bundled payloads from app storage; Android 10+ restricts app-data exec and Android
  17 also denies `execve` on memfd binaries. Add new payloads via the loader patterns above.
- `libpython_cli.so` loads Chaquopy's `libpython3.14.so` and runs a separate CPython process;
  `PythonCliRuntime` extracts Python home/headers and writes `oc_android_site.py` + `.pth` fixes.
  Keep `libc++_shared.so` bundled in `jniLibs` for C++ extensions in both embedded and CLI Python.
- The static/CLI userland split is intentional: local-only tools are static musl PIE via Zig for
  small size and in-process loading; network tools (curl/wget/git) are NDK bionic dynamic so Android
  DNS and sockets work.
