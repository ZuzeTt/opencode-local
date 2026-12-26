# Android tools for the agent (implemented in `0.9.11-local.9`; hybrid scripting runtimes in `.10`–`.12`; all remaining binaries self-built in `.16`; confirmation gate + zstd CLI loader in `.17`; confirmation gate narrowed/reworked in `.18`; downloadable self-built toolchains in `.19`; ThinLTO packs, auto deps, standalone Python CLI, make/pkg-config and cleanup in `.20`; pip/pytest command + TCC re-extraction fixes in `.21`; MCP toolchain downloads + rust-tools pack in `.22`, latest published)

## Architecture: in-app MCP bridge

The fork ships an in-process **MCP (Model Context Protocol) server** written in Kotlin:

- `local/AndroidMcpServer.kt` — tiny HTTP server bound to `127.0.0.1:4097` (or next free loopback
  port), protected by a per-install random `Authorization: Bearer <token>` stored in
  `shared_prefs/local_android_mcp.xml`. Speaks MCP legacy Streamable HTTP (JSON-RPC 2.0 over
  `POST /mcp`: `initialize`, `notifications/initialized` → 202, `tools/list`, `tools/call`; `GET`
  returns 405), verified against OpenCode's MCP client.
- `local/AndroidTools.kt` — tool definitions (`definitions`) + handlers; `ToolOutcome(text, isError)`.
  `AndroidTools.call` first checks `ToolConfirmation.requiresConfirmation(name)` and asks
  `ToolConfirmation.requireApproval` before running the handler (see **Confirmation gate** below).
- `local/ToolConfirmation.kt` — `ToolConfirmation` object + `ToolConfirmationActivity` dialog
  (`Theme.OpenCode.Confirm`, `singleTop`, excluded from recents, no history, implements
  `onNewIntent`): dangerous tools wait on a `CountDownLatch` while the activity shows **Allow once /
  Allow for this session / Deny**; 90 s timeout fails the call; denial, timeout or inability to
  show the notification returns a tool error without executing the handler. Only one request is
  active at a time (FIFO queue). `AndroidMcpServer` appends `" Requires the user to confirm in the
  app before it runs."` to those tool descriptions in `tools/list`.
- `local/PythonRuntime.kt` + `src/main/python/opencode_python.py` — embedded CPython via Chaquopy (JNI,
  in-process) with stdout/stderr capture and a trace-based timeout; powers `python_run` / `python_info`.
- `local/CliRuntimes.kt` — CLI runtimes extracted to `nativeLibraryDir` and symlinked into
  `local-opencode/bin` (first in `PATH`): currently **self-built QuickJS-NG 0.18.0** as a single
  static-PIE `libqjs_cli.so` (wrapper `qjs`; old `libqjs.so` removed in `.16`). Powers `js_run` and
  `jq`-style `qjs -e '…'` calls from the agent's shell. `runtimes_status` reports both. Hybrid
  rationale: JNI for runtimes that need packaged native extensions (Python via Chaquopy); CLI
  executables for lightweight standalone interpreters (QuickJS), which Android's W^X rule allows
  from `nativeLibraryDir`.
- `local/AndroidNotificationListener.kt` — NotificationListenerService reference for active
  notifications.
- `local/AndroidAccessibilityService.kt` + `res/xml/accessibility_service_config.xml` — gesture /
  window-tree access for `android_ui_*`.
- `LocalServerRuntime.ensureStarted` starts `AndroidMcpServer` before spawning
  `libopencode_server.so` and passes its config document through the environment variable
  **`OPENCODE_CONFIG_CONTENT`** (OpenCode virtual config source). The injected entry is:
  ```json
  {"mcp":{"servers":{"android":{
    "type":"remote","url":"http://127.0.0.1:4097/mcp",
    "headers":{"Authorization":"Bearer <token>"},
    "oauth":false,"protocol":"legacy","codemode":false,
    "timeout":{"startup":15000,"catalog":15000,"execution":60000}
  }}}}
  ```
  Because this is a config document merged above the user's files, PC sync overwriting
  `~/.config/opencode/opencode.json` never removes the Android MCP server.
- On a cold app process start, an old orphaned local server on 4096 is killed and respawned so it
  picks up the current `OPENCODE_CONFIG_CONTENT`/token/port.
- OpenCode namespaces MCP tool names with the server name (`android`), so MCP tool `device_info`
  appears to the model as **`android_device_info`**. All tools below are listed in UI/chat with the
  `android_` prefix.
- The local server connects to the bridge on each location boot; `/api/mcp` shows `android` as
  `connected`. Existing user MCP servers from synced PC config remain alongside it.

## Tool list (MCP names; model sees `android_<name>`)

No dangerous permission needed:
- `device_info` → `android_device_info` — model/Android/SDK/ABIs, battery %/charging/temp, screen on,
  network transports, volumes, storage free/total, uptime, locale/timezone, display size/density.
- `clipboard_get` / `clipboard_set` → `android_clipboard_get` / `android_clipboard_set` — read/write
  clipboard text (Android may restrict clipboard reads when app is not foreground).
- `apps_list` → `android_apps_list` — launchable apps (package + label), filter/limit (uses `<queries>`
  MAIN/LAUNCHER visibility).
- `open_url` → `android_open_url` — ACTION_VIEW.
- `launch_app` → `android_launch_app` — launch by package name.
- `share_text` → `android_share_text` — share sheet or direct package.
- `open_settings` → `android_open_settings` — app_details, app_notifications, notification_listener,
  accessibility, wifi, bluetooth, location, sound, display, battery, storage, nfc, language, date,
  device_info, settings.
