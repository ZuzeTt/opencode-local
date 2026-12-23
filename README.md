# OpenCode Local — standalone OpenCode for Android + background PC sync + Android tools

**English** | [Русский](README.ru.md) | [Español](README.es.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [中文](README.zh-CN.md) | [日本語](README.ja.md)

A fork of the official [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile) Android app
that runs the full OpenCode server **on the phone itself**, instead of using the phone as a remote
for a computer. If a PC with OpenCode is paired too, the app keeps the local phone server as the
primary backend and **pulls the PC's configs, API connections and skills in the background**, in
parallel with the local connection. It also exposes **Android phone tools** to the local agent
through an in-app MCP bridge (device info, clipboard, notifications, media, apps, settings,
contacts/SMS/calendar/location, accessibility UI control).

- **Package:** `ai.opencode.mobilecode.local` (debug build: `ai.opencode.mobilecode.local.debug`)
- **Label:** `OpenCode Local` — installs **alongside** the official OpenCode app (distinct package
  id, distinct teal icon), does not replace or touch it.
- **Current build / latest release:** `0.9.11-local.16` (versionCode 16), min Android 13 (API 33), arm64-v8a.
- **Source on GitHub:** <https://github.com/ZuzeTt/opencode-local>
- **Maintainer / agent docs:** [`docs/local/README.md`](docs/local/README.md) — architecture, PC sync details, build & test checklist, troubleshooting, Android tools, changelog.

## What was changed

| File / area | Change |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)` so the build works with the locally available JDK 21 instead of requiring JDK 17. |
| `android/app/build.gradle.kts` | Application id `ai.opencode.mobilecode.local`, `useLegacyPackaging` + `keepDebugSymbols` for prebuilt native libs, release signed with local debug keystore. |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`, foreground-service permissions, `LocalServerService` (`specialUse`). |
| `android/app/src/main/jniLibs/arm64-v8a/` | All CLI/runtime payloads self-built from source by `scripts/fetch-native.sh`: `libopencode_server.so` (OpenCode 2.6.7), `libcli_*.so`/`libul_*.so` (GNU userland + network tools), `libqjs_cli.so` (QuickJS-NG 0.18 static-PIE), `librg.so` (ripgrep 16.0.0 bionic), `libtcc_cli.so`/`libtcc_wrap.so` (TinyCC 0.9.28). |
| `.../app/local/LocalServerRuntime.kt` | Starts/reuses the bundled server on loopback, private HOME/XDG/workspace dirs, random per-install Basic-auth password, health check `/api/info`. |
| `.../app/local/LocalServerService.kt` | Foreground service (`specialUse`) keeping the app process/server alive while working in the background. |
| `.../app/sync/PcSync.kt` | Pulls config files, user skills and stored provider credentials from a paired PC server's HTTP API into the local server with live progress callbacks, parallel downloads (8 workers), size/type/directory pruning, an overall timeout, then reloads the local server. |
| `.../app/AppFeaturePcSync.kt` | Sync UI state including progress, background sync effects, auto-sync on launch/foreground and after pairing; paired PC is saved as a secondary source while local stays active. |
| `.../app/AppFeature.kt`, `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | On `Action.Task` starts the local server and saved-PC syncs in parallel; pairing/add-server over the local Home is intercepted as a sync-source pairing instead of switching away from the phone; first-run computer onboarding stays hidden. |
| `.../app/AppSyncSheet.kt`, `AppView.kt` | Sync-with-PC sheet: source list, status/counts, Sync now, Forget, Connect a PC; local boot/error screen. |
| `feature/settings/SettingsView.kt`, `SettingsFeature.kt`; `feature/drawer/HomeFeature*.kt` | Settings → **Синхронизация с ПК** row routes to the sync sheet. |
| `.../app/local/AndroidMcpServer.kt` | In-app loopback MCP server (legacy Streamable HTTP JSON-RPC on `127.0.0.1:4097`, Bearer token) exposing Android tools; injected into local OpenCode via `OPENCODE_CONFIG_CONTENT` (survives PC config sync). |
| `.../app/local/AndroidTools.kt` | 31 `android_*` tools: device_info, clipboard get/set, notifications list/notify, apps_list, open_url, launch_app, share_text, open_settings, media_control, vibrate, tts speak/stop, torch, contacts search, SMS list/send, calendar events, location, permissions_status, UI dump/tap/swipe/type, Python run/info/pip, JS run, C run, runtimes status. |
| `.../app/local/PythonRuntime.kt`, `.../src/main/python/opencode_python.py` | Embedded CPython 3.14 via Chaquopy (JNI, in-process) with captured stdout/stderr and timeout for `android_python_run` / `android_python_info`. |
| `.../app/local/CliRuntimes.kt` | CLI runtime support: self-built static-PIE QuickJS-NG (`libqjs_cli.so` in `jniLibs/arm64-v8a`) exposed as `qjs` in `PATH` via symlink in `local-opencode/bin`; `android_js_run` / `android_runtimes_status`. |
| `.../app/local/AndroidNotificationListener.kt`, `AndroidAccessibilityService.kt`, `res/xml/accessibility_service_config.xml` | Optional Notification access + Accessibility service backing notification list and UI automation tools. |
| `.../app/MainActivity.kt` | Starts the foreground service on app start. |
| `.../app/res/values*/strings.xml`, `colors.xml` | English + Russian sync/local-server/tool-service strings, app name `OpenCode Local`, teal launcher background. |

Everything else (sessions UI, transcript, SSE streaming, models, connections, permissions, files,
voice, etc.) is the upstream official Android app.

## How it works

1. On launch the app starts the bundled server:

   ```
   libopencode_server.so serve --hostname 127.0.0.1 --port 4096
   ```

   with:

   - `HOME = files/local-opencode/home` (config, auth, SQLite DB, sessions)
   - `XDG_*` under that HOME, `TMPDIR = files/local-opencode/tmp`
   - working directory / default project = `files/local-opencode/workspace`
   - `OPENCODE_PASSWORD` = random 32-char secret stored in app-private SharedPreferences
   - `OPENCODE_RIPGREP_PATH = nativeLibraryDir/librg.so` (Android-compatible ripgrep; the server's
     own extracted ripgrep is a glibc binary Android cannot run)

2. The app automatically connects to `http://127.0.0.1:4096` as user `opencode` with that password,
   using the normal OpenCode v2 HTTP + SSE client. The server listens on loopback only.

