# Handoff — OpenCode Local fork (2026‑12‑24)

Read first: [README.md](README.md), then [ARCHITECTURE.md](ARCHITECTURE.md), [PC_SYNC.md](PC_SYNC.md),
[BUILD_TEST.md](BUILD_TEST.md), [TROUBLESHOOTING.md](TROUBLESHOOTING.md),
[TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md), [CHANGELOG.md](CHANGELOG.md).

## Where everything is

- Local repo: `/home/akula/Projects/opencode-mobile-local`
- GitHub: <https://github.com/ZuzeTt/opencode-local> (public, branch `main`, remote `github`; `origin`
  is upstream anomalyco/opencode-mobile — do not push there)
- Latest **published** release: <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.18>
  (versionCode 18) with asset `OpenCode-Local-0.9.11-local.18-arm64.apk` (113,318,825 bytes, SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`). Previous published release:
  `v0.9.11-local.17` (versionCode 17, APK 113,310,633 bytes, SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`); older:
  `v0.9.11-local.16` (versionCode 16, APK 128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`);
  `v0.9.11-local.15` (commit `f2381a4`, APK SHA-256
  `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`).
- Local APK copy (newest): `/home/akula/Projects/opencode-mobile-local/OpenCode-Local-0.9.11-local.18-arm64.apk`
  — 113,318,825 bytes, SHA-256 `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`
  (`.17` APK was 113,310,633 bytes; `.16` 128,688,189 bytes; `.15` 132,922,008 bytes).
- Test phone: Realme GT Neo 6 (RMX3852, Android 17/API 37, arm64-v8a), adb over Wi‑Fi (last seen
  `192.168.1.215:41389`; always re-check `adb devices -l`).
- Installed on phone: fork `ai.opencode.mobilecode.local` version `0.9.11-local.18` (versionCode
  18, targetSdk 37, non-debuggable, installed via `adb install -r` over `.17`, data/sessions
  preserved, app + local server running; no uninstall/clear) **alongside** untouched official
  `ai.opencode.mobilecode` 0.9.15.
- Release signing materials (gitignored): `/home/akula/Projects/opencode-mobile-local/keystore/`
  (`release.p12`, `release.properties`, `rotation.lin`, `debug-legacy.keystore`) — must be backed
  up; see [BUILD_TEST.md](BUILD_TEST.md).
- Repo status: `.18` is committed, pushed, and **released** — GitHub release `v0.9.11-local.18` is
  published (latest; previous `v0.9.11-local.17`). `.18` includes the confirmation gate
  narrowing/UX/launch fixes, `ToolConfirmationTests`, fast `ci.yml` + new `native-payloads.yml`,
  removed `close-outside-prs.yml`, and Android-only cleanup (`ios/` tree +
  `ios-release.yml` removed). Do not commit/push/publish future releases without an explicit user
  request.

## Done / verified

- On-device OpenCode 2.6.7 server bundled as zstd-compressed payload (`.17`: raw 158,992,648 bytes
  in 46,504,634-byte `libopencode_server_payload.so` loaded in-process by the ~59 KB
  `libopencode_server.so` stub via `memfd` + `android_dlopen_ext`; legacy direct `.so` in
  `.1`–`.16`), auto-starts on `127.0.0.1:4096`, private HOME/workspace in app data, random
  Basic-auth password; foreground service `LocalServerService` keeps app process/server alive.
  Free models chat + streaming + `bash` + `grep` verified on phone (self-built ripgrep since `.16`,
  no PCRE2).
- PC → phone background sync (Settings → «Синхронизация с ПК»):
  - pairs a PC via standard Resonance flow while local Home stays active (PC saved as secondary
    source, never becomes active Home), auto-sync on launch/foreground/after pairing + manual sync +
    Forget;
  - pulls textual configs, user skills (PC default location), provider credentials
    (`/api/credential`, keys updated, existing OAuth kept, external skipped), reloads local server;
  - live progress stages; parallel listing (6) / downloads (8); prunes visuals/binaries/dirs and
    caps files at 1 MiB using Content-Length/streaming abort; 120 s overall timeout; only default
    `/api/skill` (never boots arbitrary PC project locations);
  - `PcSync` refactored in `.17` with pure credential planning helpers and 24 unit tests
    (`PcSyncTests`), included in `android/scripts/check.sh` and CI.
  - Real PC test over OpenTunnel: 57 config files, 10 skills, 6 credentials in ~10–15 s; progress
    observed; offline local still answers; all app data/sessions preserved across every
    `adb install -r`.
- Release signing (`.17` onward, including `.18`): dedicated release key (`keystore/release.p12`,
  cert SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`) + v3
  proof-of-rotation lineage from old debug cert
  (`523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`); `scripts/sign-release.sh`
  signs Gradle's release APK (v3 only, `--rotation-min-sdk-version 33`); `adb install -r` from
  debug-signed `.16` to release-key-signed `.17` and from `.17` to `.18` verified with data
  preserved.
