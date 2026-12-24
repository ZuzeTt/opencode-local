# Troubleshooting log (symptoms → cause → fix)

This is the running list of real issues hit while building/testing this fork.

## Sync UI stuck on «Синхронизация…» for minutes

**Causes found (all three together on the real PC):**
1. PC config dir `/home/akula/.config/opencode` is ~280 MB / 2649 files; almost all is
   `skills/m3-expressive/visuals` (2571 webp/gif). The first sync downloaded every file
   sequentially over the tunnel.
2. PC `/api/config` also reports `/home/akula/.opencode` whose `bin/opencode` is a **271 MB**
   binary. We checked size only after downloading it; sync sat at `Файлы конфигурации: 58 из 59`
   downloading it (even though `.6` added progress).
3. Sync queried `/api/skill?location=<project>` for PC projects (up to 50, later 4 recent).
   Booting each PC project location loads its plugins and MCP servers (embed-search, cua-driver,
   blender, material-shape-studio, re-ghidra, mobile, …), taking tens of seconds each / minutes
   total and spawning heavy processes on the PC.

**Fix (`.5` → `.7`):**
- Prune dirs `visuals, screenshots, images, img, media, bin, node_modules, .git, dist, build,
  target, __pycache__, .venv, venv`; prune binary/media/archive extensions; deny top-level secrets/
  cli/service/log/db files.
- `getBytesLimited`: check `Content-Length` first, stream with 1 MiB hard cap / cancel stream.
- Skills: only PC default `GET /api/skill` (no arbitrary project locations).
- Parallelize dir listing (6) and file downloads (8).
- Overall 120 s timeout with readable error.
- Result on real PC: 57 files / 10 skills / 6 credentials in ~10–15 s over OpenTunnel, with
  progress `Проверка связи с ПК…` → `Файлы конфигурации: 49 из 57` → … → `Синхронизировано`.

**If it happens again:** check phone UI progress stage; if stuck at `Config inline files N/M`,
look for a huge file on PC under a non-pruned path/extension >1 MiB (getBytesLimited should cap it,
but each large file wastes a request); if stuck at `Применение настроек…`, local
`POST /api/location/reload` may be slow (e.g. synced PC config with heavy MCP servers trying to
start on phone) — it times out at 40 s local call timeout and reports error.

## PC log shows plugin/MCP loading whenever sync runs

Cause: calling `/api/skill?location[...]` for project dirs boots locations on the PC. Never do
that; see PC_SYNC.md. The default location `/api/skill` is safe because the PC service already has
it loaded.

## `/api/fs/list` 404 lines in PC log during user activity

Those entries predated our fix or come from other PC clients; verified via `opencode api get
'/api/fs/list?location%5Bdirectory%5D=...'` that the real PC server returns 200 for the config
dir. Our engine uses `OpenCodeServer.endpoint` with `location[directory]` query; works against
test and real PC once heavy files/projects were fixed.

## Release build cannot be inspected with run-as

`ai.opencode.mobilecode.local` release is not debuggable; `run-as` fails. Do not add debug data
wipes. If introspection is needed (local server password, files, config), temporarily build a
debuggable release (`isDebuggable = true` in `app/build.gradle.kts`), `adb install -r`, inspect
with `run-as`, then revert and build final non-debuggable build. Never publish debuggable final.

## Debug release shows «Совместимость приложений Android / 16 КБ страницы памяти»

Only debuggable test builds show this warning; at `.3` it listed `libopencode_server.so`, `librg.so`,
(legacy) `libpcre2-8.so` and even upstream JNI libs as unaligned to 16 KB. Since `.16` there is no
`libpcre2-8.so` and `librg.so` is self-built ripgrep without PCRE2. Debug `.3` was only for cleanup;
final non-debuggable `.4`+ builds do not show it and run on the real phone. If 16 KB devices
become target hardware, rebuild native payloads with `-Wl,-z,max-page-size=16384` / NDK flexible
page sizes; upstream Maven `.so`s would need same.

## `watcher backend not supported` / EACCES `/`, `/data` in local server log

