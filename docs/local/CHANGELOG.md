# Changelog — local fork

## `0.9.11-local.15` (current, versionCode 15)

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
- Custom zstd loader experiment (not shipped): tested executing an anonymous `memfd_create` binary
  from the app UID via Python `subprocess.run(['/proc/self/fd/N'])` on the phone; Android 17
  returned `PermissionError: [Errno 13] Permission denied` (W^X/SELinux blocks executing
  memfd/app-storage binaries for targetSdk 37). Per plan, stopped at self-build only; compressed
  payload loading would need an OS-policy change/root and was not integrated.
- Verified on phone `.15` via in-place `adb install -r` (data/sessions preserved): server starts,
  chat works, MCP tool `android_runtimes_status` returns “SELF BUILD OK” and Python/Chaquopy is
  available.

## `0.9.11-local.14` (versionCode 14)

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

## `0.9.11-local.13` (versionCode 13)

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

## `0.9.11-local.12` (versionCode 12)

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

## `0.9.11-local.11` (versionCode 11)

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

## `0.9.11-local.10` (versionCode 10)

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

## `0.9.11-local.9` (versionCode 9)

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
`ai.opencode.mobilecode.local` (debug: `.local.debug`), signed with local debug keystore so
`adb install -r` preserves data. Upstream base: `anomalyco/opencode-mobile` `dev` (2026‑12‑23),
OpenCode server 2.6.7 bionic arm64.

## `0.9.11-local.7` (current, versionCode 7)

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
- Added maintainer docs in `docs/local/` and fork rules in root `AGENTS.md` (this change).

## `0.9.11-local.6` (versionCode 6)

- Added live sync progress to `PcSync`/`AppSyncSheet`: stages Connecting, ConfigFiles, Skills,
  Credentials, Applying with current/total; strings English+Russian.
- Parallel directory listing/download; removed arbitrary project-location skill scan.
- Removed timeout wrapper's blocking issue via `runInterruptible`/`runBlocking`.
- Found remaining hang at `Файлы конфигурации: 58 из 59`: was downloading 271 MB binary from
  `~/.opencode/bin/opencode` before size check; fixed in `.7`.

## `0.9.11-local.5` (versionCode 5)

- Performance pruning for sync (directories visuals/screenshots/images/...; binary extensions;
  1 MiB per-file cap; total bytes cap; project scan reduced to default + 4 recent concurrently).
- Overall timeout + localized `sync_error_timeout`; still sequential file download.
- Installed in place; data preserved. Still felt slow on real PC due project location boot and
  large file handling.

## `0.9.11-local.4` (versionCode 4)

- Final non-debuggable release after cleanup testing; still initial sync implementation (copied
  all config files up to 64 MB / 3000 files sequentially, queried up to 50 PC projects).
- Tested synthetic PC sync and cleaned fake test data; published first GitHub repo/release
  (`OpenCode-Local-0.9.11-local.4-arm64.apk`, sha `f3ddfff9…`), then superseded.

## `0.9.11-local.3` (versionCode 3, temporary debuggable)

- Temporarily `isDebuggable = true` release only to use `run-as` for inspecting/cleaning local
  test artifacts and reading local server password during tests. Never shipped as final.
- Reverted before `.4`.

## `0.9.11-local.2` (versionCode 2)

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

## `0.9.11-local` (versionCode 1)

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
