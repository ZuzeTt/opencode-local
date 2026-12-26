# Build, install & test (local fork)

## Environment on the build machine

- Repo: `/home/akula/Projects/opencode-mobile-local` (git remote `github` →
  `git@github.com:ZuzeTt/opencode-local.git`, branch `main`; `origin` still points to upstream
  `anomalyco/opencode-mobile` but the local clone is shallow/filtered — do not push upstream).
- Android SDK: `/mnt/disk_sdb3/Android-Studio/Sdk` (platforms 37.0/37.1, build-tools 37.0.0, NDK
  28/30 present). `android/local.properties` contains `sdk.dir=/mnt/disk_sdb3/Android-Studio/Sdk`.
- Java: runs with `JAVA_HOME=/usr/lib/jvm/openjdk-25` (Gradle wrapper 9.8.2); `build-logic` uses
  `jvmToolchain(21)` and auto-detects JDK 21 at `~/.jdks/jbr-21.0.11`. If toolchain resolution fails,
  pass `-Porg.gradle.java.installations.paths=/home/akula/.jdks/jbr-21.0.11` or point `JAVA_HOME` at a
  JDK 21.
- Gradle user home is `/mnt/disk_sdb3/Cache/.gradle`; first build downloads dependencies (slow
  network) and takes several minutes; incremental builds ~1–3 min (R8 minify dominates).
- Host build tools for native payloads: Zig 0.17.x, Android NDK r28c
  (`28.2.13676358`), Rust stable with `aarch64-linux-android`, clang/cmake/make, perl, patch,
  curl, git, and **host `zstd`** (used by `build-zstd-loaders.sh` for `zstd -22 --ultra`).
- Connected test phone: Realme GT Neo 6 (RMX3852, Android 17/API 37, arm64-v8a), adb Wi‑Fi device
  (e.g. `192.168.1.215:41389`; check `adb devices -l`; `waydroid` is not used for this phone).
  Official app `ai.opencode.mobilecode` (0.9.15) is also installed and must stay untouched.

## Fetch / self-build native payloads (gitignored)

```sh
scripts/fetch-native.sh
```

It calls the build steps in order (all local native payloads are self-built except
Chaquopy/AndroidX Maven artifacts); `scripts/build-python-headers.sh` (step 7) also downloads
CPython 3.14.8 and needs host `python3.14` + NDK r28c API24 clang to produce
`assets/toolchains/python-include.zip` for pip source builds:

1. `scripts/build-opencode-android.sh` builds the raw `libopencode_server.so` — **self-built** from
   upstream OpenCode 2.6.7 + `bd-loser/opencode-bionic` patches (headless: `--skip-web-ui`,
   `--skip-ripgrep`, TUI native stub; bionic bun-termux runtime). Result 158,992,648 bytes
   (158.99 MB) vs old ~199 MB prebuilt. Caches host Bun, bun-termux runtime, sources and a 2.4 GB
   `node_modules` under `~/.cache/opencode-local-selfbuild/`; first build 5–10 min.
   `OPENCODE_PREBUILT=1 scripts/fetch-native.sh` still fetches the old prebuilt bd-loser deb
   (SHA-256 `e803f8a0a9ab1359a8cebf047eddb2508425bff4419eabfb4f579dcea8f89dbb`) as a fallback.