- Confirmation gate (shipped in `.18`): `DANGEROUS_TOOLS` is exactly
  `sms_send`, `ui_tap`, `ui_swipe`, `ui_type` (the other 11 `.17` tools run without confirmation).
  Dialog has Allow once / Allow for this session / Deny; session allowance is in-memory per tool
  until process restart. Settings → Phone tools → "Confirm dangerous tools" (default ON; OFF makes
  `requireApproval` a no-op) + Android 14+ "Allow full-screen confirmations" helper. Launch uses a
  high-priority `tool_confirmations` notification (`FGSI`, tag `tool_confirmation` id 4100, 90 s
  timeout) + explicit PendingIntent when screen on/unlocked; singleTop activity with `onNewIntent`;
  FIFO queue, one dialog at a time. Deny → `User denied confirmation for android_<name>`; timeout →
  `Confirmation timed out for android_<name> (no response from user)`; fail-fast `ToolException`
  if notifications/permission/full-screen unavailable. Device verification on Realme GT Neo 6
  (Android 17, debug `.debug` package installed separately; release `.17` data untouched during
  test, debug package uninstalled afterwards; `.18` release installed in place over `.17` with
  data/sessions preserved): app on Home, MCP `sms_send` while backgrounded → `Разрешить
  android_sms_send?` with three buttons; Deny returned JSON-RPC error `User denied confirmation
  for android_sms_send`; "Разрешить на эту сессию" resolved `approved=true` in logs. `.17`
  historical behavior (15 tools, Allow once / Deny) is superseded by `.18`.
- Self-built GNU CLI userland (`.12`, self-built since `.16`, zstd-compressed in `.17`):
  bash/coreutils/sed/gawk/findutils/tar/xz/zstd/diffutils/grep/gzip/bzip2/jq/QuickJS + bionic
  curl/wget/git/ripgrep/TinyCC; static musl tools (18 payloads, 129 aliases) compressed in
  `libcli_payloads.so` (3,519,851 bytes) and started in-process by `libcli_loader.so`; verified in
  `.17` release app: server starts, `grep -E`, `sed s///`, `qjs`, `git --version`, `tar --version`.
- README is English + Russian only (`README.md`, `README.ru.md`; other translations removed in
  `.17`, updated to `.18` in `.18`). The fork is Android-only since `.18`: entire upstream `ios/`
  tree (2139 files, ~43 MB) and `.github/workflows/ios-release.yml` removed; issue templates and
  `label-issue-platform.yml` Android-only. Full maintainer docs in `docs/local/` incl.
  [VERIFICATION.md](VERIFICATION.md), `CHANGELOG.md`, `licenses/`; GPL/LGPL notices in root
  `THIRD_PARTY_NOTICES.md`; fork rules in root `AGENTS.md`.

## Critical rules for the next agent