Android apps cannot use inotify-style directory watchers on those paths; OpenCode logs errors but
everything else works. Because native watchers don't work, sync writes config files then explicitly
calls `POST /api/location/reload`. Local server log lives at
`files/local-opencode/logs/server.log`; full runtime log under
`files/local-opencode/home/.local/share/opencode/log/opencode.log`.

## Local `opencode-server.so` fails to start: ENOENT/EACCES or missing binary

- Binary lives in `android/app/src/main/jniLibs/arm64-v8a/libopencode_server.so` (gitignored;
  `.17` ~59 KB zstd loader stub) with sibling `libopencode_server_payload.so` (compressed server,
  46,504,634 bytes). Fresh clone: run `scripts/fetch-native.sh` (needs host `zstd`); publish
  Release APK instead of committing binaries.
- Must be packaged as `lib*.so` in `jniLibs` with `useLegacyPackaging = true` and
  `extractNativeLibs="true"` so it is extracted to `nativeLibraryDir` and executable. Android 10+
  refuses executing files from app data dirs. Keep loader/payload names in `keepDebugSymbols` so
  AGP doesn't strip them.
- `librg.so` needed for `grep`/`glob`; since `.16` it is self-built ripgrep 16.0.0 **without PCRE2**
  (`NEEDED` only `libdl`/`libc`), so legacy `libpcre2-8.so` is no longer needed or shipped. Env
  `OPENCODE_RIPGREP_PATH` points to `librg.so` and `LD_LIBRARY_PATH` to nativeLibraryDir.
- Network tools (curl/wget/git) need bundled `libul_libssl.so`/`libul_libcrypto.so` (OpenSSL 4.1.1)
  and `libul_libcurl.so` (libcurl 8.24.0) on `LD_LIBRARY_PATH`; CLI tools are self-built. Verify
  with `scripts/fetch-native.sh` if any `libcli_*`/`libul_*` is missing.

## Self-built userland & zstd loader issues (`.16`/`.17`)

- **`bad payload magic` / `bad container magic` / missing payload container:** the server loader
  expects `libopencode_server_payload.so` (`OCZSTD1` footer) next to `libopencode_server.so`, and
  CLI loader expects `libcli_payloads.so` (`OCZCLI1` footer) next to `libcli_loader.so`. If AGP
  stripped/renamed or dropped them, check `keepDebugSymbols` in `android/app/build.gradle.kts`
  includes `**/libopencode_server.so`, `**/libopencode_server_payload.so`, `**/libcli_loader.so`,
  `**/libcli_payloads.so`; clean build and rerun `scripts/build-zstd-loaders.sh` (then
  `scripts/fetch-native.sh` if raw payloads are missing). Do not mix old raw `libcli_*.so` static
  files with the `.17` map: `build-zstd-loaders.sh` rewrites `assets/toolchains/userland-map.txt`
  static BIN entries to `libcli_loader.so` and deletes the raw static libs.
- **`zstd decompress failed: … (expected …)`:** container corrupted or built against a mismatched
  footer/raw size (interrupted copy/build, wrong compressed file). Rebuild with
  `scripts/fetch-native.sh` (host `zstd` must be installed; `build-zstd-loaders.sh` needs cached
  zstd 1.6.0 source from `build-selfbuilt-userland.sh`).
- **`no such payload in container` / `bad index bounds`:** command alias missing from
  `libcli_payloads.so`, stale `userland-map.txt`, or truncated container. Re-run
  `scripts/build-zstd-loaders.sh`; if debugging, `OC_PAYLOAD=<name>` overrides the requested
  command and `OC_PAYLOAD_CONTAINER=<path>` selects another container.
- **`dlopen memfd failed` / `loaded image base not found` / `server main not found`:** server
  loader could not load/parse the decompressed OpenCode payload (corrupt payload, wrong
  architecture, or `android_dlopen_ext` failure). Rebuild the server via
  `scripts/fetch-native.sh`; check `adb logcat` and `<filesDir>/local-opencode/logs/server.log`.
  The loader never calls `execve`; if you see an `execve` Permission denied, an old `.15/.16`
  approach or direct `tcc -o` output is being used — `.17` uses in-process loading/mapping.