2. `scripts/build-selfbuilt-userland.sh` builds **every remaining CLI/runtime binary from source**
   and packs/copies them into `jniLibs/arm64-v8a/`, `assets/toolchains/userland-map.txt` (template
   `scripts/userland-map.txt`: 135 BIN + 2 GIT + 3 LIB) and `assets/toolchains/tcc-runtime.zip`:
   - **static musl PIE (Zig 0.17.1)**: zstd 1.6.0, sed 4.10, gzip 1.15 (with `gzip-head.patch`,
     `head → gzip_head`), diffutils 3.12 (`diff`/`diff3`/`sdiff`/`cmp`), grep 3.12 (no PCRE2),
     findutils 4.11 (`find`/`xargs`), tar 1.35, gawk 5.4.2, bzip2 1.0.8, xz 5.8.5 (+`xzdec`),
     coreutils 9.12 multicall (101 applets), bash 5.3 (`-std=gnu17`), jq 1.8.2 + oniguruma 6.9.10,
     QuickJS-NG 0.18.0 `libqjs_cli.so` (single static-PIE; old `libqjs.so` removed).
     Since `.16` the static musl tools are compiled with LTO (`-flto` in `CFLAGS`/`LDFLAGS` in
     `scripts/build-selfbuilt-userland.sh`), except QuickJS which is kept without LTO (LTO makes it
     ~26 KB larger). Measured saving across the static set: ~443 KB (443,136 bytes).
   - **NDK r28c bionic dynamic network tools/libs**: zlib 1.3.1 static, OpenSSL 4.1.1
     (`libul_libcrypto.so`, `libul_libssl.so`), pcre2 10.50 static (only for wget), libcurl 8.24.0
     (`libul_libcurl.so`), `curl`, `wget` 1.25.0 (with `wget-openssl4.patch`, `wget-tmpdir.patch`),
     git 2.98.0 (`libcli_git.so` + `git-remote-http` + `git-sh-i18n--envsubst`; `NO_RUST`,
     `NO_PTHREADS`, `NO_GECOS_IN_PWENT`, `SHELL_PATH=/system/bin/sh`, `SHELL=/bin/bash`, and
     `git-build-shell.patch` for `Makefile`/`shared.mak` build-time shell).
   - **ripgrep 16.0.0** Rust bionic `librg.so`, no PCRE2, `NEEDED` only `libdl`/`libc`.
   - **TinyCC 0.9.28** (commit `0f004a0`): `libtcc_cli.so` bionic dynamic (NDK clang, ~291 K),
     self-built `libtcc1.a` + backtrace objects from host cross-TCC, `libtcc_wrap.so` from
     `scripts/tccwrap.c`. `assets/toolchains/tcc-runtime.zip` = Termux
     `ndk-sysroot_30_aarch64.deb` C headers/CRT + self-built TinyCC internals;
     `TccRuntime.MARKER = .ready-v2` forces re-extraction to refresh the runtime.
   - Static musl packages also get a build-time `xmalloc.c` compatibility patch for zero-sized
     `reallocarray` calls (musl returns `NULL` where glibc returns non-NULL), fixing GNU
     `grep`/`sed` regexes (`memory exhausted`).
   - No Termux packages are used for CLI/ripgrep/qjs/tcc anymore. Removed: `libpcre2-8.so`,
     `libtcc.so`, `libqjs.so`. Old `scripts/fetch-userland.py` and `scripts/build-userland.py` are
     deleted (legacy, replaced by `scripts/build-selfbuilt-userland.sh` in `.16`).
3. `scripts/build-zstd-loaders.sh` (new in `.17`) builds the tiny zstd loader stubs and compressed
   payload containers using the zstd 1.6.0 decoder amalgamation (`build/single_file_libs/combine.py`
   in the cached zstd source) + the host `zstd` CLI:
   - `scripts/zstd_server_loader.c` → `libopencode_server.so` (~59 KB stub). It reads
     `libopencode_server_payload.so`, validates the `OCZSTD1` footer, creates a `memfd`, decompresses
     the server with `ZSTD_decompress`, loads it with
     `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`, locates the loaded image base, finds
     `main` via the entry GOT (`ADRP`+`LDR`) and calls it directly with `(argc, argv, envp)` — no
     `execve`. `libopencode_server_payload.so` is a dummy ELF prefix + `zstd -22 --ultra` compressed
     server + 32-byte footer: **46,504,634-byte container** (raw 158,992,648 bytes).
   - `scripts/zstd_cli_loader.c` → `libcli_loader.so`. It parses `libcli_payloads.so` (`OCZCLI1`
     container: dummy ELF prefix + 18 compressed static musl PIE payloads + index of command
     aliases), decompresses the requested payload, maps its ELF segments in anonymous memory with
     proper protections and jumps to musl `_start` with a crafted auxv. The script rewrites static
     `BIN` entries in `assets/toolchains/userland-map.txt` to point at `libcli_loader.so`, packs
     all 18 static payloads + 129 command aliases into **3,519,851-byte container**
     `libcli_payloads.so`, and removes the raw `libcli_*.so` static files from `jniLibs`.
   - Why: Android 17 W^X/SELinux denies `execve` of `memfd`/app-storage binaries for targetSdk 37
     (the `.15/.16` blocker), but in-process execution is allowed (`tcc -run` already proved
     anonymous executable memory works). The APK no longer ships the raw 159 MB server or raw
     static CLI binaries, saving 15,377,556 bytes (−11.95%) vs `.16`.

