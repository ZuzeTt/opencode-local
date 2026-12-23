# Handoff — OpenCode Local fork (2026‑12‑23)

Read first: [README.md](README.md), then [ARCHITECTURE.md](ARCHITECTURE.md), [PC_SYNC.md](PC_SYNC.md),
[BUILD_TEST.md](BUILD_TEST.md), [TROUBLESHOOTING.md](TROUBLESHOOTING.md),
[TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md), [CHANGELOG.md](CHANGELOG.md).

## Where everything is

- Local repo: `/home/akula/Projects/opencode-mobile-local`
- GitHub: <https://github.com/ZuzeTt/opencode-local> (public, branch `main`, remote `github`, latest
  docs commit `ac18cba`; `origin` is upstream anomalyco/opencode-mobile — do not push there)
- Latest release: <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.7>
  with asset `OpenCode-Local-0.9.11-local.7-arm64.apk` (SHA-256
  `486d395324cbeee5115fdab2658ff940bf407db137f5b743f783bd0cd2bbfed3`)
- Local APK copy: `/home/akula/Projects/opencode-mobile-local/OpenCode-Local-0.9.11-local.7-arm64.apk`
- Test phone: Realme GT Neo 6 (RMX3852, Android 17/API 37, arm64-v8a), adb over Wi‑Fi (last seen
  `192.168.1.215:41389`; always re-check `adb devices -l`).
- Installed on phone: fork `ai.opencode.mobilecode.local` version `0.9.11-local.7` (targetSdk 37,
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

## Likely next work

- Implement Android tool bridge for the agent (not yet started): Kotlin loopback MCP/HTTP server in
  the app + config entry for local OpenCode; candidate tools & constraints in
  `TOOLS_EXTENSIONS.md` (clipboard, notifications, open URL/app, device info, files, screenshots/UI
  automation with permissions). Decide scope with the user first.
- Optional smaller items: per-total progress bar in `AppSyncSheet`; docs translations into README
  languages (docs are English only); clean up older session history on test phone only if user asks
  (current phone has test session "Acknowledging update instructions" and active user sessions).