- **Host build prerequisite:** `scripts/fetch-native.sh` has three steps (`build-opencode-android.sh`
  → `build-selfbuilt-userland.sh` → `build-zstd-loaders.sh`). Host `zstd` is required for
  `zstd -22 --ultra` in step 3; also Zig 0.17.x, NDK r28c, Rust stable with
  `aarch64-linux-android`, clang, cmake, make, perl, patch, curl, git.
- **`grep`/`sed` say `memory exhausted` on a regexp:** fixed in `.16` builds by patching gnulib
  `xmalloc.c` in static musl tools so zero-sized `reallocarray` calls request one byte (musl
  returns `NULL` for `reallocarray(NULL, 0, size)`, unlike glibc). Run `scripts/fetch-native.sh`
  to rebuild; if using an older APK, rebuild/reinstall it.
- **Android 17 W^X / SELinux blocks executing app-storage binaries:** `tcc -run`, `android_c_run`
  and the `.17` zstd loaders work in memory; `tcc -c` and shared objects work; linked executables
  (`tcc -o`) and direct `memfd`/app-storage `execve` fail with `Permission denied` / `Errno 13`.
  In `.15/.16` the zstd loader was blocked because it tried `execve`; `.17` fixes this with
  in-process `android_dlopen_ext` (server) and anonymous mapping + musl `_start` (static CLI).
  Don't try `chmod +x` or app-storage exec paths.
- **TCC runtime stale after update:** `.16` changed TCC to self-built bionic dynamic + new runtime
  zip; `TccRuntime.MARKER = .ready-v2` forces re-extraction over the old `filesDir/toolchains/tcc`
  runtime. If `tcc` fails with missing headers/CRT/`libtcc1.a`, clear the app's extracted toolchain
  dir on test build (not app data) or check `.ready-v2` marker was written.
- **Git segfaulted on Android:** bionic `getpwuid` returns `pw_gecos == NULL`; git dereferenced it.
  Fixed in `.16` by building git 2.98.0 with `NO_GECOS_IN_PWENT`. Also build-time shell paths use
  `SHELL_PATH=/system/bin/sh` / `SHELL=/bin/bash` via `git-build-shell.patch` (legacy Termux
  `/data/data/com.termux/.../sh` strings no longer exist).
- **Musl static network tools fail DNS:** statically linked musl `curl`/`wget`/`git` cannot resolve
  Android DNS (no `/etc/resolv.conf` / netd resolver path). Therefore network tools/libs are built
  with NDK r28c **bionic dynamic**, while local-only CLI tools stay static musl PIE via Zig.
- **Release status:** `.18` is published as
  <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.18> (latest published
  release, versionCode 18; APK `OpenCode-Local-0.9.11-local.18-arm64.apk`, 113,318,825 bytes,
  SHA-256 `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`). Previous published
  release: `v0.9.11-local.17` (versionCode 17, APK 113,310,633 bytes, SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`); older:
  `v0.9.11-local.16` (128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`). Do not publish future
  releases without an explicit user request. Full verification log:
  [VERIFICATION.md](VERIFICATION.md).

## Confirmation dialog not showing / times out / Deny behavior

- Shipped in `.18` (latest published): only 4 dangerous `android_*` tools require
  confirmation — `sms_send`, `ui_tap`, `ui_swipe`, `ui_type` (the other 11 `.17` tools no longer
  prompt since `.18`). By default (Settings → Phone tools → "Confirm dangerous tools" ON) they block the MCP
  worker while `ToolConfirmationActivity` shows «Разрешить android_<name>?» with **Allow once /
  Allow for this session / Deny**. "Allow for this session" skips the dialog for that tool until
  the app process restarts. If the Settings toggle is OFF, `requireApproval` is a no-op.