3. Models/providers:
   - Free OpenCode models (default **Big Pickle**) work immediately with no account.
   - **OpenCode Go API key:** Settings → Подключения → Добавить провайдера → OpenCode Go.
   - **OpenCode account sign-in (device OAuth) / API key:** Settings → Подключения →
     Добавить провайдера → OpenCode → `OpenCode account` or `API key (service account)`.
   - Typing `/connect` in the composer opens Connections directly.
   - Keys and sessions are stored only in the app's private data directory on the phone.

4. Built-in agent tools run inside the app's private workspace (`files/local-opencode/workspace`);
   the bundled Android `rg` is used for grep/glob. On top of them, the fork registers an **Android
   MCP server** (`android`) that gives the model `android_*` phone tools:
   - no special permission: `android_device_info`, `android_clipboard_get/set`, `android_apps_list`,
     `android_open_url`, `android_launch_app`, `android_share_text`, `android_open_settings`,
     `android_media_control`, `android_vibrate`, `android_tts_speak/stop`,
     `android_permissions_status`;
   - runtime-permission gated: `android_notify` (notifications), `android_torch` (camera),
     `android_contacts_search` (contacts), `android_sms_list/send`, `android_calendar_events`,
     `android_location`;
   - service gated: `android_notifications_list` (Notification access), `android_ui_dump/tap/swipe/type`
     (Accessibility service — enable Settings → Accessibility → OpenCode Local).
   Missing permissions return a readable error with settings guidance; `android_open_settings` can
   open the needed settings screen. KDE Connect tools are intentionally excluded. Details:
   [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md).

### Scripting runtimes (hybrid: JNI + CLI, no Termux needed)

- **Python 3.14 via JNI** (Chaquopy, in-process CPython): `android_python_run` runs code with timeout
  and returns stdout/stderr/errors as JSON; `android_python_info` reports runtime details. The working
  directory is the agent workspace; each call starts with fresh globals.