- `media_control` → `android_media_control` — play/pause/toggle/next/previous/volume_up/volume_down/
  mute/unmute/set_volume on music/ring/notification/alarm/call stream (MODIFY_AUDIO_SETTINGS).
- `vibrate` → `android_vibrate` — vibration one-shot (VIBRATE).
- `tts_speak` / `tts_stop` → `android_tts_speak` / `android_tts_stop` — Android TextToSpeech.
- `permissions_status` → `android_permissions_status` — granted runtime perms + listener/accessibility
  state.
- `python_run` → `android_python_run` — run Python 3.14 code in the embedded CPython (JNI); args
  `code`, optional `timeout_ms` (default 30 s, max 600 s); returns JSON
  `{ok, stdout, stderr, duration_ms, error?}`; cwd is the OpenCode workspace, variables/functions/
  imported modules persist between calls in the same app process, output clipped at 64 KB.
- **Standalone Python CLI (`.20`)**: `libpython_cli.so` in nativeLibraryDir is
  symlinked as `python`/`python3` in `local-opencode/bin`; it dlopen()s Chaquopy's
  `libpython3.14.so`, sets `PYTHONHOME` to `files/local-opencode/python` (extracted from the
  Chaquopy `.imy` assets once per APK update by `PythonCliRuntime.kt`) and calls `Py_BytesMain`.
  App-private extension `.so` files in `lib-dynload` are loaded through a memfd `dlopen`
  interposer. This gives shell/background scripts a real separate CPython process (`python
  script.py`, `python -m pip ...`, `python -m pytest ...` once installed) and adds
  `workspace/.pydeps` to `PYTHONPATH`.
- `python_info` → `android_python_info` — embedded Python version/paths/packaged distributions.
- `js_run` → `android_js_run` — run JS via the QuickJS-NG CLI executable (`qjs -e code`); returns JSON
  `{ok, exit_code, stdout, stderr, duration_ms, error?}`; cwd is the workspace.
- `runtimes_status` → `android_runtimes_status` — reports Python JNI + CLI Python + QuickJS CLI + TinyCC + `rg`/make/pkg-config availability/version/path.
- `toolchains_list` → `android_toolchains_list` — list downloadable compiler/toolchain packs from
  `ZuzeTt/opencode-local-toolchains` with id/title/version/size/license/`requires`/commands and
  runtime state (`installed`, `installed_version`, `installed_bytes`, `update_available`, `busy`,
  `progress_percent`, `error`). Optional `refresh: true` re-fetches `manifest.json`; otherwise uses
  the cached manifest. Poll this while a background install is running.
- `toolchains_install` → `android_toolchains_install` — args `id`; starts downloading/installing
  the pack in the background (returns `{ok, status: started, id, version, requires}` immediately;
  marks the pack busy synchronously). Missing `requires` packs are installed/updated first via
  the same auto-dependency logic as the UI. The agent polls `toolchains_list` until
  `installed=true` and `busy=false`, after which the pack's commands are in `PATH` without a
  server restart.
- `toolchains_remove` → `android_toolchains_remove` — args `id`; removes an installed pack
  (blocked if another installed pack requires it).
- `python_pip` → `android_python_pip` — run pip in the embedded Python runtime; `install ...` auto-targets
  `workspace/.pydeps` (added to `sys.path` for subsequent `python_run` calls). Since `.7` source
  distributions build with PEP 517 build isolation (no default `--only-binary=:all:`): embedded
  `sys.executable` points at the standalone CLI Python, pip helper scripts are materialised,
  `PythonCliRuntime` extracts CPython 3.14.8 headers + `oc_android_site.py`/`.pth` sysconfig fixes,
  and `ToolEnvironment` exports `CC=clang`, `CXX=clang++`, `AR=ar`, `RANLIB=ranlib`,
  `CFLAGS=-O3 -DNDEBUG`, `LDSHARED="clang -shared -L<nativeLibDir>"` (Clang toolchain pack from
  Settings → Compilers is required for sdists). Prebuilt wheels still work; `--no-binary` /
  `--only-binary` flags are respected. Verified `markupsafe` sdist → cp314 Android wheel with
  `_speedups` loaded. The APK bundles `libc++_shared.so` in nativeLibraryDir so C++ extensions
  (verified `ujson` 6.1.0) import in in-process `python_run` too. Calls still running after ~30 s
  return `{"ok":true,"running":true,"job":"N","status":"running",...}` while pip keeps building in
  the background; poll `python_pip_status` with `job=N` for the final JSON (overall timeout default
  600 s, max 3600 s). While a background pip job is active, further `python_pip`/`python_run` calls
  return a busy JSON with the active job id.
- `python_pip_status` → `android_python_pip_status` — args `job` (id returned by `python_pip` when
  it hands off a long build); returns running/elapsed JSON or the final pip result JSON
  (`ok`, `exit_code`, `args`, `target`, `stdout`, `stderr`, `duration_ms`).
- `c_run` → `android_c_run` — compile and run C source with TinyCC (`tcc -run`, in memory) on arm64
  bionic with bundled ndk-sysroot headers + `libc`/`libm`/`libdl`; returns JSON with exit_code,
  stdout, stderr, duration.
