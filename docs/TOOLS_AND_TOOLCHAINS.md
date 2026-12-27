# Agent tools, runtimes and toolchains

OpenCode Local adds three layers on top of the official Android app:

1. an in-process Android MCP bridge with 45 phone tools;
2. hybrid scripting runtimes and a self-built shell userland;
3. optional, separately downloaded compiler/toolchain packs.

## In-app Android MCP bridge

The bridge is a small Kotlin HTTP server speaking MCP Streamable HTTP (JSON-RPC 2.0):

- `local/AndroidMcpServer.kt` binds `127.0.0.1:4097` (or the next free loopback port) and requires
  a random per-install `Authorization: Bearer <token>` stored in
  `shared_prefs/local_android_mcp.xml`. It handles `initialize`, `notifications/initialized`,
  `tools/list` and `tools/call` over `POST /mcp`; `GET` returns 405.
- `local/AndroidTools.kt` holds tool definitions, schemas and handlers. Handlers return text/JSON
  or throw `ToolException` for expected errors (missing permission, no TTS engine, no location fix).
- `LocalServerRuntime.ensureStarted` starts the bridge before spawning the OpenCode server and
  injects its config through `OPENCODE_CONFIG_CONTENT`. Because this is merged above user config
  files, syncing a PC config cannot remove the `android` MCP server.
- OpenCode prefixes MCP tool names with the server name, so a tool named `device_info` appears to
  the model as `android_device_info`.
- `local/ToolConfirmation.kt` implements the confirmation gate for dangerous tools (below).
- On a cold app start, an orphaned local server on the port is killed and respawned so it picks up
  the current config/token.

## Tools

All 45 tools are exposed to the model with the `android_` prefix.

### Device and apps

- `device_info` — model, Android/SDK/ABIs, battery percent/charging/temperature, screen state,
  network transports, volumes, storage free/total, uptime, locale/timezone, display size/density.
- `permissions_status` — granted runtime permissions plus notification-listener and accessibility
  state.
- `clipboard_get` / `clipboard_set` — read/write clipboard text (Android may restrict background
  reads).
- `notifications_list` — active notifications via Notification access.
- `notify` — post a local notification (POST_NOTIFICATIONS on Android 13+).
- `apps_list` — launchable apps (package + label), filtered/limited.
- `open_url`, `launch_app`, `share_text`, `open_settings` — open a URL, launch an app by package,
  share text, or open Android settings pages (app details, notification listener, accessibility,
  Wi-Fi, Bluetooth, location, sound, display, battery, storage, NFC, language, date, device info).
- `media_control` — play/pause/toggle/next/previous/volume actions on media, ring, notification,
  alarm or call streams.
- `vibrate`, `torch`, `tts_speak`, `tts_stop` — vibration, camera flashlight, Android TTS.
- `contacts_search`, `sms_list`, `sms_send`, `calendar_events`, `location` — contacts search
  (READ_CONTACTS), SMS list/send (READ_SMS/SEND_SMS), calendar events (READ_CALENDAR) and last
  known/single location update.
- `ui_dump`, `ui_tap`, `ui_swipe`, `ui_type` — inspect the active accessibility window tree and
  dispatch gestures/typing through the accessibility service. `ui_tap`, `ui_swipe` and `ui_type`
  require confirmation.

### Scripting and toolchain tools

- `python_run` — run Python 3.14 code in embedded CPython (Chaquopy/JNI). Args: `code`, optional
  `timeout_ms` (default 30 s, max 600 s). Returns JSON `{ok, stdout, stderr, duration_ms, error?}`;
  cwd is the OpenCode workspace, state persists between calls in the same app process, output is
  clipped at 64 KB.
- `python_info` — embedded Python version, paths and packaged distributions.
- `python_pip` — run pip against the embedded/CLI Python environment. `install ...` targets
  `<workspace>/.pydeps`, which subsequent `python_run` calls import from. Supports wheels and PEP
  517 sdists with build isolation; `--no-binary`/`--only-binary` are respected. For long builds it
  returns `{"ok":true,"running":true,"job":"N","status":"running",...}` after ~30 s while pip keeps
  building; poll `python_pip_status(job=N)` for the final JSON. Overall timeout default 600 s, max
  3600 s. While a background pip job is active, further `python_pip`/`python_run` calls return a
  busy response with the active job id.
