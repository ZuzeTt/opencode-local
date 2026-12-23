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
- Connected test phone: Realme GT Neo 6 (RMX3852, Android 17/API 37, arm64-v8a), adb Wi‑Fi device
  (e.g. `192.168.1.215:41389`; check `adb devices -l`; `waydroid` is not used for this phone).
  Official app `ai.opencode.mobilecode` (0.9.15) is also installed and must stay untouched.

## Fetch native payloads (gitignored)

```sh
scripts/fetch-native.sh
```

It downloads and verifies:
- `libopencode_server.so` — `bd-loser/opencode-bionic` v2.6.7 `opencode_2.6.7_aarch64.deb`, extracts
  `data/data/com.termux/files/usr/bin/opencode`, verifies SHA-256
  `e803f8a0a9ab1359a8cebf047eddb2508425bff4419eabfb4f579dcea8f89dbb`.
- `librg.so` — Termux `ripgrep_16.0.0_aarch64.deb` → `bin/rg`.
- `libpcre2-8.so` — Termux `pcre2_10.50_aarch64.deb` → `lib/libpcre2-8.so`.
- `libqjs_cli.so` + `libqjs.so` — Termux `quickjs-ng_0.18.0_aarch64.deb` → `bin/qjs` and
  `lib/libqjs.so` (CLI JavaScript runtime; SHA-256 verified by the script).
- `libtcc_cli.so` + `libtcc.so` — Termux `tcc_..._aarch64.deb`; `assets/toolchains/tcc-runtime.zip`
  is generated from Termux tcc + `ndk-sysroot_30_aarch64.deb` (filtered C headers, crt objects,
  libtcc1.a; ~2.1 MB). `libtcc_wrap.so` is cross-compiled from `scripts/tccwrap.c` with an NDK
  clang when available.
Destination: `android/app/src/main/jniLibs/arm64-v8a/`. Also add `libandroidx...`? No — other
native libs come from Maven dependencies; only these prebuilt local payloads are local binaries.
Python 3.14 is embedded through the Chaquopy Gradle plugin (build machine needs `python3.14` on
PATH, or configure `buildPython` in `OpenCodePlugins.kt`).

## Build

```sh
cd android
ANDROID_HOME=/mnt/disk_sdb3/Android-Studio/Sdk JAVA_HOME=/usr/lib/jvm/openjdk-25 \
  OC_VERSION_NAME=0.9.11-local.11 OC_VERSION_CODE=11 \
  ./gradlew :app:assembleRelease --console=plain -x lint
```
Release build = R8 minified, signed with the local debug keystore (`signingConfig =
signingConfigs.getByName("debug")` in `app/build.gradle.kts`). That keeps the same signature across
local updates so `adb install -r` preserves app data. Output:
`android/app/build/outputs/apk/release/app-release.apk` (~135 MB). Debug compile check:
`./gradlew :app:compileDebugKotlin --console=plain -x lint` (~7 s incremental).

`OC_VERSION_NAME`/`OC_VERSION_CODE` are read from env in `app/build.gradle.kts`; bump
`versionCode` on every update (current 7). Copy the release APK to repo root as
`OpenCode-Local-<version>-arm64.apk` (gitignored) and compute `sha256sum` for the README/release.

## Install / update on phone — PRESERVE DATA

```sh
adb -s <device> install -r OpenCode-Local-0.9.11-local.7-arm64.apk
adb -s <device> shell dumpsys package ai.opencode.mobilecode.local | grep -E 'versionName|versionCode'
```

- **Only `install -r` (reinstall in place). Never uninstall, never `pm clear`, never wipe app data
  unless the user explicitly asks.** Existing sessions, local DB, saved PC source and synced
  configs must survive. The same package + same debug keystore signature is required; package id is
  `ai.opencode.mobilecode.local` (debug `.local.debug`).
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
  gh release create v0.9.11-local.7 OpenCode-Local-0.9.11-local.7-arm64.apk \
    --repo ZuzeTt/opencode-local --title "OpenCode Local 0.9.11-local.7 (arm64)" --notes "…"
  ```
  Release URL pattern: `https://github.com/ZuzeTt/opencode-local/releases/tag/v<version>`.
- README translations live at root: `README.md` (English + language switcher), `README.ru.md`,
  `README.es.md`, `README.de.md`, `README.fr.md`, `README.zh-CN.md`, `README.ja.md`.
- When changing UI strings in `app/src/main/res/values/strings.xml` add Russian in `values-ru`;
  after features update `README*` current build/SHA and `docs/local/CHANGELOG.md`.

## Debug build notes

- Debug variant (`:app:assembleDebug`, application id suffix `.debug`, label `OpenCode Local Dev`)
  was used only for early testing and then uninstalled (package `.local.debug` removed). It can be
  installed alongside release, but do not confuse data dirs. Debug builds emit a system "Android
  app compatibility / 16 KB page size" warning on this phone because prebuilt `.so` LOAD segments
  are 4 KB aligned; release non-debuggable build does not show that debug warning and runs fine on
  the phone (page size 4 KB). Final shipping builds must stay non-debuggable.