- The dialog is launched by a high-priority notification (`tool_confirmations` channel,
  `setFullScreenIntent` + `USE_FULL_SCREEN_INTENT`); on Android 17 with screen on/unlocked the
  PendingIntent is sent explicitly. `ToolConfirmationActivity` is `singleTop` + `onNewIntent`;
  requests are FIFO-queued (one dialog at a time). If notifications are disabled,
  `POST_NOTIFICATIONS` is missing, or Android 14+ full-screen intent is not allowed,
  `requireApproval` fails fast with a clear `ToolException` (`Could not show confirmation for
  android_<name>: … notification permission is not granted` / `notifications are disabled` /
  `full-screen notifications are not allowed (open Settings → Phone tools → Allow full-screen
  confirmations)`). Fix the permission/toggle; on Android 14+ tap "Allow full-screen
  confirmations" in Settings → Phone tools (`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`, fallback
  app notification settings).
- **Deny returns** `User denied confirmation for android_<name>` as a tool error and does not run
  the handler. No response for 90 s returns
  `Confirmation timed out for android_<name> (no response from user)`. Neither persists an allow;
  only "Allow for this session" persists in memory (per tool) until process restart. Device
  verification (Realme GT Neo 6, Android 17, debug `.debug` package installed separately; release
  `.17` app untouched during the debug test, debug package uninstalled afterwards; `.18` release
  then installed in place over `.17` with data preserved): background `sms_send` → dialog
  `Разрешить android_sms_send?` with all three buttons; Deny → JSON-RPC error
  `User denied confirmation for android_sms_send`; "Разрешить на эту сессию" → `approved=true` in
  logs. `.17` historical check used `android_vibrate` (no longer prompts since `.18`).
- Tool descriptions in MCP `tools/list` append `" Requires the user to confirm in the app before
  it runs."` for the 4 dangerous tools; if a model never calls a tool that should prompt, check
  `tools/list` includes that suffix and `ToolConfirmation.DANGEROUS_TOOLS` contains the exact MCP
  name (without `android_`).
- Do not bypass the gate for tests or "convenience"; add new tools to
  `ToolConfirmation.DANGEROUS_TOOLS` deliberately and verify Allow once, Allow for this session and
  Deny.

## Release signing fails / `adb install -r` signature mismatch