- **QuickJS-NG 0.18 via CLI** (self-built single static-PIE `libqjs_cli.so` in `jniLibs`, symlinked as `qjs` in `PATH`): `android_js_run` executes JavaScript, and the agent's shell can call `qjs script.js` or `qjs -e 'print(1+1)'` directly. `android_runtimes_status` reports both runtimes.
- More runtimes can follow either route: native wheels/code → JNI (or companion APK), lightweight
  standalone interpreters → CLI executable in `nativeLibraryDir` and `PATH`.

## Background sync from a PC

Open **Настройки → Синхронизация с ПК** and tap **Подключить ПК**. Pair exactly like the official
app: on the PC run `opencode pair --remote` (any network) or `opencode pair` (same Wi‑Fi), then scan
the QR code or paste the link (manual address/server password also works).

- The local phone Home and local server stay active; the PC is stored as a secondary sync source,
  not as a replacement for the phone server.
- The sync runs as a background IO coroutine **in parallel with local server startup/connection**,
  on app launch, on returning to the app, right after pairing, and on **Синхронизировать**.
- Live progress is shown in the sync sheet while it runs: `Проверка связи с ПК…`,
  `Файлы конфигурации: N из M`, `Навыки: N из M`, `Подключения: N из M`, `Применение настроек…`.
- What it pulls from the paired PC (using the paired server's authenticated HTTP API):
  - the PC's global config directory tree(s) reported by `/api/config` (e.g.
    `~/.config/opencode`): `opencode.json(c)`, `AGENTS.md`, `agents/`, `commands/`, `skills/`,
    `plugins/`, etc. Directory listings run concurrently, then files are downloaded in parallel
    (up to 8 at once). Top-level `secrets/`, `cli.json`, `service.json`, `logs/`, `cache/`, DB files
    are skipped, as are binary asset/build/dependency directories (`visuals/`, `screenshots/`,
    `images/`, `media/`, `bin/`, `node_modules/`, `.git/`, `dist/`, `build/`, `target/`, …),
    binary/media/archive extensions, and any file over 1 MB. Files are checked against
    Content-Length / streamed with a hard cap so a huge binary (e.g. `~/.opencode/bin/opencode`,
    271 MB) is never downloaded over the tunnel;
  - user-created skills from the PC's global config directory plus any extra skill reported by the
    PC's default `/api/skill` location (global + the project that location already has loaded),
    copied into the phone's global skills directory. Other project locations are **not** queried:
    booting them on the PC loads their plugins/MCP servers and can take minutes on a PC with many
    projects;
  - all stored provider credentials from `/api/credential` (API keys and OAuth sign-ins, including
    their secret values which the authenticated OpenCode v2 API returns). API keys missing locally
    are created; changed API keys are updated; an existing local OAuth credential is left as is;
    `external` credential-source references are skipped and counted;
  - then calls `POST /api/location/reload` on the local server so configs/skills/providers apply.
- The sheet shows per-PC status and counts (`файлов / навыков / подключений`), last sync time,
  errors when the PC is offline, **Синхронизировать** (manual retry) and **Забыть** (forgets the
  PC source; already copied data stays on the phone).
- An overall 120 s timeout stops a wedged sync with a readable error instead of spinning forever.
- Only counts are logged; secret values never reach logs. Sync is PC → phone one-way.
- If the PC is off/unreachable, the local server and chat keep working; the source just shows a
  sync error.

- **Python packaging & C compiler (`.11`)**: embedded `pip` 26.3.1, `setuptools` 84.2.1 and an `ensurepip` shim; `android_python_pip` runs pip (`install …` goes to `<workspace>/.pydeps`, imported automatically by `python_run`; pure-Python wheels work). TinyCC 0.9.28 (`tcc`) is in `PATH` and `android_c_run` compiles/runs C in memory via `tcc -run`; `tcc -c`/`tcc -o` create artifacts, but Android W^X blocks executing newly linked binaries from app storage.

- **GNU CLI userland (`.12`)**: bash 5.3, GNU coreutils 9.12, sed, gawk, findutils, tar, xz, zstd, diffutils, jq, git 2.98 (https helper), curl, wget, grep, gzip, bzip2 are in `PATH`. (Initially added from Termux bionic packages; since `.16` every one is self-built from source.) Runtime pip adds `--only-binary=:all:` by default, eliminating the Android build-isolation crash; prebuilt wheels install normally — verified `pip install numpy` (2.6.0rc1 android_arm64_v8a) and import.