Build requirements for full self-build: Zig 0.17.x, Android NDK r28c, Rust stable with
`aarch64-linux-android` target, clang, cmake, make, perl, patch, curl, git, host `zstd`.
Destination: `android/app/src/main/jniLibs/arm64-v8a/`. Other native libs (Chaquopy/CPython 3.14,
AndroidX, WebRTC/Jingle native libs) still come from Maven dependencies and are not self-built.
Python 3.14 is embedded through the Chaquopy Gradle plugin (build machine needs `python3.14` on
PATH, or configure `buildPython` in `OpenCodePlugins.kt`).

## Build

```sh
cd android
ANDROID_HOME=/mnt/disk_sdb3/Android-Studio/Sdk JAVA_HOME=/usr/lib/jvm/openjdk-25 \
  OC_VERSION_NAME=0.9.15-local.7 OC_VERSION_CODE=32 \
  ./gradlew :app:assembleRelease --console=plain -x lint
../scripts/sign-release.sh
```

Release build = R8 minified. Signing is driven by `keystore/release.properties` (gitignored
`keystore/`): when it exists `app/build.gradle.kts` configures the release `signingConfig` from the
dedicated PKCS12 keystore; when missing, Gradle leaves the release unsigned (never falls back to
the debug keystore). `scripts/sign-release.sh` then signs
`android/app/build/outputs/apk/release/app-release.apk` in place with the release key + rotation
lineage (`--v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true`, and
`--lineage keystore/rotation.lin --rotation-min-sdk-version 33` when the lineage file exists),
verifies with `apksigner verify --print-certs`, and chmods the result. Output is
`android/app/build/outputs/apk/release/app-release.apk` (`0.9.15-local.7`: 114,175,315 bytes, ~108 MiB;
`0.9.15-local.6`: 113,683,713 bytes).
Debug compile check: `./gradlew :app:compileDebugKotlin --console=plain -x lint` (~7 s incremental).

`OC_VERSION_NAME`/`OC_VERSION_CODE` are read from env in `app/build.gradle.kts`; bump
`versionCode` on every update (current 32; it stays globally monotonic even when the local
counter resets with a new upstream main version). Copy the signed release APK to repo root as
`OpenCode-Local-<version>-arm64.apk` (gitignored) and compute `sha256sum` for the README/release.
Build `0.9.15-local.7` (versionCode 32, base upstream `android/v0.9.15`) is **published** as release
`v0.9.15-local.7`; enables pip source builds (PEP 517 build isolation via standalone CLI Python,
bundled CPython 3.14.8 headers in `assets/toolchains/python-include.zip`, fixed sysconfig/compiler
environment, no forced `--only-binary=:all:`). Previous published release is `v0.9.15-local.6`.

## Downloadable toolchain packs (`.19`)

