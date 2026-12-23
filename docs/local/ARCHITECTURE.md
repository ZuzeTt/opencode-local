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
│       │                       libopencode_server.so serve --hostname 127.0.0.1 --port 4096                  │
│       │                       (OpenCode 2.6.7, Bun/bionic arm64, app UID, private files dirs)              │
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
| `app/build.gradle.kts` | `applicationId = "ai.opencode.mobilecode.local"`, `packaging.jniLibs.useLegacyPackaging = true`, `keepDebugSymbols` for bundled native libs, release signed with local debug keystore. |
| `app/src/main/AndroidManifest.xml` | `android:extractNativeLibs="true"`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` permissions, `LocalServerService` declaration. Debug app id suffix `.debug`, label `OpenCode Local Dev`. |
| `build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)` (upstream uses 17) so local builds work with JDK 21/25 daemon. |
| `app/src/main/jniLibs/arm64-v8a/` (gitignored) | Self-built payloads from `scripts/fetch-native.sh` (`.16`): `libopencode_server.so` 158.99 MB (OpenCode 2.6.7 bionic arm64, self-built from source + bionic patches), `librg.so` ~3.5 MB (self-built ripgrep 16.0.0 Rust bionic, **no PCRE2**), `libqjs_cli.so` (self-built QuickJS-NG 0.18.0 static-PIE), `libtcc_cli.so` + `libtcc_wrap.so` + `assets/toolchains/tcc-runtime.zip` (self-built TinyCC 0.9.28; no `libtcc.so`), `libcli_*.so` (self-built static musl PIE GNU userland + git) and `libul_*.so` (`libul_libcrypto.so`/`libul_libssl.so` OpenSSL 4.1.1, `libul_libcurl.so` libcurl 8.24.0 — bionic dynamic network libs). Removed in `.16`: `libpcre2-8.so`, `libqjs.so`, `libtcc.so`. |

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
  via `jniLibs` + `useLegacyPackaging`/`extractNativeLibs`) or system binaries work. This is why
  all bundled native payloads live in `jniLibs` and why `rg` had to be replaced.
- Userland split (`.16`): most CLI tools (bash/coreutils/sed/gzip/tar/xz/zstd/diff/grep/jq/gawk/
  bzip2/findutils, and QuickJS CLI without LTO) are self-built **static musl PIE** executables
  (Zig 0.17.1, LTO enabled for all except QuickJS) packaged as
  `libcli_*.so`; network tools that need Android DNS/bionic sockets (curl, wget, git + curl/git
  helpers) are built with **NDK r28c bionic dynamic** against bundled `libul_libssl.so` /
  `libul_libcrypto.so` (OpenSSL 4.1.1) / `libul_libcurl.so` (libcurl 8.24.0), with zlib 1.3.1 and
  pcre2 10.50 linked statically. TinyCC (`libtcc_cli.so` + wrapper + extracted runtime zip) provides
  in-memory `tcc -run` and object/shared-lib compilation; linked executables in app storage cannot
  be exec'd on Android 17 (W^X), so `android_c_run`/`tcc -run` are used. See
  `BUILD_TEST.md` for `scripts/build-selfbuilt-userland.sh` and patches.