- **Runtime fixes (`.13`)**: local git remotes and tar compressors work (legacy Termux `/bin/sh` path was patched to `/system/bin/sh`, git-upload-pack/receive-pack symlinks; `.16` self-built binaries bake `/system/bin/sh` in directly); `python_run` inherits the full tool environment (PATH with GNU userland, LD_LIBRARY_PATH, tcc/git/SSL vars); dnspython is auto-configured with Android DNS servers; freezegun works (timeout hook uses an unpatched clock and only traces user code). PyJWT HS256 works; RS256 still needs `cryptography` (no cp314 Android wheel yet).

- **Attached images as files (`.14`)**: the local server runs with `OPENCODE_FLAGS=media_blob`, so attached photos/media are stored in the deduplicated blob store (`~/.local/share/opencode/blobs/<hash>`) and the model request names the saved read-only path ("The attached file … is also saved at …"), letting the agent open them with file tools. Verified by attaching a red test image: the model saw the color and reported the exact blob path.

- **Self-built OpenCode, lighter APK (`.15`)**: `libopencode_server.so` is now compiled from upstream OpenCode 2.6.7 + bionic patches on our side (headless, no Rune Web archive, no embedded ripgrep, no unused TUI native libs): 199.2 MB → 159.0 MB binary, APK 153 MB → ~127 MB. Reproduce with `scripts/build-opencode-android.sh`; `scripts/fetch-native.sh` uses it by default. A zstd-compressed payload loader was attempted but Android 17 W^X/SELinux denies executing memfd/app-storage binaries (`Permission denied`), so we stopped at self-building.

- **All remaining bundled binaries self-built (`.16`, released)**: `scripts/build-selfbuilt-userland.sh` compiles every bundled CLI tool/library from source and `scripts/fetch-native.sh` calls it instead of downloading Termux debs. Static musl PIE via Zig 0.17.1: bash 5.3, coreutils 9.12 multicall (101 applets), sed 4.10, gawk 5.4.2, findutils 4.11, xargs, tar 1.35, xz 5.8.5 + xzdec, zstd 1.6.0, diffutils 3.12 (diff/diff3/sdiff/cmp), grep 3.12 (no PCRE2), gzip 1.15, bzip2 1.0.8, jq 1.8.2 + oniguruma 6.9.10 (all compiled with `-flto`), and a single static-PIE QuickJS-NG 0.18 `qjs` (kept non-LTO because LTO makes it larger). NDK r28c bionic: zlib 1.3.1, OpenSSL 4.1.1, libcurl 8.24.0, curl, wget 1.25.0, git 2.98.0 (+ `git-remote-http`, `git-sh-i18n--envsubst`), TinyCC 0.9.28 (`libtcc_cli.so` + wrapper; its `libtcc1.a` is also self-built), and ripgrep 16.0.0 (Rust, no PCRE2). LTO saves ~443 KB across the static set. Obsolete `libpcre2-8.so`, `libqjs.so` and `libtcc.so` were removed; a musl zero-size `reallocarray` bug in GNU grep/sed regexes was fixed in `xmalloc.c`; TCC `-run`, file linking and shared objects, static tools, qjs, curl/wget HTTPS, `grep -E`/`sed s///`, and local git push/clone were all verified on the phone. APK `132,922,008` → `128,688,189` bytes, published as `v0.9.11-local.16`.

## Build

