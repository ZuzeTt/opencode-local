# Handoff — OpenCode Local fork (2026‑12‑23)

Read first: [README.md](README.md), then [ARCHITECTURE.md](ARCHITECTURE.md), [PC_SYNC.md](PC_SYNC.md),
[BUILD_TEST.md](BUILD_TEST.md), [TROUBLESHOOTING.md](TROUBLESHOOTING.md),
[TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md), [CHANGELOG.md](CHANGELOG.md).

## Where everything is

- Local repo: `/home/akula/Projects/opencode-mobile-local`
- GitHub: <https://github.com/ZuzeTt/opencode-local> (public, branch `main`, remote `github`; `origin`
  is upstream anomalyco/opencode-mobile — do not push there)
- Latest release: <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.10>
  with asset `OpenCode-Local-0.9.11-local.10-arm64.apk` (SHA-256
  `a95723b15c321a9b8e4201c6a78b097acb26c0ef4f1d03f3664a1b249e07b546`)
- Local APK copy: `/home/akula/Projects/opencode-mobile-local/OpenCode-Local-0.9.11-local.10-arm64.apk`
- Test phone: Realme GT Neo 6 (RMX3852, Android 17/API 37, arm64-v8a), adb over Wi‑Fi (last seen
  `192.168.1.215:41389`; always re-check `adb devices -l`).
- Installed on phone: fork `ai.opencode.mobilecode.local` version `0.9.11-local.10` (targetSdk 37,
  non-debuggable) **alongside** untouched official `ai.opencode.mobilecode` 0.9.15.

## Done / verified

- On-device OpenCode 2.6.7 server bundled as `libopencode_server.so` (bionic aarch64), auto-starts on
  `127.0.0.1:4096`, private HOME/workspace in app data, random Basic-auth password; foreground
  service `LocalServerService` keeps app process/server alive. Free models chat + streaming +
  `bash` + `grep` (Termux `librg.so`/`libpcre2-8.so`) verified on phone.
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
4. Native payloads are gitignored; fetch with `scripts/fetch-native.sh`; do not commit
   `jniLibs/`, `OpenCode-Local-*.apk`, or `android/local.properties`. APKs go to GitHub Releases
   (reply `gh release create v<version> OpenCode-Local-<version>-arm64.apk --repo ZuzeTt/opencode-local ...`).
5. GitHub push: `git push github main`. History is an orphan single commit (upstream shallow clone
   failed `index-pack`); don't force-push upstream.
6. Never re-add slow sync paths (arbitrary PC `/api/skill?location=...`, visuals/binaries, >1 MB
   downloads). See `PC_SYNC.md` and `TROUBLESHOOTING.md`.
7. New UI strings → add English + Russian `values-ru`; update README translations current
   build/SHA, `docs/local/CHANGELOG.md`, and docs when behavior changes.

## Latest feature: hybrid scripting runtimes (`.10`)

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
  (Node.js, git, jq) or Chaquopy pip wheels (numpy/pandas) if needed; optional permission setup UI.