- **GNU CLI userland (`.12`, self-built from source since `.16`)**: `bash` 5.3.20, GNU coreutils
  9.12 (multicall; 101 applets), sed 4.10, gawk 5.4.2 (`awk`), findutils 4.11 (`find`/`xargs`),
  tar 1.35, xz 5.8.5 (+`xzdec`), zstd 1.6.0, diffutils 3.12 (`diff`/`diff3`/`sdiff`/`cmp`), jq
  1.8.2 (+oniguruma 6.9.10), git 2.98.0 (with `git-remote-http`/`git-sh-i18n--envsubst` https
  helpers), curl, wget 1.25.0, grep 3.12 (no PCRE2), gzip 1.15, bzip2 1.0.8, GNU make 4.4.1,
  pkgconf 2.5.1 (`pkg-config`/`pkgconf`) — ~143 command names symlinked into
  `local-opencode/bin` first in `PATH` (plus `rg` -> `librg.so` and `python`/`python3` from
  CliRuntimes). `make` (~352 KB) and `pkgconf` (~119 KB) are static musl PIE payloads added to
  `libcli_payloads.so` (since `.20`, built from source by `build-selfbuilt-userland.sh`). Executables are `libcli_*.so` and bionic
  network shared libraries `libul_*.so` in `jniLibs/arm64-v8a`, built by
  `scripts/build-selfbuilt-userland.sh` (static musl PIE via Zig 0.17.1 for CLI tools, LTO enabled
  in `.16` except QuickJS; NDK r28c bionic dynamic for curl/wget/git + OpenSSL 4.1.1/libcurl 8.24.0;
  zlib/pcre2 static). Since `.17` the 18 static musl payloads are compressed into
  `libcli_payloads.so` (3,519,851-byte `OCZCLI1` container) and launched in-process by
  `libcli_loader.so`; `assets/toolchains/userland-map.txt` maps their aliases (129 command names
  across the static tools) to `libcli_loader.so`, which decompresses, maps ELF segments in
  anonymous memory and jumps to musl `_start` with crafted auxv (no `execve`). Legacy
  Termux `fetch-userland.py`/`build-userland.py` are deleted. `Userland.kt` creates command and
  SONAME symlinks, cleans stale symlinks in `bin`/`ul-libs` left by a previous APK install or
  removed packs, extracts `cert.pem`, configures `WGETRC`, sets `GIT_EXEC_PATH`/`GIT_TEMPLATE_DIR`/
  `GIT_PAGER=cat` and CA env vars, and points `SHELL` at bundled bash.
- **Confirmation gate (`.18`, latest published)**: `ToolConfirmation.DANGEROUS_TOOLS`
  is narrowed to exactly **`sms_send`, `ui_tap`, `ui_swipe`, `ui_type`**; the other 11 previously
  listed tools (`clipboard_set`, `notify`, `open_url`, `launch_app`, `share_text`, `open_settings`,
  `media_control`, `vibrate`, `tts_speak`, `tts_stop`, `torch`) run without confirmation. With
  Settings → Phone tools → "Confirm dangerous tools" ON (default), calls block the MCP worker
  while `ToolConfirmationActivity` shows `Allow android_<name>?` with **Allow once / Allow for this
  session / Deny**. "Allow for this session" adds that tool to the in-memory `allowedForSession`
  set, so later calls of that tool skip the dialog until app process restart. Deny returns
  `User denied confirmation for android_<name>`; no response for 90 s returns
  `Confirmation timed out for android_<name> (no response from user)`; both errors leave the phone
  unchanged. Setting OFF makes `requireApproval` a no-op. On Android 14+, Settings shows "Allow
  full-screen confirmations" when `canUseFullScreenIntent()` is false; if notification permission
  is missing/notifications disabled/full-screen not allowed, `requireApproval` fails fast with a
  clear `ToolException` instead of waiting 90 s. Details and device verification: **Confirmation
  gate** section in [ARCHITECTURE.md](ARCHITECTURE.md) and [VERIFICATION.md](VERIFICATION.md).
  Strings `tool_confirm_*` are in English + Russian.
- **TinyCC CLI runtime (self-built bionic since `.16`)**: `tcc` 0.9.28 in `PATH` (symlink to
  `libtcc_cli.so` via `libtcc_wrap.so`; old `libtcc.so` removed); use `tcc -run file.c` to
  compile+run in memory, `tcc -c file.c` for object files, `tcc -o prog file.c` to link, and shared
  objects work. Linked binaries written under app storage cannot be exec'd directly (Android 17
  W^X); use `tcc -run` or `android_c_run` to run C. Runtime zip `assets/toolchains/tcc-runtime.zip`
  contains Termux `ndk-sysroot_30_aarch64.deb` headers/CRT + self-built TinyCC internals, with
  TCC-compat fixes applied at packaging (C99 limits in `limits.h`, `HUGE_VAL`/`INFINITY`/`NAN`
  builtins in `math.h`, `__CHAR16_TYPE__`/`__CHAR32_TYPE__` in `uchar.h`); marker
  `.ready-v3` re-extracts it on existing installs updated from older releases.
- **Python packaging**: `pip` 26.3.1 + `setuptools` 84.2.1 are embedded via Chaquopy pip; a small
  `ensurepip` shim exposes `version()`/`bootstrap()` (no bundled wheels to install).

Permission-gated:
- `notify` → `android_notify` — local notification (POST_NOTIFICATIONS on Android 13+).
- `notifications_list` → `android_notifications_list` — active notifications via Notification access
  (user enables Settings → Notifications → Device & app notifications → OpenCode Local).