1. **Preserve phone data:** only `adb install -r` with the same package and signing key. Releases
   since `.17` are signed with the dedicated release key (`keystore/release.p12`) + v3 rotation
   lineage (`keystore/rotation.lin`); `.16` was debug-key-signed. Back up `keystore/` (key,
   passwords, lineage) — losing it breaks future in-place updates. Never uninstall, `pm clear`, or
   wipe app data unless the user explicitly asks. Never ship a debuggable release. Never fall back
   to the debug keystore for release builds.
2. **Local server is always primary;** a paired PC is only a sync source. Don't make pairing switch
   `savedServer`/Home away from the phone.
3. Build (`.18`; bump `versionCode`/name every update):
   ```sh
   cd /home/akula/Projects/opencode-mobile-local/android
   OC_VERSION_NAME=0.9.11-local.18 OC_VERSION_CODE=18 \
   ANDROID_HOME=/mnt/disk_sdb3/Android-Studio/Sdk JAVA_HOME=/usr/lib/jvm/openjdk-25 \
   ./gradlew :app:assembleRelease --console=plain -x lint
   ../scripts/sign-release.sh   # release key + v3 rotation lineage
   ```
   `scripts/sign-release.sh` signs `app-release.apk` in place by default (release key, v3 only,
   `--rotation-min-sdk-version 33`). Gradle leaves release unsigned
   when `keystore/release.properties` is absent. Incremental compile check:
   `./gradlew :app:compileDebugKotlin --console=plain -x lint`.
4. Native payloads are gitignored and **all self-built from source** since `.16`; `.17` compresses
   them with zstd loaders. Fetch/build with `scripts/fetch-native.sh` (three steps:
   `scripts/build-opencode-android.sh` → `scripts/build-selfbuilt-userland.sh` →
   `scripts/build-zstd-loaders.sh`; requirements: Zig 0.17.x, NDK r28c, Rust stable with
   `aarch64-linux-android`, clang, cmake, make, perl, patch, curl, git, host `zstd`). Do not commit
   `jniLibs/`, `assets/toolchains/tcc-runtime.zip`, `OpenCode-Local-*.apk`, `keystore/`, or
   `android/local.properties`. APKs go to GitHub Releases (pattern:
   `gh release create v<version> OpenCode-Local-<version>-arm64.apk --repo ZuzeTt/opencode-local ...`).
5. **Future releases:** `.18` is committed, pushed, and published as release `v0.9.11-local.18`
   (latest; previous `v0.9.11-local.17`). Do not commit/push/publish future releases without an
   explicit user request.
6. GitHub push (when allowed): `git push github main`. History is an orphan single commit (upstream
   shallow clone failed `index-pack`); don't force-push upstream.
7. Never re-add slow sync paths (arbitrary PC `/api/skill?location=...`, visuals/binaries, >1 MB
   downloads). See `PC_SYNC.md` and `TROUBLESHOOTING.md`.
8. New UI strings → add English + Russian `values-ru`; update `README.md`/`README.ru.md` current
   build/SHA, `docs/local/CHANGELOG.md`, `docs/local/VERIFICATION.md`, and docs when behavior
   changes. Run `android/scripts/check.sh` (translations + assembleDebug/lintDebug + `PcSyncTests`
   + `ToolConfirmationTests`; legacy upstream app tests excluded). Keep CI
   `.github/workflows/ci.yml` (fast fork gate) + `native-payloads.yml` (tags `v*`/dispatch; heavy
   native build) and license notices (`THIRD_PARTY_NOTICES.md`, `docs/local/licenses/`) current.
9. **Never bypass the confirmation gate:** the 4 dangerous `android_*` tools (`sms_send`,
   `ui_tap`, `ui_swipe`, `ui_type`) must go through `ToolConfirmation` (Allow once / Allow for this
   session / Deny dialog; 90 s timeout; Settings toggle ON by default). Add new tools to
   `ToolConfirmation.DANGEROUS_TOOLS` deliberately and test denial doesn't execute.

## Latest feature (`.18`, published): confirmation gate rework, fast CI, Android-only cleanup

