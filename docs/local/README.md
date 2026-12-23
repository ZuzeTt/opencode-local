# OpenCode Local — maintainer & agent documentation

This folder documents the **local fork** of `anomalyco/opencode-mobile` (the app is published as
**OpenCode Local**, package `ai.opencode.mobilecode.local`). Read these before changing the fork.

| Document | What it covers |
| --- | --- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | How the bundled server runs on the phone, data dirs, auth, services, app state machine, pairing interception, UI wiring. |
| [PC_SYNC.md](PC_SYNC.md) | The PC → phone background sync engine: endpoints, pruning rules, parallel I/O, progress, timeout, triggers, security, test results, how to extend it. |
| [BUILD_TEST.md](BUILD_TEST.md) | Build prerequisites (JDK 21 / SDK 37), self-building native payloads (`scripts/fetch-native.sh` / `build-selfbuilt-userland.sh`), release builds, in-place installs on the real phone, test checklist, GitHub publishing. |
| [TROUBLESHOOTING.md](TROUBLESHOOTING.md) | Symptom → cause → fix for the problems already hit (slow sync, huge binaries, project boot storms, 16 KB warning, W^X/TCC/git/musl issues, shallow-clone push failure, etc.). |
| [TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md) | Implemented Android MCP tool bridge (31 tools) + hybrid JNI/CLI scripting runtimes (Python 3.14 + pip/setuptools/ensurepip, self-built QuickJS-NG, self-built TinyCC) + self-built GNU CLI userland (bash/git/curl/jq/…), permissions, verification, how to add more. |
| [CHANGELOG.md](CHANGELOG.md) | Every local build `0.9.11-local` → `.16` and what was verified. |

## Current state (as of 2026‑12‑24)

- Local fork build: **`0.9.11-local.16`** (versionCode 16), installed on the user's Realme GT Neo 6
  (Android 17, arm64-v8a) **alongside** the untouched official app `ai.opencode.mobilecode` (0.9.15).
  APK `OpenCode-Local-0.9.11-local.16-arm64.apk`: 128,688,189 bytes (~123 MB), SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`. Includes the in-app Android
  MCP tool bridge (`android_*` tools), all remaining CLI/runtime binaries self-built from source, and
  LTO for the static musl tools (QuickJS excluded). Published.
- Latest published release: **`v0.9.11-local.16`**, APK `OpenCode-Local-0.9.11-local.16-arm64.apk`
  (128,688,189 bytes, SHA-256 `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`).
  Previous release: `v0.9.11-local.15` (commit `f2381a4`), APK `OpenCode-Local-0.9.11-local.15-arm64.apk`
  (132,922,008 bytes, SHA-256 `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`).
- Bundled server: self-built OpenCode **2.6.7** native bionic aarch64 (`libopencode_server.so`,
  158.99 MB), running on `127.0.0.1:4096` under the app's UID in a foreground service
  (`LocalServerService`). Self-built userland/network libs/TinyCC/QuickJS/ripgrep live in
  `jniLibs/arm64-v8a`; Chaquopy/CPython 3.14, AndroidX and WebRTC/Jingle remain Maven artifacts.
- PC sync: user's real PC setup (global config `/home/akula/.config/opencode`, ~57 textual files,
  10 skills, 6 credentials) syncs in ~10–15 s over the `opencode pair --remote` OpenTunnel with
  live progress. Phone stays fully usable when the PC is off.
- GitHub: <https://github.com/ZuzeTt/opencode-local> (`main` branch, orphan single-commit history
  because the local clone was shallow/filtered; latest published release `v0.9.11-local.16`).
- README is translated: `README.md` (English, language switcher),
  `README.ru.md`, `README.es.md`, `README.de.md`, `README.fr.md`, `README.zh-CN.md`,
  `README.ja.md`.

## Golden rules for future agents

1. **Never change the package id** `ai.opencode.mobilecode.local` (debug builds add `.debug`). It
   must install separately from the official app.
2. **The on-device server is always the primary Home.** A paired PC is only a secondary sync
   source. Never make pairing switch `savedServer`/Home away from the phone.
3. **On the phone, preserve data:** update only with `adb install -r` using the same local debug
   keystore signature; never `adb uninstall`, `pm clear`, or wipe app data unless the user
   explicitly asks. Existing sessions/config on the device must survive every test update.
4. **Large binaries are gitignored**: `android/app/src/main/jniLibs/` and `OpenCode-Local-*.apk`.
   All native payloads are now self-built from source (`scripts/fetch-native.sh`, which calls
   `scripts/build-opencode-android.sh` and `scripts/build-selfbuilt-userland.sh`; legacy Termux
   `fetch-userland.py`/`build-userland.py` are deleted); attach APKs to GitHub Releases, not git.
   Release `v0.9.11-local.16` is published; do not publish future releases without an explicit user
   request.
5. **Do not re-introduce slow sync paths**: never query `/api/skill?location=...` for arbitrary PC
   projects (it boots their plugins/MCP servers on the PC), never download skill visuals/binaries
   or files over 1 MB (use `getBytesLimited`). See [PC_SYNC.md](PC_SYNC.md).
6. Keep UI strings in `strings.xml` with Russian `values-ru` translations for new sync UI text.
7. Build with JDK 21+ and Android SDK 37; this fork's `build-logic` uses `jvmToolchain(21)`.
