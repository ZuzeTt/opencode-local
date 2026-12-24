# OpenCode Local — maintainer & agent documentation

This folder documents the **local fork** of `anomalyco/opencode-mobile` (the app is published as
**OpenCode Local**, package `ai.opencode.mobilecode.local`). Read these before changing the fork.

| Document | What it covers |
| --- | --- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | How the bundled server runs on the phone, native zstd loader containers, data dirs, auth, services, app state machine, pairing interception, confirmation gate, UI wiring. |
| [PC_SYNC.md](PC_SYNC.md) | The PC → phone background sync engine: endpoints, pruning rules, parallel I/O, progress, timeout, triggers, security, tests, how to extend it. |
| [BUILD_TEST.md](BUILD_TEST.md) | Build prerequisites (JDK 21 / SDK 37 / host `zstd`), self-building + zstd-compressing native payloads (`scripts/fetch-native.sh`), release signing with rotation, in-place installs on the real phone, test checklist, CI, GitHub publishing. |
| [TROUBLESHOOTING.md](TROUBLESHOOTING.md) | Symptom → cause → fix for the problems already hit (sync, huge binaries, 16 KB warning, W^X/TCC/musl, zstd loader failures, confirmation dialog, release signing/rotation, CI, etc.). |
| [TOOLS_EXTENSIONS.md](TOOLS_EXTENSIONS.md) | Implemented Android MCP tool bridge (31 tools) + confirmation gate, hybrid JNI/CLI scripting runtimes (Python 3.14 + pip/setuptools/ensurepip, self-built QuickJS-NG, self-built TinyCC), self-built GNU CLI userland behind zstd loaders, permissions, verification, how to add more. |
| [VERIFICATION.md](VERIFICATION.md) | Detailed on-device verification log for every build, including the `.17` release-signing, zstd-loader and confirmation-gate checks plus the post-`.17` confirmation-gate follow-up verification. |
| [CHANGELOG.md](CHANGELOG.md) | Post-`.17` follow-up (unreleased on `main`) and every local build `0.9.11-local` → `.17` with what was verified. |
| [licenses/](licenses/) + [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) | Third-party components, license texts, corresponding-source links and written offer (GPL/LGPL compliance). |

## Current state (as of 2026‑12‑24)