- **Release**: `0.9.11-local.18` (versionCode 18), published as
  <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.18>; APK
  `OpenCode-Local-0.9.11-local.18-arm64.apk`, **113,318,825 bytes**, SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`; versionName
  `0.9.11-local.18`, versionCode 18, Android 13+/arm64-v8a, package
  `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.18 OC_VERSION_CODE=18 ./gradlew :app:assembleRelease -x lint` and
  signed with `scripts/sign-release.sh` (dedicated release key + v3 rotation lineage; v3 signer
  cert SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`). Installed on
  Realme GT Neo 6 (Android 17) via `adb install -r` over `.17`; versionCode=18/versionName
  `0.9.11-local.18` verified, data/sessions preserved, app + local server running (no
  uninstall/clear).
- **Confirmation gate** (`ToolConfirmation.kt` + `ToolConfirmationActivity`): `DANGEROUS_TOOLS` =
  `sms_send`, `ui_tap`, `ui_swipe`, `ui_type` only; three-button Allow once / Allow for this
  session / Deny; in-memory per-tool `allowedForSession` until process restart; Settings → Phone
  tools → "Confirm dangerous tools" (`SharedKeys.toolConfirmationEnabled`, default ON; OFF is
  no-op) + Android 14+ "Allow full-screen confirmations" (`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`,
  fallback app notification settings); `requireApproval` fails fast if notifications disabled /
  permission missing / full-screen not allowed. Launch is a high-priority `NotificationCompat`
  notification (channel `tool_confirmations`, `IMPORTANCE_HIGH`, category call, ongoing,
  `timeoutAfter` 90 s, tag `tool_confirmation` id `4100`) with `setFullScreenIntent` +
  `contentIntent` and `USE_FULL_SCREEN_INTENT`; on Android 17 when
  `PowerManager.isInteractive && !KeyguardManager.isKeyguardLocked` the same PendingIntent is sent
  explicitly. Activity is `singleTop` + `onNewIntent`; FIFO queue shows one request at a time and
  cancels notification on resolve/timeout. Device verification (Realme GT Neo 6, Android 17, debug
  `.debug` package installed separately, release `.17` data untouched during test, debug package
  uninstalled afterwards): background `sms_send` → dialog `Разрешить android_sms_send?` with all
  three buttons; Deny → JSON-RPC error `User denied confirmation for android_sms_send`; session
  allow → `approved=true` in logs.
- **Tests**: new `ToolConfirmationTests.kt` (5 tests) + 24 `PcSyncTests`; `check.sh` runs
  translations ru, `assembleDebug`, `lintDebug`, `:app:testDebugUnitTest --tests
  'ai.opencode.app.sync.PcSyncTests' --tests 'ai.opencode.app.local.ToolConfirmationTests'`; full
  plain `:app:testDebugUnitTest` still has 18 legacy upstream failures excluded from the fork gate.
  Local `check.sh` passed (`BUILD SUCCESSFUL`); `:app:compileReleaseKotlin` passed.
  `@SuppressLint("MissingPermission")` on `postNotification`.
- **CI**: `ci.yml` fast fork gate (push/PR `main`, dispatch, ubuntu-24.04, JDK 21, SDK platform
  37.1 + build-tools 37.0.0; no NDK/Zig/Rust/host deps/`fetch-native`/lint/translations;
  `:app:assembleDebug :app:testDebugUnitTest --console=plain --tests PcSyncTests --tests
  ToolConfirmationTests`; verified locally with `jniLibs` + `assets/toolchains` hidden →
  `BUILD SUCCESSFUL`). New `native-payloads.yml` (tags `v*` + dispatch) holds the old heavy
  pipeline (NDK 28.2.13676358, host deps incl zstd/cmake/clang, Zig 0.17.1, Rust stable +
  aarch64-linux-android, cache, `JOBS=4 scripts/fetch-native.sh`, `:app:assembleDebug -x lint`,
  uploads `native-payloads-<ref>` + debug APK). `close-outside-prs.yml` deleted.