- `python_pip_status` — poll a background pip job; returns running/elapsed JSON or the final
  `ok`/`exit_code`/`stdout`/`stderr`/`duration_ms` result.
- `js_run` — run JavaScript with the QuickJS-NG CLI runtime (`qjs -e`); returns exit code,
  stdout/stderr, duration and error.
- `c_run` — compile and run C source with TinyCC (`tcc -run`, in memory) on arm64 bionic with
  bundled ndk-sysroot headers and libc/libm/libdl.
- `runtimes_status` — report Python JNI/CLI, QuickJS, TinyCC, `rg`, make and pkg-config
  availability/versions/paths.
- `toolchains_list` — list downloadable packs with id/title/version/size/license/`requires`/
  commands and install state (`installed`, `installed_version`, `installed_bytes`,
  `update_available`, `busy`, `progress_percent`, `error`). `refresh: true` re-fetches
  `manifest.json`; otherwise the cached manifest is used. Poll while installing.
- `toolchains_install` — start downloading/installing a pack by `id` in the background; missing
  `requires` dependencies are installed or updated first. Returns immediately; poll
  `toolchains_list` until `installed=true` and `busy=false`, after which the pack commands are in
  `PATH` without a server restart.
- `toolchains_remove` — remove an installed pack; blocked if another installed pack requires it.
- `toolchains_update_all` — queue updates for every installed pack whose manifest version differs;
  poll `toolchains_list`. Returns the number started/updatable.
- `toolchains_verify` — verify all installed packs at once: metadata, declared binaries/preloads,
  PATH links and a version smoke command; returns per-pack results and duration.
- `storage_status` — free/total app storage, installed pack sizes, download/staging size, pip/uv/
  Cargo/Go cache sizes, and which packs are installed or busy.
- `storage_cleanup` — delete download archives, stale `.staging`/`.old` directories and pip, uv,
  Cargo and Go download caches; installed packs and `workspace/.pydeps` are kept. Returns bytes
  freed and updated storage figures.
- `diagnostics_report` — write a local plain-text report under
  `Android/data/ai.opencode.mobilecode.local/files/diagnostics/` with app/device info, memory and
  PSS, storage, toolchain state, server log and OpenCode log tails (API keys/tokens/passwords are
  redacted) and return its path, size and one-line summary.
- `diagnostics_export` — create a ZIP with the text report, `samples.csv` (app/server PSS and CPU
  samples every 5 s) and redacted server/OpenCode log tails.
- `auto_cleanup` — run the daily housekeeping now and return bytes freed/summary.
- `backup_create` — write a ZIP of app settings, OpenCode HOME and workspace under
  `Android/data/<package>/files/backups/` and return its path, file count, bytes and duration.
- `backup_restore` — restore from a ZIP path under the app's backups directory; stops the server,
  writes a `pre-restore-*.zip` safety copy, replaces data atomically and restarts the server.
- `backup_list` — list local backup ZIPs (external and internal backups directories).

### Permissions

Missing runtime permissions return a readable error with instructions (Android Settings → Apps →
OpenCode Local → Permissions, or `adb shell pm grant ai.opencode.mobilecode.local <permission>`),
not a crash. Notification-listener and accessibility access need manual toggles in system
settings; `android_open_settings` can open the relevant screens.

Manifest permissions include `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE` /
`FOREGROUND_SERVICE_SPECIAL_USE`, `USE_FULL_SCREEN_INTENT`, `MODIFY_AUDIO_SETTINGS`, `CAMERA`,
`READ_CONTACTS`, `READ_SMS`, `SEND_SMS`, `READ_CALENDAR`, `ACCESS_FINE_LOCATION`,
`ACCESS_COARSE_LOCATION`, plus `<queries>` for launcher apps and TTS services.

## Confirmation gate