- `torch` → `android_torch` — camera flashlight (CAMERA runtime permission).
- `contacts_search` → `android_contacts_search` — READ_CONTACTS.
- `sms_list` / `sms_send` → `android_sms_list` / `android_sms_send` — READ_SMS / SEND_SMS
  (`sms_send` requires confirmation).
- `calendar_events` → `android_calendar_events` — READ_CALENDAR.
- `location` → `android_location` — ACCESS_FINE_LOCATION or ACCESS_COARSE_LOCATION (last known /
  single update up to 8 s).
- `ui_dump` / `ui_tap` / `ui_swipe` / `ui_type` → `android_ui_*` — requires user to enable
  **Settings → Accessibility → OpenCode Local** (accessibility service). They read the active window
  tree (text/desc/id/clickable/editable/bounds), dispatch tap/swipe gestures and set text on the
  focused editable node (`ui_tap`, `ui_swipe`, `ui_type` require confirmation).

Missing runtime permissions return a readable tool error with instructions (Settings → Apps →
OpenCode Local → Permissions, or `adb shell pm grant ai.opencode.mobilecode.local <permission>`), not
a crash. Notification listener / accessibility need manual system-settings toggles; the agent can
open those screens via `android_open_settings`.

Manifest additions: `MODIFY_AUDIO_SETTINGS`, `CAMERA`, `READ_CONTACTS`, `READ_SMS`, `SEND_SMS`,
`READ_CALENDAR`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `USE_FULL_SCREEN_INTENT`
(confirmation notifications, `.18`); `<queries>` for launcher apps and `TTS_SERVICE`; services
`AndroidNotificationListener` and `AndroidAccessibilityService` (protected by `BIND_*`
permissions).

## Downloadable self-built heavy toolchains (`.19`)

Settings → Phone tools → Compilers (`ToolchainManager.kt`, `ToolchainsSettingsView.kt`) lists
optional compiler packs from `https://raw.githubusercontent.com/ZuzeTt/opencode-local-toolchains/main/manifest.json`
and installs them into `files/toolchains/packs/<id>` after SHA-256 verification. Since `.20`, missing dependencies in `requires` are downloaded and installed automatically (e.g. tapping
download on Rust installs/updates Clang first); all packs are shown in one grey card as compact
rows (title, one version/size or installed/size line, trailing download/remove action), with
manifest descriptions kept short for the data layer only. The APK itself
keeps only the ~14 KB generic loader `libtool_loader.so` (`scripts/tool_loader.c`); the in-APK
server/Python/Chaquopy/TinyCC/QuickJS/userland stack is untouched and works without any pack.

- **Packs in `ZuzeTt/opencode-local-toolchains` release `packs-v1`:** `clang` 23.1.8-1
  (`clang-23.1.8-arm64.zip`, 64,142,328 bytes, SHA-256 `14573f14…0adf0`, self-built LLVM/Clang/LLD
  23.1.8 + NDK r28c API 33 sysroot; provides `clang`, `clang++`, `cc`, `c++`, `gcc`, `g++`,
  `ld.lld`, LLVM binutils, `aarch64-linux-android33-clang(++)`/`-ar`/`-ranlib` aliases, `ar`,
  `ranlib`, `oc-run`) and `rust` 1.100.1-2 (`rust-1.100.1-arm64.zip`, 84,251,635 bytes, SHA-256
  `52a21f31…e114`, self-built Rust 1.100.1 rustc + cargo + std, host = target
  `aarch64-linux-android`, linked against the Clang pack's `libLLVM.so`; `requires: ["clang"]`).
- **Loader config:** each command is a symlink in `files/local-opencode/bin` to
  `nativeLibraryDir/libtool_loader.so` plus a `<name>.conf` in `files/toolchains/tools`:
  `binary=`, `type=dynamic|static`, `preload=` (RTLD_GLOBAL), `arg=` (prepended; skipped for
  clang `-cc1`), `env=KEY=VALUE`. Loader reads `OC_TOOLCHAINS_DIR` (injected by `ToolEnvironment`);
  Kotlin expands `@ROOT@`/`@PACK@`/`@BIN@` and relative paths against the pack directory.
- **Dynamic execution without `execve` of app data:** pack ELF/shared objects are copied into
  `memfd` and loaded with `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`; `main` is found via
  `dlsym` or bionic `_start` GOT recovery; static PIE payloads are mapped segment-by-segment and
  entered at `e_entry`. The loader also interposes `dlopen()` to copy app-private plugin `.so`
  files (rustc procedural macros in `target/`) into memfds, and implements
  `oc-run <binary> [args]` / `oc-runner` as a generic runner for compiled binaries and cargo
  build scripts (`OC_HOST_RUNNER`, `CARGO_TARGET_AARCH64_LINUX_ANDROID_RUNNER`).
- **Rust/cargo environment:** `rustc.conf` passes `--sysroot=@PACK@` and `OC_RUST_SYSROOT=@PACK@`
  (patch 0013) and preloads `clang/lib/libc++_shared.so`, `clang/lib/libLLVM.so` and
  `rust/lib/librustc_driver-*.so`. `cargo.conf` sets `RUSTC=@BIN@/rustc`,
  `OC_HOST_RUNNER=@BIN@/oc-runner`, target runner, `CC/CXX/AR_aarch64_linux_android` and
  `--target=aarch64-linux-android33` flags. `ToolchainManager.refreshLinks` symlinks
  `libc++*.so` from all packs into `local-opencode/ul-libs`; `Userland.libraryPath` appends pack
  `lib` dirs; `ToolEnvironment` adds `OC_TOOLCHAINS_DIR`.
- **On-device usage:** with ThinLTO packs (Clang/LLVM rebuilt with `LLVM_ENABLE_LTO=Thin`,
  Rust rebuilt with `rust.lto = "thin"`) the same commands work: `clang/gcc/g++ file.c -o out`
  then `oc-run ./out`; `rustc main.rs -o app`
  then `oc-run ./app`; `cargo build`, `cargo run`, `cargo test` work in the real app shell
  (`untrusted_app`), including build scripts, proc-macros, crates.io downloads over HTTPS, and
  `cc`-crate C dependencies. Direct `./app` from app-private storage is blocked by Android W^X;
  `oc-run` (or `cargo run`) is the supported way to execute produced binaries. ThinLTO pack
  rebuilds are verified on the host by build logs/ELF inspection; on-device re-verification is
  pending a phone session.
- **Pack maintenance:** build scripts `build-llvm.sh`/`package-clang.sh` and
  `build-rust.sh`/`package-rust.sh` live in the toolchains repo; publish zips to release
  `packs-v1` (`gh release upload packs-v1 dist/<zip> --clobber`), bump `version`/`sha256`/`size` in
  `manifest.json`, and push `main`. `requires` fields gate installation and removal in the app.

## Verified `.18` release (confirmation gate rework, fast CI, Android-only cleanup; previous published)

- **Published build `0.9.11-local.18`** (versionCode 18), release
  <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.18>; APK
  `OpenCode-Local-0.9.11-local.18-arm64.apk`, **113,318,825 bytes** (~108 MiB), SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`; versionName
  `0.9.11-local.18`, versionCode 18, Android 13+/arm64-v8a, package
  `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.18 OC_VERSION_CODE=18 ./gradlew :app:assembleRelease -x lint` and
  signed with `scripts/sign-release.sh` (dedicated release key + v3 rotation lineage; v3 signer
  cert SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`). Installed on
  Realme GT Neo 6 (Android 17) with `adb install -r` over `.17`; versionCode=18/versionName
  `0.9.11-local.18` verified, data/sessions preserved, app + local server running (no
  uninstall/clear). Latest published release `v0.9.11-local.18`; previous `v0.9.11-local.17`.