- Local fork build: **`0.9.11-local.17`** (versionCode 17), installed on the user's Realme GT Neo 6
  (Android 17, arm64-v8a) **alongside** the untouched official app `ai.opencode.mobilecode` (0.9.15).
  APK `OpenCode-Local-0.9.11-local.17-arm64.apk`: 113,310,633 bytes (~108 MiB), SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`. Includes the in-app Android
  MCP tool bridge (`android_*` tools) with a user confirmation gate for dangerous tools, all
  remaining CLI/runtime binaries self-built from source, and zstd-compressed server/CLI payloads
  loaded in-process (saves 15,377,556 bytes / 11.95% vs `.16`). First release-key-signed build
  (dedicated PKCS12 key + v3 proof-of-rotation lineage from the old debug key). Published.
- **Post-`.17` follow-up on `main` (unreleased, no new version/APK):** confirmation gate narrowed
  to exactly `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`; three-button dialog (Allow once / Allow
  for this session / Deny), in-memory per-tool session allowance, "Confirm dangerous tools" setting
  (default ON) + full-screen-intent settings helper; high-priority notification/FGSI launch with
  singleTop activity and FIFO queue; new `ToolConfirmationTests` (5); `ci.yml` is now the fast fork
  gate without native payloads, with the heavy payload build moved to `native-payloads.yml` (tags
  `v*` / manual); `close-outside-prs.yml` removed. `.17` remains the latest published release;
  root READMEs and `THIRD_PARTY_NOTICES.md` unchanged from `.17`.
- Latest published release: **`v0.9.11-local.17`**, APK
  `OpenCode-Local-0.9.11-local.17-arm64.apk` (113,310,633 bytes, SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`).
  Previous release: `v0.9.11-local.16` (versionCode 16), APK
  `OpenCode-Local-0.9.11-local.16-arm64.apk` (128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`). Older:
  `v0.9.11-local.15` (commit `f2381a4`), APK `OpenCode-Local-0.9.11-local.15-arm64.apk`
  (132,922,008 bytes, SHA-256 `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`).
- Bundled server: self-built OpenCode **2.6.7** native bionic aarch64 (raw payload 158,992,648
  bytes), running on `127.0.0.1:4096` under the app's UID in a foreground service
  (`LocalServerService`). Since `.17` the payload is stored zstd-compressed in
  `libopencode_server_payload.so` (46,504,634-byte container); `libopencode_server.so` is a ~59 KB
  loader stub that decompresses into a `memfd` and loads it with
  `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`, calling the entry `main` directly without
  `execve`. Static musl CLI tools (18 payloads, 129 aliases) are compressed in
  `libcli_payloads.so` (3,519,851-byte container) and started in-process by `libcli_loader.so`.
  Other self-built userland/network libs/TinyCC/QuickJS/ripgrep live in `jniLibs/arm64-v8a`;
  Chaquopy/CPython 3.14, AndroidX and WebRTC/Jingle remain Maven artifacts.
- PC sync: user's real PC setup (global config `/home/akula/.config/opencode`, ~57 textual files,
  10 skills, 6 credentials) syncs in ~10–15 s over the `opencode pair --remote` OpenTunnel with
  live progress. Phone stays fully usable when the PC is off. `PcSync` now has pure credential
  planning helpers + 24 unit tests (`PcSyncTests`).
- GitHub: <https://github.com/ZuzeTt/opencode-local> (`main` branch, orphan single-commit history
  because the local clone was shallow/filtered; latest published release `v0.9.11-local.17`).
- README is maintained in **English** (`README.md`) and **Russian** (`README.ru.md`) only; the
  older non-English/Russian translations were removed in `.17`. Detailed verification evidence
  lives in [VERIFICATION.md](VERIFICATION.md). License/third-party notices live in
  [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) + [`licenses/`](licenses/).

## Golden rules for future agents

1. **Never change the package id** `ai.opencode.mobilecode.local` (debug builds add `.debug`). It
   must install separately from the official app.
2. **The on-device server is always the primary Home.** A paired PC is only a secondary sync
   source. Never make pairing switch `savedServer`/Home away from the phone.
3. **On the phone, preserve data:** update only with `adb install -r` using the same package and
   **release signing key**. Release builds are signed with the dedicated release keystore
   (`keystore/release.p12` + `keystore/rotation.lin`, see [BUILD_TEST.md](BUILD_TEST.md)); the
   `.17` first release-key-signed build verified in-place update over the debug-signed `.16` via a
   v3 proof-of-rotation lineage. Never `adb uninstall`, `pm clear`, or wipe app data unless the
   user explicitly asks. Back up `keystore/` (keys + passwords + lineage): losing it breaks all
   future in-place updates. Never fall back to the debug keystore for releases.
4. **Large binaries are gitignored**: `android/app/src/main/jniLibs/`, `assets/toolchains/*.zip`,
   `OpenCode-Local-*.apk` and `keystore/`. All native payloads are self-built from source
   (`scripts/fetch-native.sh`: `build-opencode-android.sh` → `build-selfbuilt-userland.sh` →
   `build-zstd-loaders.sh`; host `zstd` is a build prerequisite); legacy Termux
   `fetch-userland.py`/`build-userland.py` are deleted. Attach APKs to GitHub Releases, not git.
   Release `v0.9.11-local.17` is published; do not publish future releases without an explicit user
   request.
5. **Never bypass the confirmation gate**: exactly four `android_*` tools (`sms_send`, `ui_tap`,
   `ui_swipe`, `ui_type`) require confirmation. By default they block on the in-app Allow once /
   Allow for this session / Deny dialog (`ToolConfirmation`); "Allow for this session" permits that
   tool until process restart. Settings → Phone tools → "Confirm dangerous tools" is ON by default;
   when OFF the gate is a no-op. 90 s timeout or denial returns a tool error without executing.
   Don't add dangerous tools without adding them to `ToolConfirmation.DANGEROUS_TOOLS`.
6. **Do not re-introduce slow sync paths**: never query `/api/skill?location=...` for arbitrary PC
   projects (it boots their plugins/MCP servers on the PC), never download skill visuals/binaries
   or files over 1 MB (use `getBytesLimited`). See [PC_SYNC.md](PC_SYNC.md).
7. **Run the fork check gate**: `android/scripts/check.sh` runs `translations.py ru` (fork UI is
   maintained in English + Russian; other locales fall back to English), then
   `assembleDebug lintDebug :app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests'
   --tests 'ai.opencode.app.local.ToolConfirmationTests'` (24 + 5 tests).
   Legacy upstream onboarding/live-activity app tests (18) are excluded until updated for the
   local-primary Home. CI (`.github/workflows/ci.yml`) is a fast fork gate without native payloads
   (platform 37.1/build-tools 37.0.0, no NDK/Zig/Rust/fetch-native/lint/translations), running
   `:app:assembleDebug` + both test classes; heavy payload builds live in `native-payloads.yml` on
   tags `v*` / manual dispatch. Keep UI strings in `strings.xml` with Russian `values-ru`.
8. Build with JDK 21+ and Android SDK 37; this fork's `build-logic` uses `jvmToolchain(21)`. Keep
   third-party license/source notices current in `THIRD_PARTY_NOTICES.md` and the root READMEs when
   adding or changing bundled components.
