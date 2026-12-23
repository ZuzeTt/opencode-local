# Handoff — OpenCode Local fork (2026‑12‑24)

Read first: [README.md](README.md), then [ARCHITECTURE.md](ARCHITECTURE.md), [PC_SYNC.md](PC_SYNC.md),
[BUILD_TEST.md](BUILD_TEST.md), [TROUBLESHOOTING.md](TROUBLESHOOTING.md),
[TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md), [CHANGELOG.md](CHANGELOG.md).

## Where everything is

- Local repo: `/home/akula/Projects/opencode-mobile-local`
- GitHub: <https://github.com/ZuzeTt/opencode-local> (public, branch `main`, remote `github`; `origin`
  is upstream anomalyco/opencode-mobile — do not push there)
- Latest **published** release: <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.16>
  (versionCode 16) with asset `OpenCode-Local-0.9.11-local.16-arm64.apk` (128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`). Previous release:
  `v0.9.11-local.15` (commit `f2381a4`, APK SHA-256
  `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`).
- Local APK copy (newest): `/home/akula/Projects/opencode-mobile-local/OpenCode-Local-0.9.11-local.16-arm64.apk`
  — 128,688,189 bytes, SHA-256 `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`
  (`.15` APK was 132,922,008 bytes)
- Test phone: Realme GT Neo 6 (RMX3852, Android 17/API 37, arm64-v8a), adb over Wi‑Fi (last seen
  `192.168.1.215:41389`; always re-check `adb devices -l`).
- Installed on phone: fork `ai.opencode.mobilecode.local` version `0.9.11-local.16` (targetSdk 37,
  non-debuggable, installed via `adb install -r`, data/sessions preserved) **alongside** untouched
  official `ai.opencode.mobilecode` 0.9.15.
- Repo status: `.16` changes are committed, pushed, and **released** — GitHub release
  `v0.9.11-local.16` is published (latest). Do not publish future releases without an explicit user
  request.

## Done / verified

- On-device OpenCode 2.6.7 server bundled as `libopencode_server.so` (bionic aarch64), auto-starts on
  `127.0.0.1:4096`, private HOME/workspace in app data, random Basic-auth password; foreground
  service `LocalServerService` keeps app process/server alive. Free models chat + streaming +
  `bash` + `grep` (legacy Termux `librg.so`/`libpcre2-8.so` in `.1`–`.15`; self-built `librg.so` no
  PCRE2 since `.16`) verified on phone.
- PC → phone background sync (Settings → «Синхронизация с ПК»):
  - pairs a PC via standard Resonance flow while local Home stays active (PC saved as secondary
    source, never becomes active Home), auto-sync on launch/foreground/after pairing + manual sync +
    Forget;
  - pulls textual configs, user skills (PC default location), provider credentials
    (`/api/credential`, keys updated, existing OAuth kept, external skipped), reloads local server;
  - live progress stages; parallel listing (6) / downloads (8); prunes visuals/binaries/dirs and
    caps files at 1 MiB using Content-Length/streaming abort; 120 s overall timeout; only default
    `/api/skill` (never boots arbitrary PC project locations).
  - Real PC test over OpenTunnel: 57 config files, 10 skills, 6 credentials in ~10–15 s; progress
    observed; offline local still answers; all app data/sessions preserved across every
    `adb install -r`.
- Multilingual README (en/ru/es/de/fr/zh-CN/ja) and full maintainer docs in `docs/local/`; fork rules
  prepended to root `AGENTS.md`.

## Critical rules for the next agent

1. **Preserve phone data:** only `adb install -r` with the same package/signing key. Never uninstall,
   `pm clear`, or wipe app data unless the user explicitly asks. Never ship a debuggable release.
2. **Local server is always primary;** a paired PC is only a sync source. Don't make pairing switch
   `savedServer`/Home away from the phone.
3. Build:
   ```sh
   cd /home/akula/Projects/opencode-mobile-local/android
   OC_VERSION_NAME=0.9.11-local.N OC_VERSION_CODE=N \
   ANDROID_HOME=/mnt/disk_sdb3/Android-Studio/Sdk JAVA_HOME=/usr/lib/jvm/openjdk-25 \
   ./gradlew :app:assembleRelease --console=plain -x lint
   ```
   Bump `versionCode`/name every update. Incremental compile check:
   `./gradlew :app:compileDebugKotlin --console=plain -x lint`.
4. Native payloads are gitignored and **all self-built from source** since `.16`; fetch/build with
   `scripts/fetch-native.sh` (`scripts/build-opencode-android.sh` +
   `scripts/build-selfbuilt-userland.sh`; requirements: Zig 0.17.x, NDK r28c, Rust stable with
   `aarch64-linux-android`, clang, cmake, make, perl, patch, curl, git). Do not commit `jniLibs/`,
   `OpenCode-Local-*.apk`, or `android/local.properties`. APKs go to GitHub Releases (current
   pattern: `gh release create v<version> OpenCode-Local-<version>-arm64.apk --repo
   ZuzeTt/opencode-local ...`).
5. **Future releases:** `.16` is committed, pushed, and published as release `v0.9.11-local.16`
   (latest). Do not commit/push/publish future releases without an explicit user request. The zstd
   loader remains blocked by Android 17 W^X/SELinux and is not shipped.
6. GitHub push (when allowed): `git push github main`. History is an orphan single commit (upstream
   shallow clone failed `index-pack`); don't force-push upstream.
7. Never re-add slow sync paths (arbitrary PC `/api/skill?location=...`, visuals/binaries, >1 MB
   downloads). See `PC_SYNC.md` and `TROUBLESHOOTING.md`.
8. New UI strings → add English + Russian `values-ru`; update README translations current
   build/SHA, `docs/local/CHANGELOG.md`, and docs when behavior changes.

## Latest feature: all remaining binaries self-built + LTO (`0.9.11-local.16`, published)

- All remaining CLI/runtime binaries are now built from source (only `libopencode_server.so` was
  already self-built in `.15`):
  - **static musl PIE (Zig 0.17.1)**: zstd 1.6.0, sed 4.10, gzip 1.15 (`gzip-head.patch` head→
    gzip_head), diffutils 3.12 (diff/diff3/sdiff/cmp), grep 3.12 (no PCRE2), findutils 4.11
    (find/xargs), tar 1.35, gawk 5.4.2, bzip2 1.0.8, xz 5.8.5 (+xzdec), coreutils 9.12 multicall
    (101 applets), bash 5.3 (`-std=gnu17`), jq 1.8.2 + oniguruma 6.9.10, QuickJS-NG 0.18.0
    `libqjs_cli.so` (single static-PIE; `libqjs.so` removed).
  - **NDK r28c bionic dynamic network tools/libs**: zlib 1.3.1 static, OpenSSL 4.1.1
    (`libul_libcrypto.so`, `libul_libssl.so`), pcre2 10.50 static (for wget only), libcurl 8.24.0
    (`libul_libcurl.so`), curl, wget 1.25.0 (`wget-openssl4.patch`, `wget-tmpdir.patch`), git
    2.98.0 (`libcli_git.so` + `git-remote-http` + `git-sh-i18n--envsubst`; `NO_RUST`,
    `NO_PTHREADS`, `NO_GECOS_IN_PWENT`, `SHELL_PATH=/system/bin/sh`, `SHELL=/bin/bash`,
    `git-build-shell.patch` for Makefile/shared.mak build-time shell).
  - **ripgrep 16.0.0** Rust bionic `librg.so`, no PCRE2, NEEDED only libdl/libc.
  - **TinyCC 0.9.28** (commit `0f004a0`): `libtcc_cli.so` bionic dynamic (NDK clang, ~291 K),
    self-built `libtcc1.a` + backtrace objects from host cross-TCC, `libtcc_wrap.so` from
    `scripts/tccwrap.c`. Runtime zip `assets/toolchains/tcc-runtime.zip` = Termux
    `ndk-sysroot_30_aarch64.deb` headers/CRT + self-built TinyCC internals; `TccRuntime.MARKER =
    .ready-v2` refreshes the extracted runtime. `tcc -run`, file link, shared object verified;
    `libtcc.so` removed.
- Removed legacy libs: `libpcre2-8.so`, `libtcc.so`, `libqjs.so`.
- Build scripts: new `scripts/build-selfbuilt-userland.sh` (full self-build + packaging); patches in
  `scripts/patches/{gzip-head,wget-openssl4,wget-tmpdir,git-build-shell}.patch`; manifest template
  `scripts/userland-map.txt` (135 BIN + 2 GIT + 3 LIB); `scripts/fetch-native.sh` now calls both
  `build-opencode-android.sh` and `build-selfbuilt-userland.sh`; old `scripts/fetch-userland.py` and
  `scripts/build-userland.py` deleted. Chaquopy/CPython 3.14, AndroidX and WebRTC/Jingle native libs
  remain third-party Maven artifacts (not self-built).
- Bugs fixed: earlier git segfault on Android was caused by `pw_gecos == NULL` in bionic; fixed with
  `NO_GECOS_IN_PWENT`. Static musl GNU tools had `grep`/`sed` regexes fail with `memory exhausted`
  because musl returns `NULL` from `reallocarray(NULL, 0, size)`; `scripts/build-selfbuilt-userland.sh`
  now patches gnulib `xmalloc.c` to request one byte for zero-sized allocations (glibc behavior) and
  the rebuilt tools were re-verified on the phone.
- **LTO enabled in `.16`**: `scripts/build-selfbuilt-userland.sh` passes `-flto` in `CFLAGS`/`LDFLAGS`
  for the Zig 0.17.1 static musl PIE tools; QuickJS is kept without LTO (LTO adds ~26 KB there).
  Measured saving across the static set: ~443 KB (443,136 bytes). The LTO static binaries were
  verified on the phone (`grep -E`, `sed s///`, `bash` from the APK work; server starts).
- APK `.16`: 128,688,189 bytes (`.15`: 132,922,008), SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; installed in place
  (`adb install -r`, data/sessions preserved) on Realme GT Neo 6 (Android 17). Published as release
  `v0.9.11-local.16`.
- Verified on phone `.16`: `android_c_run` C=42; shell `tcc` compiles linked executable + shared
  library (`tcc -run` works); `qjs -e 'print(42)'` → 42; bash/sed/awk/tar/xz/zstd/diff/grep/jq
  versions; gzip/bzip2/xz/zstd roundtrip + `diff`; curl HTTPS HTTP=200; wget example.com; git local
  init/commit/push/clone/log and `git ls-remote https://github.com/git/git.git HEAD`. Android 17
  W^X still blocks executing app-storage linked binaries (and the zstd loader, not shipped).
- **Status: published** as release `v0.9.11-local.16` (latest published; previous is
  `v0.9.11-local.15`).

## Feature: self-built OpenCode, lighter APK (`.15`)

- `libopencode_server.so` rebuilt from OpenCode 2.6.7 source + bionic patches using host Bun 1.4.5
  with bun-termux 1.4.5-patched as compile runtime; headless, no Rune web archive, no embedded
  ripgrep, TUI native packages stubbed (no libopentui); size 199.2 MB → 159.0 MB, APK 153 MB →
  132.9 MB. Reproduce with `scripts/build-opencode-android.sh` (cache in
  `~/.cache/opencode-local-selfbuild`); `fetch-native.sh` now self-builds by default.
- Attempted zstd loader via `memfd_create` + exec from app UID: blocked by Android 17 W^X/SELinux
  (`PermissionError: [Errno 13]`), so not shipped; stopped at self-building.
- Verified `.15` on phone in place (data preserved): server starts, chat + MCP + Python work.
- Note: remaining payloads (ripgrep/QuickJS/TinyCC/userland) were still Termux debs in `.15`; they
  were replaced by self-built binaries in `.16`.

## Feature: image attachments saved as files (`.14`)

- `LocalServerRuntime` passes `OPENCODE_FLAGS=media_blob`; OpenCode stores attached images/media in
  the deduplicated blob store and includes the read-only path in the model request. Verified by
  attaching a red test PNG: model saw the color and reported the blob path.
- APK `.14`: 159,988,940 bytes (~153 MB); installed in place; commit/release `v0.9.11-local.15`.

## Feature: runtime fixes (`.13`) — legacy Termux userland (replaced in `.16`)

- Patched Termux `/data/data/com.termux/files/usr/bin/sh` string to `/system/bin/sh` in bundled
  userland binaries (legacy `build-userland.py`, deleted in `.16`) + git upload/receive-pack
  symlinks: local git remotes and tar+gzip/xz/zstd work.
- `ToolEnvironment.kt` centralizes env for server and Python; `opencode_python.configure_env()`
  before run/pip gives subprocesses PATH/LD_LIBRARY_PATH/tcc/git/SSL vars.
- `_configure_dns()` makes dnspython use Android ConnectivityManager DNS servers
  (`OPENCODE_DNS_SERVERS`) instead of `/etc/resolv.conf`.
- freezegun works: timeout tracer uses saved `_MONOTONIC` and only line-traces user code.
- PyJWT RS256 still blocked on missing cryptography cp314 Android wheel (HS256 works).
- APK `.13`: 159,988,888 bytes (~153 MB); installed in place; commit/release `v0.9.11-local.15`.

## Feature: GNU userland + pip source-build fix (`.12`) — legacy Termux packages (self-built in `.16`)

- `android_python_pip` adds `--only-binary=:all:` by default for `install`, so pip no longer falls
  back to sdists and never crashes in Android build isolation (`app_process64` →
  `Unable to find class com/android/internal/os/ApplicationSharedMemory`). Verified `pip install
  numpy` → numpy 2.6.0rc1 cp314 android_arm64_v8a in `.pydeps`, import + `np.arange(6).reshape(2,3).sum()` = 15.
- GNU CLI userland from Termux bionic debs: bash 5.3.20, GNU coreutils 9.12 multicall (101 applets),
  sed 4.10, gawk 5.4.2, findutils, tar 1.35, xz 5.8.5, zstd 1.6.0, diffutils 3.12, jq, git 2.98.0
  (+ https helper), curl, wget, grep 3.12, gzip, bzip2. Generated by `scripts/fetch-userland.py` /
  `scripts/build-userland.py` into `libcli_*.so` + `libul_*.so` (jniLibs) and
  `assets/toolchains/userland-map.txt`; `Userland.kt` makes 135 PATH symlinks, SONAME lib links,
  git exec-path layout, cert/WGETRC/CA env, `SHELL=bin/bash`. Verified bash/coreutils/sed/awk/tar/
  xz/zstd/diff/grep/jq/git init+commit+log/curl HTTP 200/wget/gzip.
- APK `.12`: 159,985,640 bytes (~153 MB), versionCode 12; installed in place preserving data;
  commit/release `v0.9.11-local.15`.

## Feature: pip/ensurepip/setuptools + TinyCC (`.11`) — legacy Termux TinyCC (self-built in `.16`)

- Python 3.14 (Chaquopy) now bundles `pip` 26.3.1 + `setuptools` 84.2.1; added `ensurepip` shim
  (`app/src/main/python/ensurepip/`); new `android_python_pip` tool installs into
  `workspace/.pydeps` (auto-added to `sys.path` in `python_run`). Verified `install six` + import.
- TinyCC 0.9.28: Termux tcc binaries (`libtcc_cli.so`, `libtcc.so`) + NDK-built launcher
  `libtcc_wrap.so` in jniLibs; runtime zip in `assets/toolchains/tcc-runtime.zip` (gitignored,
  generated by `scripts/fetch-native.sh` from tcc + ndk-sysroot debs), unpacked to
  `filesDir/toolchains/tcc`; `tcc` symlink in `local-opencode/bin` + `PATH`; `android_c_run` runs
  C in memory (`tcc -run`). Linked ELFs in app storage can't be exec'd (Android W^X) — documented.
- APK `.11`: 146,181,712 bytes (~140 MB), versionCode 11; installed in place on phone preserving
  data; commit/release `v0.9.11-local.15`.

## Feature: hybrid scripting runtimes (`.10`) — legacy Termux QuickJS (self-built in `.16`)

- Python 3.14 via Chaquopy (JNI, in-process): `android_python_run` / `android_python_info`
  (`app/src/main/python/opencode_python.py`, `PythonRuntime.kt`).
- QuickJS-NG 0.18 as CLI runtime: `libqjs_cli.so` + `libqjs.so` in `jniLibs`, `qjs` symlink in
  `local-opencode/bin` + `PATH` (`CliRuntimes.kt`), `android_js_run` + `android_runtimes_status`.
- `abiFilters` arm64-v8a only: removes unused x86/x86_64/armeabi-v7a libs; APK `.10` is 133 MB
  (vs 135 MB `.9`) despite adding Python.
- Verified on phone `.10` (data preserved): model called `android_python_run` (CPython 3.14.8,
  printed 42), `android_js_run` (QuickJS printed 42), `android_runtimes_status` (Python JNI +
  qjs 0.18.0 in PATH), and shell command `qjs -e 'print(21+21)'` → 42.
- Build note: Chaquopy is applied in `OpenCodePlugins.kt` (not :app plugins block) so it shares
  build-logic classloader with AGP; Gradle needs `python3.14` on PATH for Chaquopy.

## Android tools (`.9`)

- In-app Kotlin MCP bridge (`AndroidMcpServer` + `AndroidTools`) exposes 25 `android_*` tools to
  the local agent, injected via `OPENCODE_CONFIG_CONTENT` (survives PC config sync):
  device_info, clipboard_get/set, notifications_list, notify, apps_list, open_url, launch_app,
  share_text, open_settings, media_control, vibrate, tts_speak/stop, torch, contacts_search,
  sms_list/send, calendar_events, location, permissions_status, ui_dump/tap/swipe/type.
- Verified on phone: free model called `android_device_info` and `android_permissions_status`.
  Runtime permissions (contacts/SMS/calendar/location) + Notification access + Accessibility service
  are not granted/enabled yet; tools return instructions or `android_open_settings` can open the
  relevant settings screen. KDE Connect excluded by user request.
- Details & extension recipe: `TOOLS_EXTENSIONS.md`.

## Likely next work

- Test/confirm permission-gated tools with the user (camera torch, notifications list, accessibility
  UI control, contacts/SMS/calendar/location) and optionally add an in-app permission setup screen.
- Future tools not yet implemented: screen capture/MediaProjection, camera photo/audio recording,
  shared-storage file manager via SAF/MediaStore, KDE excluded.
- Optional smaller items: progress bar in `AppSyncSheet`; docs translations; add more CLI runtimes
  (Node.js) or Chaquopy pip wheels (numpy/pandas) if needed; optional permission setup UI.