- **Android-only cleanup**: entire upstream `ios/` tree removed (2139 files, ~43 MB) and
  `.github/workflows/ios-release.yml` deleted; issue templates + `label-issue-platform.yml`
  Android-only; root `AGENTS.md` refreshed (no iOS link, release signing notes, confirmation gate
  note). Upstream `android-release.yml`, `relay-deploy.yml`, `label-issue-platform.yml` remain;
  `relay/` and `packages/` remain. Root `README.md`/`README.ru.md` updated to `.18`;
  `THIRD_PARTY_NOTICES.md` unchanged.

## Previous feature (`.17`, previous published): zstd loaders, release signing, confirmation gate, tests/CI, licenses

- **Custom zstd loader** (`scripts/build-zstd-loaders.sh`, `scripts/zstd_server_loader.c`,
  `scripts/zstd_cli_loader.c`): server compressed `zstd -22 --ultra` into
  `libopencode_server_payload.so` (46,504,634-byte container, raw 158,992,648);
  `libopencode_server.so` is a ~59 KB stub that decompresses into a `memfd`, loads with
  `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)` and calls `main` found via the entry GOT
  directly (no `execve`). Static musl CLI tools (18 payloads, 129 command aliases) compressed in
  `libcli_payloads.so` (3,519,851-byte container); `libcli_loader.so` maps ELF segments in anonymous
  memory and starts musl `_start` with crafted auxv; `assets/toolchains/userland-map.txt` points
  static commands to `libcli_loader.so`. Solves the `.15/.16` blocker (memfd/app-storage `execve`
  denied by Android 17 W^X/SELinux; in-process execution allowed). `scripts/fetch-native.sh` now
  runs build-opencode → build-selfbuilt-userland → build-zstd-loaders; host `zstd` required.
  APK savings vs `.16`: −15,377,556 bytes (−11.95%; 128,688,189 → 113,310,633). Verified in release
  app on phone: server starts, `grep -E`, `sed s///`, `qjs`, `git --version`, `tar --version`.
- **Release signing**: `keystore/release.p12` PKCS12 (gitignored `keystore/`), cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`; v3 proof-of-rotation lineage
  from previous debug cert `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`;
  `scripts/sign-release.sh` + `app/build.gradle.kts` (release keystore when properties exist, else
  unsigned, no debug fallback). Verified `adb install -r` from `.16` to `.17` preserving data.
  Back up key/passwords/lineage; `.16` was debug-key-signed, `.17` first release-key-signed.
- **Confirmation gate (`.17` as shipped; superseded by `.18`)**: 15 dangerous
  tools (`clipboard_set`, `notify`, `open_url`, `launch_app`, `share_text`, `open_settings`,
  `media_control`, `vibrate`, `tts_speak`, `tts_stop`, `torch`, `sms_send`, `ui_tap`, `ui_swipe`,
  `ui_type`), two-button Allow once / Deny dialog; verified on phone with `android_vibrate`.
- **Tests/CI (`.17` as shipped; CI rewritten in `.18`)**: `PcSyncTests` 24 tests;
  `check.sh` ran translations + `assembleDebug lintDebug` + `PcSyncTests`; legacy upstream tests
  (18) excluded. `.17` `ci.yml` built native payloads (NDK 28.2.13676358, Zig 0.17.1, Rust,
  `JOBS=4 scripts/fetch-native.sh`) then ran `check.sh`; in `.18`, native payloads moved to
  `native-payloads.yml` and `ci.yml` is the fast gate without `fetch-native`. Lint fixes:
  camera/telephony `<uses-feature required=false>`, `@SuppressLint("MissingPermission")` on
  location (runtime checks kept).
- **GPL/LGPL compliance**: root `THIRD_PARTY_NOTICES.md` + `docs/local/licenses/` (GPL-2.0, GPL-3.0,
  LGPL-2.1, Apache-2.0, MIT variants, BSD/0BSD, bzip2, curl, jq, PCRE2, zlib, Unlicense) with
  source URLs, build scripts/patches, written offer, TinyCC LGPL notice, Maven third-party note;
  README Provenance links to it.
- **README trim**: human showcase only; `README.md` (English) + `README.ru.md` (Russian);
  the older other-language translations were removed; detailed verification moved to
  `docs/local/VERIFICATION.md`.
- **LTO remains from `.16`** (static musl tools except QuickJS).
- **APK `.17`**: 113,310,633 bytes (~108 MiB), SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`; versionCode 17 /
  `0.9.11-local.17`; Android 13+/arm64; installed on phone via `adb install -r` preserving data;
  server running. Published as release `v0.9.11-local.17` (previous published; superseded by
  `.18`; previous at the time `v0.9.11-local.16`).