`ToolConfirmation.DANGEROUS_TOOLS` is exactly four MCP names: `sms_send`, `ui_tap`, `ui_swipe` and
`ui_type`. All other tools do not prompt.

- With Settings → Phone tools → **Confirm dangerous tools** ON (default), calls block the MCP
  worker while `ToolConfirmationActivity` shows **Allow android_<name>?** with **Allow once /
  Allow for this session / Deny**.
- **Allow for this session** permits that tool until app process restart. Deny returns
  `User denied confirmation for android_<name>` without executing; 90 s timeout returns
  `Confirmation timed out for android_<name> (no response from user)`.
- The Settings toggle OFF makes confirmation a no-op. On Android 14+, Settings shows an
  **Allow full-screen confirmations** shortcut when full-screen intent access is missing.
- The dialog is launched via a high-priority notification (`tool_confirmations` channel,
  `setFullScreenIntent` + `contentIntent`); on Android 17 with the screen on/unlocked the
  PendingIntent is sent explicitly. Requests are serialized through a FIFO queue, and
  `ToolConfirmationActivity` is `singleTop` with `onNewIntent`.
- If notifications are disabled, `POST_NOTIFICATIONS` is missing, or full-screen confirmation is
  not allowed, the call fails fast with a `ToolException` explaining what to enable.
- MCP `tools/list` appends "Requires the user to confirm in the app before it runs." to the four
  dangerous tool descriptions.

Device verification notes are in [VERIFICATION.md](VERIFICATION.md).

## Scripting runtimes and shell userland

- **Embedded Python:** CPython 3.14.8 via Chaquopy 17.2.0 (JNI, in-process) with `pip` 26.3.1 and
  `setuptools` 84.2.1. `ensurepip` is shimmed for `version()`/`bootstrap()`. `python_pip` targets
  `workspace/.pydeps`; `python_run` persists globals/modules within the app process and enforces a
  trace-based timeout.
- **Pip source builds:** on-device builds use PEP 517 build isolation. Embedded `sys.executable`
  points to the standalone CLI Python; pip runner scripts are materialized with `.py` symlinks;
  CPython 3.14.8 Android headers (`assets/toolchains/python-include.zip`) are extracted by
  `PythonCliRuntime` into `files/local-opencode/python/include/python3.14`;
  `oc_android_site.py`/`.pth` and `opencode_python.py` fix Chaquopy host sysconfig paths. A
  startup hook also patches known sdists whose build files reject `sys.platform == "android"`:
  `psutil`'s `LINUX = sys.platform.startswith("linux")` becomes
  `startswith(("linux", "android"))` while the build runs in the unpacked source directory. The
  environment exports `CC=clang`, `CXX=clang++`, `AR=ar`, `RANLIB=ranlib`, `CFLAGS=-O3 -DNDEBUG`
  and `LDSHARED=clang -shared ...` (the Clang pack is required for sdists). `libc++_shared.so` from
  NDK r28c is bundled in the APK so C++ extensions (for example `ujson`) import in both embedded
  `python_run` and CLI Python. Verified on device with `markupsafe` and `ujson` sdists.
- **Standalone Python CLI:** `libpython_cli.so` in `nativeLibraryDir` is exposed as `python` /
  `python3`, loads Chaquopy's `libpython3.14.so`, sets `PYTHONHOME` to the extracted Python tree,
  runs a real separate CPython process, and adds `workspace/.pydeps` to `PYTHONPATH`. Console
  scripts (`pip`, `pip3`, `pip3.14`, `pytest`, etc.) are exposed automatically from `PYTHONHOME/bin`
  and `workspace/.pydeps/bin`.
- **QuickJS:** self-built QuickJS-NG 0.18.0 static-PIE `libqjs_cli.so`, exposed as `qjs`; powers
  `js_run` and shell `qjs` usage.
- **TinyCC:** self-built TinyCC 0.9.28 (`libtcc_cli.so` + wrapper), symlinked as `tcc`; runtime zip
  contains Termux `ndk-sysroot_30_aarch64.deb` headers/CRT plus TinyCC internals, with TCC-compat
  fixes and marker `.ready-v3` for re-extraction on updates. Use `tcc -run` or `android_c_run` to
  run C code; linked binaries in app storage cannot be executed directly under Android W^X.