- **Confirmation gate**: `DANGEROUS_TOOLS` exactly `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`;
  three-button Allow once / Allow for this session / Deny; per-tool in-memory `allowedForSession`
  reset on process restart; Settings → Phone tools "Confirm dangerous tools"
  (`SharedKeys.toolConfirmationEnabled`, default ON; OFF makes `requireApproval` no-op); Android
  14+ "Allow full-screen confirmations" (`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`, fallback app
  notification settings) when `canUseFullScreenIntent()` is false; fail-fast `ToolException` if
  notifications disabled/permission missing/full-screen not allowed. Launch via high-priority
  `NotificationCompat` notification (channel `tool_confirmations` `IMPORTANCE_HIGH`, category
  call, ongoing, `timeoutAfter` 90 s, tag `tool_confirmation` id 4100) with `setFullScreenIntent`
  + `contentIntent` + `USE_FULL_SCREEN_INTENT`; on Android 17 with screen on/unlocked the same
  PendingIntent is sent explicitly. `ToolConfirmationActivity` `singleTop` + `onNewIntent`; FIFO
  queue, one active dialog/notification, notification cancelled on resolve/timeout. Device
  verification on Realme GT Neo 6 (Android 17, debug `.debug` package separately installed,
  release `.17` data untouched during test, debug package uninstalled afterwards): app minimized
  to Home, MCP `sms_send` → dialog `Разрешить android_sms_send?` with all three buttons; Deny
  returned JSON-RPC error `User denied confirmation for android_sms_send`; "Разрешить на эту
  сессию" resolved `approved=true` in logs.
- **Tests/CI**: new `ToolConfirmationTests.kt` 5 tests + 24 `PcSyncTests`; `check.sh` runs
  translations ru, `assembleDebug`, `lintDebug`, `testDebugUnitTest` with both classes; local
  `check.sh` passed (`BUILD SUCCESSFUL`), `:app:compileReleaseKotlin` passed; full plain
  `:app:testDebugUnitTest` still has 18 legacy upstream failures excluded from the fork gate.
  `.github/workflows/ci.yml` fast gate: push/PR `main` + `workflow_dispatch`, ubuntu-24.04, JDK 21,
  SDK platform 37.1 + build-tools 37.0.0, no NDK/Zig/Rust/host deps/fetch-native/lint/translations,
  runs `./gradlew :app:assembleDebug :app:testDebugUnitTest --console=plain --tests
  'ai.opencode.app.sync.PcSyncTests' --tests 'ai.opencode.app.local.ToolConfirmationTests'`
  (verified locally with `jniLibs` + `assets/toolchains` temporarily hidden → `BUILD SUCCESSFUL`).
  `.github/workflows/native-payloads.yml` (tags `v*` + `workflow_dispatch`) holds the heavy
  pipeline (SDK + NDK 28.2.13676358, host deps incl zstd/cmake/clang, Zig 0.17.1, Rust stable +
  `aarch64-linux-android`, cache, `JOBS=4 scripts/fetch-native.sh`, `:app:assembleDebug -x lint`,
  uploads `native-payloads-<ref>` with jniLibs + assets/toolchains and debug APK).
  `close-outside-prs.yml` deleted.