Prerequisites: Android SDK platform 37/build-tools 37 (path in `android/local.properties`),
JDK 21 (this fork's `build-logic` uses `jvmToolchain(21)`; upstream CI uses 17). To rebuild the
self-built native payloads: Zig 0.17.x, Android NDK r28c, Rust stable with the
`aarch64-linux-android` target, clang, cmake, make, perl, patch and curl (see
`scripts/build-selfbuilt-userland.sh`). Chaquopy/CPython and the AndroidX/WebRTC native libraries
still come from Maven dependencies; all CLI/runtime payloads are built from source.

```sh
# Native payloads are not committed to git; fetch-native.sh builds them all from source:
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.16 OC_VERSION_CODE=16 ./gradlew :app:assembleRelease -x lint
```

APKs:

- `OpenCode-Local-0.9.11-local.16-arm64.apk` (published release; 128,688,189 bytes; SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; build output in
  `android/app/build/outputs/apk/release/app-release.apk`; previous release `.15` had SHA-256
  `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`)
- debug: `android/app/build/outputs/apk/debug/app-debug.apk`

Install/update **in place** (same package + signing key; preserves all app data and sessions):

```sh
adb install -r OpenCode-Local-0.9.11-local.16-arm64.apk
```

## Verification done on the connected Realme GT Neo 6 (Android 17)

- Local-only build: fresh launch opens a ready session on the local server; chat/streaming, title
  generation, `bash` and `grep` tools work in the private workspace.
- Updates were always installed with `adb install -r` (no uninstall, no clear data): the existing
  session and messages survived from `0.9.11-local` → `.2` → `.3` → `.4`.
- PC sync tested against an isolated temporary PC OpenCode server on the LAN with synthetic
  config/agents/commands/skills (including a project-local skill) and synthetic API credentials:
  - pairing via pasted `…/auth/connect/<code>` link succeeded while the local Home stayed active;
  - sync reported files/skills/credentials; synced command appeared in `/` autocomplete, synced
    skill loaded through the model's skill tool, synced credentials appeared in Settings →
    Подключения (OpenAI, OpenCode Go) and were actually picked up by the local provider catalog;
  - cold start with the PC online auto-synced a newly added PC command in parallel with local
    connect;
  - with the PC server stopped, the app reopened, showed the local sessions and replied to a new
    message (`Offline check: reply OK` → `OK`), while the sync source showed the offline error.
- Test artifacts/fake keys were removed from the phone afterwards.
- Sync against the real PC setup (global config ~280 MB / 2600 files including `m3-expressive`
  visuals and a 271 MB `~/.opencode/bin/opencode`, 44 projects, 6 stored credentials) via the
  OpenTunnel address:
  - first version hung because it tried to download the huge files and queried every project
    location (booting PC plugins/MCP servers);
  - after pruning binary/visual dirs and limiting skill discovery to the default PC location,
    sync completes in roughly 10–15 s over the tunnel with live progress (`Файлы конфигурации:
    49 из 57`, then `Навыки…`, `Подключения…`, `Применение настроек…`) and finishes with
    `Синхронизировано: файлов 57, навыков 10, подключений 6`.
- Android tools (`.9`): installed in place preserving data; in chat the free model invoked
  `android_device_info` (reply: phone RMX3852/realme, Android 17, battery 89%) and
  `android_permissions_status` (listed granted POST_NOTIFICATIONS/CAMERA, missing contacts/SMS/
  calendar/location, listener/accessibility not yet enabled). Permission-gated tools return
  guidance until the user grants/enables them.
- Scripting runtimes (`.10`): installed in place preserving data; model called
  `android_python_run` (CPython 3.14.8 printed 42), `android_js_run` (QuickJS printed 42),
  `android_runtimes_status` (Python JNI + qjs 0.18.0 in PATH) and ran shell
  `qjs -e 'print(21+21)'` → 42.
- Python packaging & TinyCC (`.11`): installed in place preserving data; verified `pip 26.3.1`,
  `setuptools 84.2.1`, `ensurepip 26.3.1`; `android_python_pip install six` → `.pydeps`, then
  `android_python_run` imported `six 1.17.0`; `android_python_pip --version` printed the pip
  version; `android_c_run` printed `C=42`; shell `tcc -run t.c` printed `T=42`; `tcc -o t t.c`
  compiled successfully while `./t` was blocked by Android W^X (use `tcc -run`/`android_c_run`).
- GNU userland + pip fix (`.12`): installed in place preserving data; bash 5.3.20, coreutils 9.12,
  sed 4.10, gawk 5.4.2, tar 1.35, xz 5.8.5, zstd 1.6.0, diff 3.12, grep 3.12, git 2.98.0
  init/add/commit/log, curl https → HTTP 200, wget example.com, gzip round-trip; `pip install
  numpy` → 2.6.0rc1 android_arm64_v8a in `.pydeps`, imported and computed 15.
- Runtime fixes (`.13`): installed in place preserving data; local git push/clone/push worked;
  tar -czf/-xzf round-trip worked; from `python_run` subprocess calls to bash/git/tcc succeeded and
  env vars (LD_LIBRARY_PATH, GIT_EXEC_PATH, SSL_CERT_FILE, OPENCODE_TCC_BIN) were present;
  `dns.resolver.resolve('example.com','A')` returned 8.6.112.7; `freeze_time('2020-01-01')`
  completed instantly with `datetime.now().year == 2020`.
- Attached images as files (`.14`): attached a red 64×64 PNG through the composer; the model answered
  “solid red square” and reported the saved read-only blob path
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/<hash>`.
- Self-built server (`.15`): installed in place preserving data; app starts, chat + MCP bridge work
  (`android_runtimes_status` reply “SELF BUILD OK; Python … Chaquopy”). APK 132,922,008 bytes
  (~127 MiB). Custom zstd loader test: `memfd_create` + exec from the app UID fails with
  `PermissionError: [Errno 13] Permission denied: '/proc/self/fd/…'` (Android W^X/SELinux), so it
  was not integrated.
- All remaining binaries self-built (`.16`): installed in place with data preserved (existing
  session survived). `android_c_run` printed `C=42`; shell `tcc` compiled a linked executable and a
  shared object (and `tcc -run` worked); `qjs -e 'print(42)'` → 42; bash/sed/awk/tar/xz/zstd/diff/
  grep/jq versions printed; gzip/bzip2/xz/zstd round-trips and diff worked; curl HTTPS → HTTP 200,
  wget fetched example.com; git local init/commit/push/clone/log worked, and `git ls-remote` over
  HTTPS returned the GitHub HEAD; LTO `grep -E`/`sed s///` and `bash` extracted from the APK were
  checked on the phone. APK 128,688,189 bytes, SHA-256 above; published as `v0.9.11-local.16`.
- The final build (`.16`, non-debuggable) is installed alongside the untouched official app
  (`ai.opencode.mobilecode`, 0.9.15); all app data and sessions were preserved across every
  in-place update.

## Provenance / licences

- Mobile app source: [anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile), MIT,
  commit `dev` at clone time (2026‑12‑23).
- `libopencode_server.so`: upstream OpenCode 2.6.7 source + [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic)
  v2.6.7 Android patches, self-built headless through `scripts/build-opencode-android.sh`
  (MIT; bionic bun-termux runtime).
- Self-built CLI/runtime payloads (all via `scripts/build-selfbuilt-userland.sh`): bash (GPL-3.0),
  GNU coreutils/sed/gawk/findutils/tar/diffutils/grep/gzip/wget (GPL), xz (0BSD/LGPL), zstd
  (BSD/GPL), bzip2 (BSD-like), jq (MIT) with oniguruma (BSD), QuickJS-NG (MIT), ripgrep (MIT/
  Unlicense, Rust bionic, no PCRE2), OpenSSL 4.1.1 (Apache-2.0), zlib (zlib), pcre2 (BSD, linked
  statically into wget), libcurl/curl (curl), TinyCC 0.9.28 (LGPL-2.1), git 2.98.0 (GPL-2.0).
  TCC's sysroot C headers and Android CRT objects come from the Termux `ndk-sysroot` package
  (Android NDK headers), while `tcc`, `libtcc1.a` and the wrapper are self-built.
- Chaquopy/CPython 3.14, AndroidX and WebRTC/Jingle (`libpython3.14.so`, `libjingle_peerconnection_so.so`,
  etc.) remain third-party Maven artifacts from Gradle dependencies and are not rebuilt here.
- OpenCode itself: <https://github.com/anomalyco/opencode>, MIT.

## Known limitations

- Only `arm64-v8a` native payloads are bundled (the test phone and essentially all modern Android
  phones are arm64).
- Server state lives in private app storage; uninstalling the app removes sessions/keys. Shared
  phone storage is not exposed as a workspace.
- Background responsiveness relies on the foreground service notification; force-stopping the app
  ends the server until next launch.
- PC sync copies raw textual config files; large binary/media assets (skill `visuals/`, images,
  archives, executables) and files over 1 MB are skipped to keep sync fast on a phone. Plugin and
  MCP binaries specific to the PC are not transferred; project-local config/agents/commands outside
  the PC's default location are not copied. Machine-specific `secrets/` files and
  `cli.json`/`service.json` are intentionally skipped.
- OAuth credentials already present locally under the same ID are not overwritten (API keys are).
- The server logs harmless `watcher backend not supported` errors because Android doesn't have
  inotify-based directory watching for apps; everything else works.