The APK ships only `libtool_loader.so` (built by `scripts/build-tool-loader.sh`, run by
`scripts/fetch-native.sh`); heavy compilers are optional packs in the separate repo
`https://github.com/ZuzeTt/opencode-local-toolchains` (release `packs-v1`, branch `main` manifest):
`scripts/build-llvm.sh` + `scripts/package-clang.sh` (ThinLTO Clang/LLVM 23.1.8 + LLD, 63,198,211
bytes, pack `23.1.8-2`) and `scripts/build-rust.sh` + `scripts/package-rust.sh` (ThinLTO Rust
1.100.1 rustc + cargo + std, 86,489,560 bytes, pack `1.100.1-3`; requires Clang, auto-installed
by the app). Publish updated packs with `gh release upload packs-v1 dist/<zip> --clobber` and bump the
pack `version` in `manifest.json`.

## Release signing (`.17` onward, including `.25`)

The fork previously shipped `.1`–`.16` signed with the local debug keystore. `.17` is the first
build signed with a dedicated release key so future releases no longer depend on the debug
keystore:

- `keystore/release.p12` — dedicated PKCS12 release key (`keyAlias=opencode-local-release`), cert
  SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`.
- `keystore/rotation.lin` — v3 proof-of-rotation lineage from the previous debug certificate
  SHA-256 `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`, signed by the
  old debug key (`keystore/debug-legacy.keystore` kept for lineage/verification).
- `keystore/release.properties` — `storeFile=release.p12`, `storePassword=…`,
  `keyAlias=opencode-local-release`, `keyPassword=…`, `lineageFile=rotation.lin`.

All of `keystore/` is gitignored and must be backed up securely: losing the release key/password
means future APKs cannot update installed builds in place (Android rejects a signature change) and
would force uninstall/data loss. `adb install -r` from `.16` (debug-key-signed) to `.17`
(release-key-signed with rotation lineage) and from `.17` to `.18` (same release key/lineage) was
verified on the phone with data/sessions preserved. `.18` v3 signer cert SHA-256 is
`54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9` (verified by
`scripts/sign-release.sh` / `apksigner verify --print-certs`).
See also `scripts/sign-release.sh`, `app/build.gradle.kts` and `TROUBLESHOOTING.md`.

## CI (`check.sh` gate)

- `.github/workflows/ci.yml` (in `.18`, latest published) is the **fast fork
  gate only**: triggers on push/PR `main` + `workflow_dispatch`; `ubuntu-24.04`, JDK 21
  (`setup-java` temurin), Android SDK platform `37.1` + `build-tools;37.0.0`; **no** NDK, Zig,
  Rust, host deps, `fetch-native`, lint or translations. Runs
  `./gradlew :app:assembleDebug :app:testDebugUnitTest --console=plain --tests
  'ai.opencode.app.sync.PcSyncTests' --tests 'ai.opencode.app.local.ToolConfirmationTests'`.
  Verified locally with `jniLibs` and `assets/toolchains` temporarily hidden →
  `BUILD SUCCESSFUL`.
- `.github/workflows/native-payloads.yml` (tags `v*` + `workflow_dispatch`) holds the heavy
  pipeline: SDK platform/build-tools + NDK `28.2.13676358`, host deps incl.
  `zstd`/cmake/clang/etc, Zig `0.17.1`, Rust stable + `aarch64-linux-android`, cache, `JOBS=4
  scripts/fetch-native.sh`, `:app:assembleDebug -x lint`, uploads `native-payloads-<ref>` artifact
  (`jniLibs` + `assets/toolchains`) and a debug APK artifact.
  `.github/workflows/close-outside-prs.yml` was deleted; `.github/workflows/ios-release.yml` was
  removed together with the entire `ios/` tree (Android-only fork since `.18`); issue templates
  and `label-issue-platform.yml` are Android-only. Remaining upstream workflows:
  `android-release.yml`, `relay-deploy.yml`, `label-issue-platform.yml` (Android-only); `relay/`
  and `packages/` remain. (`.17` shipped with the heavy build inside `ci.yml`; superseded.)
- `android/scripts/check.sh` runs `python3 scripts/translations.py ru` (fork UI maintained in
  English + Russian; other locales fall back to English), then `assembleDebug`, `lintDebug`, and
  `:app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests' --tests
  'ai.opencode.app.local.ToolConfirmationTests'` (24 `PcSyncTests` + 5 `ToolConfirmationTests`).
  Legacy upstream onboarding/live-activity app tests (18) are excluded because they assume a
  remote-only Home and are not updated yet. `@SuppressLint("MissingPermission")` on
  `postNotification` because notification permission/enabled state is checked in
  `confirmationBlocker`. Lint fixes in `.17`: `<uses-feature>` for camera/telephony with
  `required=false` and `@SuppressLint("MissingPermission")` on the location helper (runtime
  permission checks preserved).

## Install / update on phone — PRESERVE DATA

```sh
adb -s <device> install -r OpenCode-Local-0.9.11-local.18-arm64.apk
adb -s <device> shell dumpsys package ai.opencode.mobilecode.local | grep -E 'versionName|versionCode'
```

- **Only `install -r` (reinstall in place). Never uninstall, never `pm clear`, never wipe app data
  unless the user explicitly asks.** Existing sessions, local DB, saved PC source and synced
  configs must survive. The same package + same signing key is required: package id is
  `ai.opencode.mobilecode.local` (debug `.local.debug`). Since `.17` the release is signed with
  the release key + rotation lineage (`scripts/sign-release.sh`); `.16`→`.17` upgraded in place
  with data preserved thanks to the v3 lineage, and `.17`→`.18` upgraded in place with
  data/sessions preserved using the same release key; all future builds must be signed with the
  same release key (`keystore/release.p12`).
- After install launch:
  `adb -s <device> shell am start -n ai.opencode.mobilecode.local/ai.opencode.app.MainActivity`
- Foreground service check:
  `adb shell dumpsys activity services ai.opencode.mobilecode.local | grep isForeground`
  (expect `foregroundId=4096`, `types=0x40000000`).
- Local server check: `adb shell ps -A | grep libopencode_server` (child of app process).
- For UI automation use the `mobile` MCP tools with device id (e.g. `192.168.1.215:41389`):
  `mobile_list_elements_on_screen`, `mobile_click_on_screen_at_coordinates` (`ref` or `x,y`),
  `mobile_type_keys`, `mobile_clipboard`, `mobile_take_screenshot`/`adb exec-out screencap -p`.
  Note: `mobile_click` on stale refs or while animations run can land on the wrong item; re-list
  elements before each important tap. MCP `observe`/UI may show Russian locale labels.

## Testing checklist

1. **Local standalone (PC off / old PC server stopped):** launch app → local Home/session loads; send
   a message with a free model (e.g. DeepSeek V4.1 Flash 1214 Free / Big Pickle) → reply streams;
   `bash` + `grep` tools work in private workspace (we tested creating `note.txt` and grep finding
   `local-ok`). Foreground service running.
2. **Data preservation:** before a test update, have an existing session/message; after
   `install -r` + launch verify same session title/history still visible and local server DB
   password/data persisted in app private storage.
3. **Sync UI (debug/logging):** Settings → Синхронизация с ПК; check source card, counts,
   progress stages, last sync time, error when offline; «Забыть» removes the PC source only.
4. **Sync pairing (real PC):** on PC run `opencode pair --remote` (or `opencode pair` same Wi‑Fi);
   in app «Подключить ПК» → «Добавить сервер вручную» → «Вставить» (set clipboard via
   `mobile_clipboard` to `http://<pc-ip>:<port>/auth/connect/<code>` or the OpenTunnel link printed
   by CLI; QR works too) → «Подключиться». Local Home must stay active; sync sheet opens and
   progress runs to `Синхронизировано: файлов …, навыков …, подключений …`.
