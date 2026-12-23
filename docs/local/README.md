# OpenCode Local — maintainer & agent documentation

This folder documents the **local fork** of `anomalyco/opencode-mobile` (the app is published as
**OpenCode Local**, package `ai.opencode.mobilecode.local`). Read these before changing the fork.

| Document | What it covers |
| --- | --- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | How the bundled server runs on the phone, data dirs, auth, services, app state machine, pairing interception, UI wiring. |
| [PC_SYNC.md](PC_SYNC.md) | The PC → phone background sync engine: endpoints, pruning rules, parallel I/O, progress, timeout, triggers, security, test results, how to extend it. |
| [BUILD_TEST.md](BUILD_TEST.md) | Build prerequisites (JDK 21 / SDK 37), fetching native payloads, release builds, in-place installs on the real phone, test checklist, GitHub publishing. |
| [TROUBLESHOOTING.md](TROUBLESHOOTING.md) | Symptom → cause → fix for the problems already hit (slow sync, huge binaries, project boot storms, 16 KB warning, shallow-clone push failure, etc.). |
| [TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md) | Implemented Android MCP tool bridge (31 tools) + hybrid JNI/CLI scripting runtimes (Python 3.14 + pip/setuptools/ensurepip, QuickJS-NG, TinyCC) + GNU CLI userland (bash/git/curl/jq/…), permissions, verification, how to add more. |
| [CHANGELOG.md](CHANGELOG.md) | Every local build `0.9.11-local` → `.7` and what was verified. |

## Current state (as of 2026‑12‑23)

- Local fork build: **`0.9.11-local.13`** (versionCode 13), installed on the user's Realme GT Neo 6
  (Android 17, arm64-v8a) **alongside** the untouched official app `ai.opencode.mobilecode`
  (0.9.15). Includes the in-app Android MCP tool bridge (`android_*` tools).
- Bundled server: OpenCode **2.6.7** native bionic aarch64 (`libopencode_server.so`), running on
  `127.0.0.1:4096` under the app's UID in a foreground service (`LocalServerService`).
- PC sync: user's real PC setup (global config `/home/akula/.config/opencode`, ~57 textual files,
  10 skills, 6 credentials) syncs in ~10–15 s over the `opencode pair --remote` OpenTunnel with
  live progress. Phone stays fully usable when the PC is off.
- GitHub: <https://github.com/ZuzeTt/opencode-local> (`main` branch, orphan single-commit history
  because the local clone was shallow/filtered; release `v0.9.11-local.13` carries the APK).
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
   Fetch natives with `scripts/fetch-native.sh`; attach APKs to GitHub Releases, not git.
5. **Do not re-introduce slow sync paths**: never query `/api/skill?location=...` for arbitrary PC
   projects (it boots their plugins/MCP servers on the PC), never download skill visuals/binaries
   or files over 1 MB (use `getBytesLimited`). See [PC_SYNC.md](PC_SYNC.md).
6. Keep UI strings in `strings.xml` with Russian `values-ru` translations for new sync UI text.
7. Build with JDK 21+ and Android SDK 37; this fork's `build-logic` uses `jvmToolchain(21)`.