- **Android-only cleanup**: entire upstream `ios/` tree removed (2139 files, ~43 MB) and
  `.github/workflows/ios-release.yml` removed; issue templates + `label-issue-platform.yml`
  Android-only; root `AGENTS.md` refreshed. Upstream `android-release.yml`, `relay-deploy.yml`,
  `label-issue-platform.yml` remain (`label-issue-platform.yml` Android-only); `relay/` and
  `packages/` remain. Root `README.md`/`README.ru.md` updated to `.18`;
  `THIRD_PARTY_NOTICES.md` unchanged.

## Previous: verified zstd loader, release signing and confirmation gate (`.17`, previous published; superseded by `.18`)

- Published build `0.9.11-local.17` (versionCode 17), APK `OpenCode-Local-0.9.11-local.17-arm64.apk`,
  **113,310,633 bytes** (~108 MiB), SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`; installed in place with
  `adb install -r` over `.16` (data/sessions preserved); Android 13+/arm64. Published as
  `v0.9.11-local.17` (previous published; superseded by `.18`); previous at the time
  `v0.9.11-local.16`.
- **Custom zstd loader**: server raw payload 158,992,648 bytes compressed `zstd -22 --ultra` into
  `libopencode_server_payload.so` (46,504,634-byte container); `libopencode_server.so` is a ~59 KB
  stub using `memfd` + `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)` + `main` resolved via
  entry GOT (no `execve`). Static musl CLI payloads (18 files, 129 command aliases) compressed into
  `libcli_payloads.so` (3,519,851-byte container); `libcli_loader.so` maps segments in anonymous
  memory and starts musl `_start` with crafted auxv; `assets/toolchains/userland-map.txt` points
  static commands to `libcli_loader.so`. `scripts/fetch-native.sh` now runs build-opencode →
  build-selfbuilt-userland → build-zstd-loaders; host `zstd` needed. APK savings vs `.16`:
  −15,377,556 bytes (−11.95%; 128,688,189 → 113,310,633).
- Verified in the release app on the phone: server starts through the zstd loader, and `grep -E`,
  `sed s///`, `qjs`, `git --version`, `tar --version` work through the zstd CLI loader.
- **Release signing**: dedicated PKCS12 key `keystore/release.p12` (gitignored `keystore/`), cert
  SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`, v3 proof-of-rotation
  lineage from previous debug cert `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`;
  `scripts/sign-release.sh` + `app/build.gradle.kts` (release keystore when properties exist,
  otherwise unsigned; no debug fallback). `adb install -r` from debug-signed `.16` preserved data.
- **Confirmation gate (as shipped in `.17`; superseded by `.18`)**:
  `ToolConfirmation.kt` + `ToolConfirmationActivity`; the `.17` dangerous list had 15 tools
  (`clipboard_set`, `notify`, `open_url`, `launch_app`, `share_text`, `open_settings`,
  `media_control`, `vibrate`, `tts_speak`, `tts_stop`, `torch`, `sms_send`, `ui_tap`, `ui_swipe`,
  `ui_type`) and a two-button Allow once / Deny dialog. Verified on phone: dialog shows
  `Разрешить android_vibrate?`, Deny returns `User denied confirmation for android_vibrate`.
- Tests/CI (`.17` as shipped; CI rewritten in `.18`): `PcSyncTests` 24 tests;
  `android/scripts/check.sh` ran `translations.py ru` + gate `assembleDebug lintDebug
  :app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests'`; legacy upstream app tests (18)
  excluded; passed locally (`BUILD SUCCESSFUL`). `.17` `ci.yml` also built native payloads (NDK,
  Zig, Rust, `fetch-native.sh`); in `.18`, `ci.yml` is the fast gate and `native-payloads.yml`
  builds payloads on tags `v*`/dispatch. README trimmed to English + Russian only;
  license/compliance notices added in `THIRD_PARTY_NOTICES.md` + `docs/local/licenses/`.

## Older: verified self-built remaining binaries (`.16`, older published; superseded by `.17`/`.18`)

- Published build `0.9.11-local.16` (versionCode 16), APK `128,688,189` bytes (vs `.15`
  `132,922,008` bytes; ~123 MB), SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; installed in place with
  `adb install -r` (data/sessions preserved). Release `v0.9.11-local.16` is an older published
  release (superseded by `.17`/`.18`).
- All remaining CLI/runtime binaries are now self-built from source (`libopencode_server.so` already
  self-built since `.15`): static musl PIE via Zig 0.17.1 built with **LTO** (`-flto` in
  `CFLAGS`/`LDFLAGS` for the static set except QuickJS, which grows ~26 KB with LTO; ~443 KB
  (443,136 bytes) saved across the static set) (zstd 1.6.0, sed 4.10, gzip 1.15,
  diffutils 3.12, grep 3.12 no PCRE2, findutils 4.11, tar 1.35, gawk 5.4.2, bzip2 1.0.8, xz 5.8.5,
  coreutils 9.12 101 applets, bash 5.3, jq 1.8.2, QuickJS-NG 0.18.0 `libqjs_cli.so`), NDK r28c
  bionic dynamic network tools/libs (OpenSSL 4.1.1, libcurl 8.24.0, curl, wget 1.25.0, git 2.98.0 +
  `git-remote-http`/`git-sh-i18n--envsubst`, zlib 1.3.1 + pcre2 10.50 static), Rust bionic ripgrep
  16.0.0 `librg.so` (no PCRE2, NEEDED only libdl/libc), self-built TinyCC 0.9.28 `libtcc_cli.so` +
  self-built `libtcc1.a`/backtrace + runtime zip (ndk-sysroot headers/CRT + self-built internals,
  marker `.ready-v2`). Removed `libpcre2-8.so`, `libqjs.so`, `libtcc.so`.