5. **Auto-sync parallel on cold start:** with PC reachable, `am force-stop ai.opencode.mobilecode.local`
   then `am start ...`; local Home loads without waiting for PC; sync updates in background; add a
   new file on PC (e.g. `commands/sync-test2.md`) and verify it appears after relaunch.
6. **Offline local:** stop PC server (or disconnect), relaunch app; local Home + existing session
   still works and replies to messages; sync card shows `Ошибка синхронизации: ПК не отвечает…`.
   Then tap «Синхронизировать» when PC is back to retry.
7. **Diagnostics without debuggable release:** release build is not `run-as`-able. Ways to inspect:
   - Temporarily set `isDebuggable = true` on release (we did for `.3` cleanup/testing), install -r,
     `run-as ai.opencode.mobilecode.local cat shared_prefs/local_opencode_server.xml` to get local
     Basic-auth password, `adb forward tcp:14099 tcp:4096`,
     `curl -u opencode:<pw> http://127.0.0.1:14099/api/...` (`/api/session`, `/api/config`,
     `/api/skill`, `/api/agent`, `/api/command`, `/api/credential`, `/api/provider`, `/api/info`).
     Remember to revert `isDebuggable` and ship final non-debuggable build.
   - PC side: `/home/akula/.local/share/opencode/log/opencode.log` shows request statuses and
     plugin/MCP boot logs; but response logging is partial. `opencode api get '/api/fs/list?...'`
     uses the real PC server through its service discovery.
    - `adb logcat -d | grep -iE 'PcSync|OpenCode'` may show little/none for release R8; rely on UI
      state + server APIs.