## Previous feature: all remaining binaries self-built + LTO (`0.9.11-local.16`, older published)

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
  `v0.9.11-local.16` (older published release; superseded by `.17`/`.18`).
- Verified on phone `.16`: `android_c_run` C=42; shell `tcc` compiles linked executable + shared
  library (`tcc -run` works); `qjs -e 'print(42)'` → 42; bash/sed/awk/tar/xz/zstd/diff/grep/jq
  versions; gzip/bzip2/xz/zstd roundtrip + `diff`; curl HTTPS HTTP=200; wget example.com; git local
  init/commit/push/clone/log and `git ls-remote https://github.com/git/git.git HEAD`. Android 17
  W^X still blocked executing linked binaries in app storage and the execve-based zstd loader in
  `.16`; fixed in `.17` with in-process loading.
- **Status: published** as release `v0.9.11-local.16` (older published release; superseded by
  `.17`/`.18`).

## Feature: self-built OpenCode, lighter APK (`.15`)

- `libopencode_server.so` rebuilt from OpenCode 2.6.7 source + bionic patches using host Bun 1.4.5
  with bun-termux 1.4.5-patched as compile runtime; headless, no Rune web archive, no embedded
  ripgrep, TUI native packages stubbed (no libopentui); size 199.2 MB → 159.0 MB, APK 153 MB →
  132.9 MB. Reproduce with `scripts/build-opencode-android.sh` (cache in
  `~/.cache/opencode-local-selfbuild`); `fetch-native.sh` now self-builds by default.
- Attempted zstd loader via `memfd_create` + exec from app UID: blocked by Android 17 W^X/SELinux
  (`PermissionError: [Errno 13]`), so not shipped in `.15`; solved in `.17` with in-process
  loading (`android_dlopen_ext` + memory-mapped musl payloads).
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

## Feature: GNU userland + pip source-build workaround (`.12`) — legacy Termux packages (self-built in `.16`; superseded by real source builds in `.7`)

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

- In-app Kotlin MCP bridge (`AndroidMcpServer` + `AndroidTools`) exposed 25 `android_*` tools at
  `.9` (31 since `.10` python tools), injected via `OPENCODE_CONFIG_CONTENT` (survives PC config
  sync):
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
  Remember only the 4 dangerous tools (`sms_send`, `ui_tap`, `ui_swipe`, `ui_type`) require the
  in-app Allow once / Allow for this session / Deny dialog since `.18` (Settings toggle ON by
  default).
- Future tools not yet implemented: screen capture/MediaProjection, camera photo/audio recording,
  shared-storage file manager via SAF/MediaStore, KDE excluded. Any new tool that should prompt
  must be added to `ToolConfirmation.DANGEROUS_TOOLS` and covered by tests.
- Optional smaller items: progress bar in `AppSyncSheet`; add more CLI runtimes (Node.js) or
  Chaquopy pip wheels (numpy/pandas) if needed; optional permission setup UI; extend unit test
  coverage (e.g. loader behavior); verify CI on a remote run if not yet seen.
- Keep release signing keystore backed up; all future releases must be signed with
  `keystore/release.p12` + lineage (`scripts/sign-release.sh`) and published only on explicit user
  request.