- Build: `scripts/build-selfbuilt-userland.sh` (complete self-build + packaging; called by
  `scripts/fetch-native.sh` together with `scripts/build-opencode-android.sh`), patches in
  `scripts/patches/{gzip-head,wget-openssl4,wget-tmpdir,git-build-shell}.patch`, manifest template
  `scripts/userland-map.txt` (135 BIN + 2 GIT + 3 LIB). Requirements: Zig 0.17.x, NDK r28c, Rust
  stable with `aarch64-linux-android`, clang, cmake, make, perl, patch, curl, git.
- Verified on phone `.16`: `android_c_run` `C=42`; shell `tcc` compiles linked executable and
  shared lib (`tcc -run` also works); `qjs -e 'print(42)'` → `42`; bash/sed/awk/tar/xz/zstd/diff/
  grep/jq versions print; gzip/bzip2/xz/zstd round-trip + `diff`; `curl` HTTPS `HTTP=200`; `wget
  example.com`; git local `init`/`commit`/`push`/`clone`/`log` and
  `git ls-remote https://github.com/git/git.git HEAD` work. Earlier git segfault was fixed by
  `NO_GECOS_IN_PWENT` (Android `pw_gecos` is NULL). Android 17 W^X still blocked executing linked
  binaries in app storage and the zstd loader in `.16`; fixed in `.17` via in-process loading.

## Verified self-built server and zstd loader limit (`.15` — historical; Termux CLI libs replaced by self-built in `.16`)

- APK `132,922,008` bytes installed in place (data preserved); app opens, chat works,
  `android_runtimes_status` called from the model returned “SELF BUILD OK” and confirmed Python
  (Chaquopy) is available.
- Zstd loader experiment: `memfd_create` + `subprocess.run(['/proc/self/fd/<fd>'])` from
  `python_run` inside the app → `PermissionError: [Errno 13] Permission denied` (Android W^X /
  SELinux blocks executing anonymous memfd binaries for targetSdk 37). Executing from
  `filesDir` is also denied (`./t: Permission denied`, seen with TinyCC link output). Therefore
  zstd-compressed executable payloads cannot be launched via `execve` on this setup without
  root/policy changes; the `.15` APK continued to ship uncompressed native libs. This was solved
  in `.17` by in-process loading (`android_dlopen_ext` from memfd for the server; anonymous
  segment mapping + musl `_start` for static CLI payloads).

## Verified image attachments as files (`.14`, Realme GT Neo 6)

- Local server env now includes `OPENCODE_FLAGS=media_blob` (LocalServerRuntime).
- Attached a 64×64 solid red PNG via composer + → Photos; asked the model for the color and saved
  file path. Reply: “solid red square” and
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/dadb95afa5cfdde0baa1172761b80f242c9807734b4a5eeda3fa92e4b6e68552`
  — confirming the image is stored in the blob store and named as a file path in the model context.
- Note: the blob file is read-only and has no extension; the prompt tells the model to copy it to a
  path with the extension before editing. Old already-sent inline images remain inline.

## Verified runtime fixes on phone (`.13`, Realme GT Neo 6 — legacy Termux userland, self-built in `.16`)

Installed in place with `adb install -r` (data/sessions preserved; `0.9.11-local.13`; APK
159,988,888 bytes):
- Local git push/clone/commit all worked after patching Termux `/bin/sh` path to `/system/bin/sh` and
  adding git-upload-pack/receive-pack symlinks (pull test only lacked upstream tracking; transport
  itself works).
- `tar -C tt -czf tt/tgz a; tar -C tt -xzf tt/tgz; cat tt/a` → `hello` (compressor shell works).
- From `python_run`: subprocess `bash`, `git`, `tcc` found via PATH; env flags LD_LIBRARY_PATH,
  GIT_EXEC_PATH, SSL_CERT_FILE, OPENCODE_TCC_BIN all `True`.
- `dns.resolver.resolve('example.com','A')` → 8.6.112.7 (Android DNS auto-config).
- `freeze_time('2020-01-01').start()` → instant, `datetime.now().year` → 2020 (`_MONOTONIC` clock +
  user-code-only line tracing).
- PyJWT RS256 remains unavailable: no `cryptography` cp314 Android wheel (HS256 works).

## Verified CLI userland and pip fix on phone (`.12`, Realme GT Neo 6 — legacy Termux packages; self-built in `.16`)

- Installed in place with `adb install -r` (data/sessions preserved; `0.9.11-local.12`; APK
  159,985,640 bytes).
- Shell: `bash --version` → 5.3.20; `ls --version` → GNU coreutils 9.12; `sed` 4.10; `awk` → GNU
  Awk 5.4.2; `tar` 1.35; `xz` 5.8.5; `zstd` 1.6.0; `diff` 3.12; `grep` 3.12; `jq` runs; `git
  --version` → 2.98.0; `git init`/`add`/`commit`/`log` worked; `curl -s -o /dev/null -w
  HTTP=%{http_code} https://example.com` → HTTP=200; `wget -qO- https://example.com` returned the
  Example Domain HTML; `printf hello | gzip | gzip -d` → hello.