- **GNU CLI userland:** self-built bash 5.3, GNU coreutils 9.12 (101 applets), sed 4.10, gawk 5.4.2,
  findutils 4.11, tar 1.35, xz 5.8.5 (+`xzdec`), zstd 1.6.0, diffutils 3.12, jq 1.8.2, git 2.98.0
  (with HTTP helpers), curl, wget 1.25.0, grep 3.12 (no PCRE2), gzip 1.15, bzip2 1.0.8, GNU make
  4.4.1 and pkgconf 2.5.1 (`pkg-config`). Commands and library symlinks live in
  `files/local-opencode/bin` / `ul-libs`; stale symlinks are cleaned on APK updates. Static musl
  PIE tools are built with Zig 0.17.1 + LTO (except QuickJS) and loaded through the zstd CLI loader;
  network tools/libs use NDK r28c bionic dynamic builds (OpenSSL 4.1.1, libcurl 8.24.0, zlib 1.3.1,
  PCRE2 10.50 static for wget).
- **Exec/path compatibility:** `liboc_exec_shim.so` is injected via `LD_PRELOAD` into spawned
  processes; patched bundled bash/coreutils plus `oc-run` provide `#!`/app-private ELF handling and
  map `/tmp`, `/bin`, `/usr/bin`. `Userland` extracts `cert.pem`, configures CA env vars, git
  paths/templates, `GIT_PAGER=cat`, `WGETRC` and `SHELL`.
- `assets/toolchains/cert.pem` is used for HTTPS requests from CLI tools; the server's own network
  stack uses Android's trust store.

## Downloadable toolchain packs

Settings → Phone tools → Compilers (`feature/settings/.../ToolchainManager.kt` and
`ToolchainsSettingsView.kt`) lists optional packs from
`https://raw.githubusercontent.com/ZuzeTt/opencode-local-toolchains/main/manifest.json`, downloads
them into `files/toolchains/packs/<id>` after SHA-256 verification, and shows install/update/remove
actions in a compact card. Packs with `requires` dependencies install or update those dependencies
first (for example Rust installs Clang first). Removal is blocked while another installed pack
depends on the removed pack; removing a dependency cascades to dependents from the UI. The APK
ships only the small generic loader `libtool_loader.so` built from `scripts/tool_loader.c`; the
in-APK stack works without any pack.

Downloads are resumable (a `.part` file plus HTTP `Range` is kept between attempts) and verified
against the manifest SHA-256. Before installing, the manager checks that roughly twice the archive
size plus 32 MiB is free. After unpacking it validates every declared command binary and preload
path, writes metadata, refreshes wrapper links and runs a fast smoke test (`--version` for the
main command) through the installed wrapper. If validation or the smoke test fails, the new/staged
directory is removed, the previous directory and metadata are restored and links are refreshed, so
a broken pack never replaces a working installation. The Compilers screen shows a storage card
(free/total space; installed packs vs. pip/Cargo/Go/download caches) with a one-tap cache cleanup
that keeps installed packs and Python packages, plus **Update all**, **Verify all packs** and an
**Auto cleanup (daily)** toggle. Auto cleanup runs at most once per 24 h when the app starts and
after the idle server stops: pip/uv/Cargo/Go/download caches and toolchain staging, temp files older
than a day, old rotated OpenCode logs, and old diagnostics/internal backups beyond the newest
3–5 files.