8. **Self-built userland + zstd loaders (`.16`–`.17`, verified on Realme GT Neo 6, Android 17, data
   preserved):** `android_c_run` prints `C=42`; shell `tcc` compiles linked executable + shared
   library (`tcc -run` works too); `qjs -e 'print(42)'` → `42`; versions of
   bash/sed/awk/tar/xz/zstd/diff/grep/jq print; gzip/bzip2/xz/zstd round-trip and `diff` work;
   `curl` HTTPS → `HTTP=200`; `wget example.com`; `git` local init/commit/push/clone/log and
   `git ls-remote https://github.com/git/git.git HEAD` work. Android 17 W^X still blocks executing
   linked binaries in app storage — use `tcc -run`/`-c`/shared objects or `android_c_run`.
   Since `.17`, the server starts through the zstd loader stub (`libopencode_server.so` +
   `libopencode_server_payload.so`) and CLI commands run through `libcli_loader.so` +
   `libcli_payloads.so`; verified in the release app: server running, `grep -E`, `sed s///`, `qjs`,
   `git --version`, `tar --version`. `.16` LTO static musl binaries (everything except QuickJS) were
   verified in `.16` (`grep -E`, `sed s///`, `bash` from APK).
9. **Confirmation gate (`.18`, latest published, verified on phone):** only the 4 dangerous
   tools (`sms_send`, `ui_tap`, `ui_swipe`, `ui_type`) prompt by default; the in-app dialog has
   Allow once / Allow for this session / Deny (session allowance is in-memory per tool until
   process restart). Settings → Phone tools → "Confirm dangerous tools" (default ON; OFF runs
   without prompting) and Android 14+ "Allow full-screen confirmations" when
   `canUseFullScreenIntent()` is false. Deny returns `User denied confirmation for android_<name>`
   without executing; 90 s timeout returns `Confirmation timed out for android_<name> (no response
   from user)`; missing notification permission/disabled notifications/full-screen not allowed
   fails fast with a clear `ToolException`. Device verification (Realme GT Neo 6, Android 17,
   debug build `ai.opencode.mobilecode.local.debug` installed separately; release `.17` app/data
   untouched during the debug test, debug package uninstalled afterwards; `.18` release installed
   in place over `.17`): app on Home, background MCP `sms_send` → dialog
   `Разрешить android_sms_send?` with all three buttons; Deny → JSON-RPC error
   `User denied confirmation for android_sms_send`; "Разрешить на эту сессию" → `approved=true` in
   logs. `.17`'s 15-tool Allow once / Deny behavior and `android_vibrate` check are historical. See
   [TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md) and [VERIFICATION.md](VERIFICATION.md).

