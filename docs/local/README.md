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
| [VERIFICATION.md](VERIFICATION.md) | Detailed on-device verification log for every build, including the `.17` release-signing/zstd-loader checks and the `.18` release verification (confirmation-gate rework, tests/CI, Android-only cleanup). |
| [CHANGELOG.md](CHANGELOG.md) | Every local build `0.9.11-local` → `.19` with what was verified (`.19` latest published, `.18` previous). |
| [licenses/](licenses/) + [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) | Third-party components, license texts, corresponding-source links and written offer (GPL/LGPL compliance). |

## Current state (as of 2026‑12‑24)

- Local fork build: **`0.9.11-local.19`** (versionCode 19), installed on the user's Realme GT Neo 6
  (Android 17, arm64-v8a) **alongside** the untouched official app `ai.opencode.mobilecode` (0.9.15).
  APK `OpenCode-Local-0.9.11-local.19-arm64.apk`: 113,351,670 bytes (~108 MiB), SHA-256
  `dd3cc1fd57886427be3638aadcf6c554c26f83b937f4a8cbc7c9a50299498727`. Adds optional downloadable
  self-built compiler toolchains (Settings → Phone tools → Compilers: Clang/LLVM 23.1.8 + LLD,
  Rust 1.100.1 rustc + cargo + std) loaded in-process by `libtool_loader.so` from app-private
  storage (Variant A, no `execve`), keeping the in-APK server/Python/Chaquopy/TinyCC/QuickJS/
  userland stack unchanged. Signed with the dedicated release key + v3 proof-of-rotation lineage.
  Installed via `adb install -r` over `.18`, data/sessions preserved, app + local server running.
  Published.
- **`.19` changes (published):** downloadable toolchain packs from the separate repo
  [`ZuzeTt/opencode-local-toolchains`](https://github.com/ZuzeTt/opencode-local-toolchains)
  (`manifest.json`, release `packs-v1`): `clang-23.1.8-arm64.zip` (64,142,328 bytes, SHA-256
  `14573f143da0c49e60c695141413358ec37484994c3f534cba9cb990f460adf0`) and
  `rust-1.100.1-arm64.zip` (84,251,635 bytes, SHA-256
  `52a21f31eac9100fc736e62928fcf3812c91131e2249fefe846c6bc2962de114`). New
  `ToolchainManager.kt` + `ToolchainsSettingsView.kt` (Settings → Phone tools → Compilers:
  manifest download, SHA-256 verification, zip install/remove, dependency `requires` gating,
  `libtool_loader.so` config/symlink refresh, `OC_TOOLCHAINS_DIR` env injection, pack lib path and
  `ul-libs` `libc++*.so` symlinks). New generic loader `scripts/tool_loader.c` (+
  `scripts/build-tool-loader.sh`, now part of `fetch-native.sh`): dynamic memfd +
  `android_dlopen_ext` + `dlsym("main")`/GOT fallback, preloads, per-command args/env, static PIE
  mapping, `dlopen()` interposer remapping app-private plugins (rustc proc-macros) via memfd, and
  `oc-run`/`oc-runner` generic runner for compiled binaries and cargo build scripts. Rust pack
  self-built from source (Rust 1.100.1 + Termux patches + patches 0011–0015, LLVM 23 from Clang
  pack, vendored OpenSSL with stdio for crates.io HTTPS). Docs/READMEs updated to `.19`.
- **`.18` changes (published):** confirmation gate narrowed to exactly `sms_send`, `ui_tap`,
  `ui_swipe`, `ui_type` (the other 11 previously gated tools no longer prompt); three-button dialog
  (Allow once / Allow for this session / Deny), in-memory per-tool session allowance, Settings →
  Phone tools "Confirm dangerous tools" toggle (default ON; OFF makes `requireApproval` a no-op) +
  Android 14+ "Allow full-screen confirmations" helper; high-priority notification/FGSI launch
  (channel `tool_confirmations`, tag `tool_confirmation` id 4100, 90 s timeout) with explicit
  PendingIntent when screen on/unlocked, singleTop activity + `onNewIntent`, FIFO queue, fail-fast
  `ToolException`; new `ToolConfirmationTests` (5) alongside 24 `PcSyncTests`; `ci.yml` is the fast
  fork gate without native payloads, with the heavy payload build in `native-payloads.yml` (tags
  `v*` / manual dispatch); `close-outside-prs.yml` removed; Android-only cleanup (entire upstream
  `ios/` tree + `.github/workflows/ios-release.yml` removed; issue templates and
  `label-issue-platform.yml` Android-only). Root READMEs updated to `.18`;
  `THIRD_PARTY_NOTICES.md` unchanged.
- Latest published release: **`v0.9.11-local.19`**,
  <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.19>, APK
  `OpenCode-Local-0.9.11-local.19-arm64.apk` (113,351,670 bytes, SHA-256
  `dd3cc1fd57886427be3638aadcf6c554c26f83b937f4a8cbc7c9a50299498727`).
  Previous published release: `v0.9.11-local.18` (versionCode 18), APK
  `OpenCode-Local-0.9.11-local.18-arm64.apk` (113,318,825 bytes, SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`). Older:
  `v0.9.11-local.17` (versionCode 17, APK 113,310,633 bytes, SHA-256
  `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`);
  `v0.9.11-local.16` (versionCode 16, APK 128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`).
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
  because the local clone was shallow/filtered; latest published release `v0.9.11-local.19`,
  previous `v0.9.11-local.18`). The fork is Android-only since `.18` (`ios/` removed).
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
   v3 proof-of-rotation lineage; `.18` updated in place over `.17` with the same key, data/sessions
   preserved. Never `adb uninstall`, `pm clear`, or wipe app data unless the
   user explicitly asks. Back up `keystore/` (keys + passwords + lineage): losing it breaks all
   future in-place updates. Never fall back to the debug keystore for releases.
4. **Large binaries are gitignored**: `android/app/src/main/jniLibs/`, `assets/toolchains/*.zip`,
   `OpenCode-Local-*.apk` and `keystore/`. All native payloads are self-built from source
   (`scripts/fetch-native.sh`: `build-opencode-android.sh` → `build-selfbuilt-userland.sh` →
   `build-zstd-loaders.sh`; host `zstd` is a build prerequisite); legacy Termux
   `fetch-userland.py`/`build-userland.py` are deleted. Attach APKs to GitHub Releases, not git.
   Release `v0.9.11-local.19` is published (latest; previous `v0.9.11-local.18`); do not publish
   future releases without an explicit user request.
5. **Never bypass the confirmation gate**: exactly four `android_*` tools (`sms_send`, `ui_tap`,
   `ui_swipe`, `ui_type`) require confirmation. By default they block on the in-app Allow once /
   Allow for this session / Deny dialog (`ToolConfirmation`); "Allow for this session" permits that
   tool until process restart. Settings → Phone tools → "Confirm dangerous tools" is ON by default;
   when OFF the gate is a no-op. Confirmation launches via a high-priority notification /
   full-screen intent (or explicit PendingIntent when screen on/unlocked) with `singleTop`
   `ToolConfirmationActivity`, FIFO queue and fail-fast `ToolException` when notifications or
   full-screen intent are unavailable. 90 s timeout or denial returns a tool error without executing.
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