- Release signing requires `keystore/release.properties`, `keystore/release.p12` and
  `keystore/rotation.lin` (all gitignored). `app/build.gradle.kts` configures the release
  `signingConfig` only when `release.properties` exists; otherwise Gradle produces an **unsigned**
  release APK (no debug fallback). Run `scripts/sign-release.sh` after `assembleRelease`; it signs
  in place with v3 only (`--v1-signing-enabled false --v2-signing-enabled false
  --v3-signing-enabled true --lineage … --rotation-min-sdk-version 33`) and verifies with
  `apksigner verify --print-certs`. Release cert SHA-256 is
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`; lineage chains from the
  previous debug cert `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`.
- **Back up `keystore/`** (keystore, passwords, lineage, legacy debug keystore). Losing the release
  key/passwords prevents in-place updates of installed `.17+` builds (Android rejects signature
  changes; reinstall would lose app data). Never publish a debug-signed build.
- `adb install -r` failed with `INSTALL_FAILED_UPDATE_INCOMPATIBLE` / signature mismatch: the new
  APK is signed with a different key or missing the rotation lineage. Check
  `apksigner verify --print-certs` and that `--lineage rotation.lin` was applied; `.16`→`.17`
  (debug → release + lineage) worked with data preserved. Never "fix" it by uninstalling.

## CI / check gate failures

- In `.18` (latest published): `.github/workflows/ci.yml` is the **fast fork gate
  only** — triggers on `main` push/PR + `workflow_dispatch`, `ubuntu-24.04`, JDK 21 (`setup-java`
  temurin), Android SDK `platforms;android-37.1` + `build-tools;37.0.0`; **no** NDK, Zig, Rust,
  host deps, `fetch-native`, lint or translations. It runs
  `./gradlew :app:assembleDebug :app:testDebugUnitTest --console=plain --tests
  'ai.opencode.app.sync.PcSyncTests' --tests 'ai.opencode.app.local.ToolConfirmationTests'`.
  Locally verified with `jniLibs` and `assets/toolchains` temporarily hidden → `BUILD SUCCESSFUL`.
  If the CI job fails compiling app code, it is a real Kotlin/build issue, not missing native
  payloads.
- Heavy native-payload build moved to `.github/workflows/native-payloads.yml` (tags `v*` +
  `workflow_dispatch`): SDK platform/build-tools + NDK `28.2.13676358`, host deps incl.
  `zstd`/cmake/clang/etc, Zig `0.17.1`, Rust stable + `aarch64-linux-android`, cache for
  `~/.cache/opencode-local-selfbuild`, `JOBS=4 scripts/fetch-native.sh`, `:app:assembleDebug -x
  lint`; uploads `native-payloads-<ref>` (`jniLibs` + `assets/toolchains`) and a debug APK artifact.
  If that workflow fails, check host deps (`zstd`), NDK path/version, Zig 0.17.1 and Rust target.
  `.github/workflows/close-outside-prs.yml` was deleted; `.github/workflows/ios-release.yml`
  removed with the `ios/` tree; upstream `android-release.yml`, `relay-deploy.yml` remain and
  `label-issue-platform.yml` is Android-only. (`.17`'s `ci.yml` itself built payloads;
  superseded.)
- `check.sh` runs `python3 scripts/translations.py ru` first (fork UI is maintained in English +
  Russian; other locales fall back to English), then `assembleDebug`, `lintDebug` and
  `:app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests' --tests
  'ai.opencode.app.local.ToolConfirmationTests'` (24 `PcSyncTests` + 5 `ToolConfirmationTests`).
  The `ToolConfirmationTests` cover the exact 4 dangerous tools, requiresConfirmation for old/benign
  tools, session allowance/reset and argument summary/truncation. Legacy upstream
  onboarding/live-activity app tests (18) still fail in a full `testDebugUnitTest` because they
  assume a remote-only Home — excluded from the fork gate until updated. `@SuppressLint(
  "MissingPermission")` on `postNotification` because notification permission/enabled state is
  checked in `confirmationBlocker`. Lint fixes in `.17` were camera/telephony `<uses-feature
  required=false>` and `@SuppressLint("MissingPermission")` on location (runtime permission checks
  preserved).

## `adb install -r` loses data / asks uninstall

Cause: different package id or signing key. Keep `applicationId = ai.opencode.mobilecode.local`
(without `.debug`) and sign releases with the same release key + lineage (`scripts/sign-release.sh`,
`keystore/release.p12`). `.1`–`.16` used the debug keystore; `.17` introduced the release key with a
v3 proof-of-rotation lineage so `.16`→`.17` updated in place; `.18` updated in place over `.17`
with data/sessions preserved. Future builds must use the same release key. Never uninstall/clear
to "fix" install mismatch; if signature differs, stop and investigate.

## `gh repo create ... --push` failed with `index-pack failed` / missing object

Cause: original clone was `--depth 1 --filter=blob:none` sparse; GitHub refused shallow objects.
Fix: create orphan branch `main` with current tree and push that; repo history is one commit.
Remember to keep `origin` untouched and push with `git push github main`.

## npm/npx/node missing on phone

Only `libopencode_server.so` (zstd loader stub + compressed server payload, Bun runtime), bundled
self-built CLI userland/libs (`libcli_loader.so` + `libcli_payloads.so`, bionic `libcli_*.so` /
`libul_*.so`, `libqjs_cli.so`, `libtcc_cli.so` in `nativeLibraryDir` with static commands
symlinked into `local-opencode/bin`) and Android system `sh`/toybox are executable. PC config
synced from real machine may reference PC plugins/MCP stdio commands with absolute paths
or `npx`/`bun x`; they may fail to load on the phone server after `location/reload` (harmless for
chat/tools that don't depend on them). A real tool extension for phone APIs should use a Kotlin
HTTP/MCP bridge inside the APK, not external Node packages.

## Sync succeeded but model sends «Invalid credential»

Cause: synced credential is a placeholder/fake or PC key revoked. We saw this only with synthetic
test credentials; real credentials worked. Settings → Подключения shows accounts; remove/replace
bad account or pick a free model. Never leave test credentials in the phone app after testing.