Current packs and versions are listed in the [project README](../README.md#available-toolchain-packs)
and in the [toolchains repository](https://github.com/ZuzeTt/opencode-local-toolchains).

How packs run:

- Each command is a symlink in `files/local-opencode/bin` to
  `nativeLibraryDir/libtool_loader.so` plus a `<name>.conf` file in `files/toolchains/tools` with
  `binary=`, `type=dynamic|static`, `preload=`, `arg=` and `env=` entries. The loader reads
  `OC_TOOLCHAINS_DIR`; Kotlin expands `@ROOT@`, `@PACK@`, `@BIN@` and relative paths against the
  pack directory.
- Pack ELF/shared objects are copied to `memfd` and loaded with
  `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`; `main` is resolved via `dlsym` or bionic
  `_start` GOT recovery. Static PIE payloads are mapped segment-by-segment and entered at
  `e_entry`. `dlopen()` is interposed to load app-private plugin `.so` files (such as Rust
  procedural macros) through memfds. `oc-run` / `oc-runner` execute compiled binaries and Cargo
  build scripts.
- **Clang/LLVM** uses a wrapper (`oc-clang-wrapper.sh`) with default target
  `aarch64-linux-android37`, NDK r30 API 37 sysroot, header-free bionic/glibc compat layer
  (`pthread_cancel` stubs, `program_invocation_*`, `gnu_get_libc_version`, linker scripts for
  glibc-only libraries), and translates `-static`/`-static-pie`/`-Wl,-Bstatic` to dynamic linking
  with a warning. Since pack `23.1.8-6`, `ld` and `aarch64-linux-android-ld` resolve through LLD's
  GNU driver. The wrapper sets unified `TMPDIR`/`HOME`/`PATH`/`LANG`/`LC_ALL`.
- **GCC-compatible pack** provides `gcc`, `g++`, `gcc-ar`, `gcc-ranlib` through the Clang wrapper
  in GCC driver mode. It is not GNU GCC.
- **Rust/cargo** gets `--sysroot` and `OC_RUST_SYSROOT`, preloads `libc++_shared.so`, `libLLVM.so`
  and `librustc_driver-*.so`, and configures `RUSTC`, `OC_HOST_RUNNER`, the Cargo target runner,
  `CC`/`CXX`/`AR` and `--target=aarch64-linux-android`. `libc++*.so` from packs are symlinked into
  `local-opencode/ul-libs`; library paths include pack `lib` dirs. ThinLTO builds are used for the
  Clang/LLVM and Rust packs.
- **Build-tools** supplies CMake 4.5.2 (with `Templates/` for CPack and Android libuv/qsort_r/TLS
  fixes), Ninja, Meson with a bundled Android cross file, m4, Perl, Autoconf, Automake and
  Libtool. `@PACK@`/`@ROOT@`/`@BIN@` placeholders in unpacked scripts are expanded for
  relocatability.
- **Go** is Go 1.27.5 for Android arm64 with patched pure-Go DNS resolver reading
  `OPENCODE_DNS_SERVERS`/`OPENCODE_DNS_SEARCH`; the `go` wrapper routes `pkg/tool` and
  `go run`/`go test` through `oc-run`, `os.Executable()` honors `OC_PROGRAM_PATH`, and the pack also
  ships `gofmt`, `gh`, `shfmt` and delve.

To update a pack, upload the new zip to release `packs-v1` and the `.tar.zst` to `packs-v2` in the toolchains repository and bump
`version`, `size`, `sha256`, commands and `requires` in its `manifest.json`; the app's manifest HTTP
cache is disabled so new packs appear immediately. Pack build scripts and packaging live in that
repository.

## Backup, restore and diagnostics

Settings → Phone tools → **Backup and restore** exports a ZIP with app storage preferences
(`datastore/app-storage.preferences_pb`), OpenCode HOME (`home/`, skipping `.cache`, `.npm`,
`.cargo/registry`, `go/pkg`, `tmp` and logs) and workspace (skipping `.pydeps`, `node_modules`,
`.venv`, `__pycache__`, `.cache`). Restoring extracts to a staging directory with zip-slip checks,
validates `metadata.json` (format 1), stops the local server through `LocalServerControl`, writes a
safety backup `files/backups/pre-restore-<stamp>.zip`, replaces data with rollback on error, restarts
the server and asks for an app restart when settings were restored. The same operations are exposed
as `backup_create`/`backup_restore`/`backup_list` MCP tools using external backups.

Settings → Phone tools → **Diagnostics** opens live charts (10-minute ring buffer, sampled every 5 s
by `DiagnosticsMonitor` from `/proc` and ActivityManager: app/server PSS or RSS fallback and CPU
percent per core) and buttons to save a text report or export a ZIP archive containing the report,
`samples.csv` and redacted log tails.

## `tar.zst` pack archives

Since `0.9.15-local.14`, `ToolchainManager` reads `manifest-v2.json` from the toolchains repository
and prefers `format: "tar.zst"` packs; `format: "zip"` entries remain supported. All 11 packs are
also published as `.tar.zst` in release `packs-v2` and shrink from 444.1 MB (zip) to 283.8 MB (36.1%
smaller). Extraction is done by `libtarzst.so` (built by `scripts/build-tarzst.sh` from zstd 1.6.0's
generated decoder amalgamation and `scripts/tarzst_extract.c`), loaded via `System.loadLibrary`:
streaming `ZSTD_decompressStream` feeds a tar parser handling GNU/PAX long names, regular files,
directories, symlinks and hardlinks; all writes use `openat`/`mkdirat`/`symlinkat`/`linkat` with
`O_NOFOLLOW`, paths containing `..` or absolute paths are rejected and symlink targets must stay
inside the staging directory. Downloads of archives ≥1 MiB use up to 8 parallel HTTP Range
connections with per-chunk resume (`.part.chunks/`), working around GitHub CDN per-connection
throttling; fallback is sequential Range resume. The legacy `manifest.json` keeps zip URLs in
`packs-v1` for older app versions, while `.tar.zst` assets live in `packs-v2`.

## Node.js toolchain

The `nodejs` pack (toolchains repository) ships Node.js 24.24.0 LTS, npm 12.2.3, npx and corepack in
a 37.0 MiB archive with bundled ICU 79, OpenSSL 4.1.1, SQLite 3.55.0, c-ares 1.34.9, zlib 1.4 and
libc++_shared (Termux bionic packages built with NDK r30). It requires `clang` for `oc-run`; its
wrapper preloads the pack's libc++ and points `NODE_EXTRA_CA_CERTS` at the app's extracted
`toolchains/cert.pem`.

## Appearance and AMOLED option

Settings → Appearance has the System/Light/Dark mode override, the 48-theme picker (including the
curated `AMOLED` palette) and, since `0.9.15-local.12`, an experimental **AMOLED pure black** toggle
(`ThemeSharedKeys.appearanceAmoledBlack`, off by default). When dark mode is active it overrides the
resolved `OpenCodeColors`, its `variant` surfaces and Material colour scheme for any theme:
`canvas`/`groupedCanvas` are `#000000`, cards `#060606`, code bands `#030303`, user bubbles
`#0C0C0C`, inline-code and neutral control fills `#121212`, and the session drawer is black. Text
fields (a mix of floating surface and user bubble) and composer buttons therefore sit close to
black instead of the regular theme's grey cards. Accents, syntax and diff colours stay from the
selected theme. Light mode ignores the toggle. The change is covered by `ThemePaletteTests`.

## Not implemented (deliberately)

- Screen capture / MediaProjection recording (needs a consent activity and FGS type).
- Camera photo/audio recording, shared-storage file manager (SAF), telephony calls,
  Bluetooth/NFC toggles, app force-stop/uninstall.
- Runtime permission prompts inside the app: use system app settings or adb `pm grant`.
- KDE Connect integration (excluded by request).
- Visual/structured content for tool results: current MCP results are text/JSON.

## Adding a new tool

1. Add a `ToolDefinition` entry in `AndroidTools.definitions` (MCP name without the `android_`
   prefix), with a schema and handler.
2. Implement the handler in `AndroidTools`; return JSON/text or throw `ToolException`.
3. Add any manifest permission/service/query; check runtime permission with
   `requirePermission(context, Manifest.permission.X, "X")`.
4. If the tool is dangerous, add it to `ToolConfirmation.DANGEROUS_TOOLS` and test Allow once,
   Allow for this session and Deny. Do not bypass the gate.
5. Rebuild the app (`android/scripts/check.sh`), test through a chat prompt or MCP call, and update
   this document, [CHANGELOG.md](CHANGELOG.md), [VERIFICATION.md](VERIFICATION.md) and the READMEs if
   user-visible behaviour or bundled third-party code changes.