- `android_python_pip install numpy` with the new `--only-binary=:all:` default succeeded:
  numpy 2.6.0rc1 (cp314, android_arm64_v8a) into `.pydeps`; `python_run` imported it and computed
  `np.arange(6).reshape(2, 3).sum()` → 15. This replaces the previous failure where pip fell back to
  `numpy-2.5.5.tar.gz`, tried build isolation via `/system/bin/app_process64`, and died with
  “Unable to find class com/android/internal/os/ApplicationSharedMemory”.

## Verified scripting runtimes on phone (`.11`, Realme GT Neo 6 — legacy Termux TinyCC; self-built in `.16`)

Installed in place with `adb install -r` (data/sessions preserved, version `0.9.11-local.11`, APK
140 MB / 146,181,712 bytes):
- `android_python_run`: `importlib.metadata.version('pip')` → 26.3.1, `setuptools` → 84.2.1,
  `ensurepip.version()` → 26.3.1.
- `android_python_pip --version` → stdout `pip 26.3.1 from .../chaquopy/AssetFinder/requirements/pip
  (python 3.14)`; `android_python_pip install six` → installed to `.pydeps`; `python_run` imported
  `six 1.17.0` from `workspace/.pydeps/six.py`.
- `android_c_run` with `#include <stdio.h> … printf("C=%d\n", 40+2)` → stdout `C=42`, exit 0.
- Shell with model: `tcc -run t.c` → `T=42`; `tcc -o t t.c` linked without compiler errors, but
  `./t` → `/system/bin/sh: ./t: Permission denied` (Android W^X; expected).
- Earlier `.10` checks (Python 3.14.8 + QuickJS 0.18.0 + qjs in PATH) still pass.

## Verified scripting runtimes on phone (`.10`, Realme GT Neo 6)

Installed in place with `adb install -r` (data/sessions preserved, version `0.9.11-local.10`, APK
133 MB):
- Chat prompt calling `android_python_run` with `import sys; print(sys.version); print(6*7)` and
  `android_js_run` with `print(21+21)` → model reported Python 3.14.8 / 42 and JS / 42; UI shows
  “Использовано: Android python run, Android js run”.
- Prompt calling `android_runtimes_status` + shell `qjs -e 'print(21+21)'` → status showed
  “Python — CPython через Chaquopy (in-process JNI)” and “qjs — доступен: версия 0.18.0, в PATH”;
  shell output 42 (CLI runtime truly executed through the PATH symlink).
- `.10` details: Chaquopy 17.2.0, Python 3.14.8; QuickJS-NG 0.18.0 from Termux bionic deb
  (legacy; replaced by self-built QuickJS-NG in `.16`);
  `abiFilters = arm64-v8a` dropped ~15 MB of unused ABI jingle libs while Python+QuickJS added
  ~13.5 MB compressed, net APK 135 → 133 MB.

## Verified on phone (`.9`, Realme GT Neo 6)

Installed in place with `adb install -r` (data/sessions preserved, package 0.9.11-local.9):
- Chat prompt “Call the android_device_info tool…” → OpenCode invoked `Android device info`, reply:
  “Модель телефона: RMX3852 (realme), Android 17, заряд батареи: 89%.”
- Chat prompt “Call android_permissions_status…” → invoked tool and listed granted
  POST_NOTIFICATIONS/CAMERA, missing READ_CONTACTS/READ_SMS/SEND_SMS/READ_CALENDAR/location, and
  accessibility/notification-listener disabled — confirming tool discovery and JSON results.
- Other permission-gated tools were not exercised against user's private data; code paths compile
  and return permission/open-settings guidance.

## Not implemented (deliberately / future)

- KDE Connect integration — excluded by user request ("кроме kde").
- Screen capture / MediaProjection recording (needs per-session consent Activity + mediaProjection
  FGS type) — not yet.
- Camera photo/audio recording, shared-storage file manager (scoped storage/SAF), telephony calls,
  Bluetooth/NFC toggles, app force-stop/uninstall — not yet.
- Runtime permission UI inside the app: currently use system app settings or adb `pm grant`.
- If visuals needed, add per-tool progress/struct content; current results are text/JSON MCP content.

## Adding a new tool

1. Add a `ToolDefinition("<name>", "<desc>", schema { … }) { context, args -> … }` entry in
   `AndroidTools.definitions` (MCP name **without** `android_`; namespace adds it).
2. Implement handler in `AndroidTools`; return a string (JSON/text) or throw `ToolException`.
3. Add manifest permission/service/query if needed; handle runtime permission via
   `requirePermission(context, Manifest.permission.X, "X")`. Only tools that should trigger the
   confirmation gate belong in `ToolConfirmation.DANGEROUS_TOOLS`; currently that set is exactly
   `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`. A listed tool automatically blocks on the three-
   button Allow once / Allow for this session / Deny dialog (unless allowed for the session or the
   Settings toggle is OFF) and blocks/fails on timeout or denial.
4. Tools are discovered dynamically via MCP `tools/list`; no config changes needed. Rebuild release,
   sign with `scripts/sign-release.sh`, `adb install -r`, and test via a chat prompt (free model
   tool calling works). Test Allow once, Allow for this session and Deny for dangerous tools.
5. Update `docs/local/TOOLS_EXTENSIONS.md`, `CHANGELOG.md`, `VERIFICATION.md`, `README.md` and
   `README.ru.md` current build/SHA, and `THIRD_PARTY_NOTICES.md` if adding any third-party code or
   native library (README is English + Russian only since `.17`).