## GitHub publishing

- Repo: `https://github.com/ZuzeTt/opencode-local` (public, default branch `main`). `gh auth status`
  is logged in as `ZuzeTt` (repo + workflow scopes). Remote `github` push URL is SSH
  `git@github.com:ZuzeTt/opencode-local.git`.
- **Do not push the original shallow/filtered history**: initial `git push` from the shallow clone
  failed with `remote: fatal: did not receive expected object … index-pack failed`. Fix used:
  `git checkout --orphan main && git add -A && git commit ... && git push -u github main`; branch
  `main` is an orphan single-commit history (README credits upstream). Keep using `git push github main`.
- **Do not commit** `android/app/src/main/jniLibs/`, `OpenCode-Local-*.apk`, `android/local.properties`
  (ignored in `.gitignore`); GitHub rejects files >100 MB. Publish the APK as a GitHub Release asset:
  ```sh
  gh release create v<version> OpenCode-Local-<version>-arm64.apk \
    --repo ZuzeTt/opencode-local --title "OpenCode Local <version> (arm64)" --notes "…"
  ```
  Release URL pattern: `https://github.com/ZuzeTt/opencode-local/releases/tag/v<version>`.
  **Status (2026‑12‑26):** latest published release is
  `v0.9.15-local.7` (<https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.7>,
  versionCode 32, APK `OpenCode-Local-0.9.15-local.7-arm64.apk`, 114,175,315 bytes, SHA-256
  `8187688f15f2b07ad0337cabe0d77abf1b37351ba318dffa96dbe8c79af5d6ed`).
  Previous published release: `v0.9.15-local.6` (versionCode 31, APK
  `OpenCode-Local-0.9.15-local.6-arm64.apk`, 113,683,713 bytes, SHA-256
  `e488992dfcbff3eda72258d5a0766ba73ac78e643635446a4c794845a58fa0ec`); `v0.9.15-local.5` is older.
  Do not publish future releases until the user explicitly asks.
- README files live at root in English and Russian only: `README.md` (English + language switcher
  to Russian), `README.ru.md`. The older non-English/Russian translations were removed in `.17`;
  both were updated to `.25`. Since `.18` the fork is Android-only: the entire upstream `ios/`
  tree (2139 files, ~43 MB) and `.github/workflows/ios-release.yml` were removed; issue templates
  and `label-issue-platform.yml` are Android-only.
  Detailed verification evidence lives in [VERIFICATION.md](VERIFICATION.md); license/third-party
  notices live in [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) + [`licenses/`](licenses/)
  (added in `.17`: GPL/LGPL texts, corresponding source URLs, build scripts/patches, written offer,
  TinyCC LGPL notice, Maven third-party note).
- When changing UI strings in `app/src/main/res/values/strings.xml` add Russian in `values-ru`;
  after features update `README.md`/`README.ru.md` current build/SHA and
  `docs/local/CHANGELOG.md` / `docs/local/VERIFICATION.md`.

## Debug build notes

- Debug variant (`:app:assembleDebug`, application id suffix `.debug`, label `OpenCode Local Dev`)
  can be installed alongside release (package `ai.opencode.mobilecode.local.debug`) but do not
  confuse data dirs. `.18` confirmation-gate device verification used this separate debug
  package; the release `.17` app on the phone was not replaced and its data stayed untouched
  during that test (debug package uninstalled afterwards; final `.18` release installed in place
  over `.17`). Debug builds emit a system "Android app compatibility / 16 KB page size" warning on this phone
  because prebuilt `.so` LOAD segments are 4 KB aligned; release non-debuggable build does not
  show that debug warning and runs fine on the phone (page size 4 KB). Final shipping builds must
  stay non-debuggable.
