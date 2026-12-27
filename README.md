# OpenCode Local

**English** | [Русский](README.ru.md)

OpenCode Local is a standalone Android fork of
[OpenCode Mobile](https://github.com/anomalyco/opencode-mobile). The full OpenCode server runs
**on the phone itself**, so the phone is the primary workspace rather than a remote terminal for a
PC. A paired PC is optional and only acts as a sync source for configuration, skills and provider
credentials.

The fork is Android-only (`arm64-v8a`), uses the separate package id
`ai.opencode.mobilecode.local`, and can be installed alongside the official app.

## Latest release

| | |
| --- | --- |
| Version | **`0.9.15-local.14`** (versionCode 39) |
| APK | [`OpenCode-Local-0.9.15-local.14-arm64.apk`](https://github.com/ZuzeTt/opencode-local/releases/download/v0.9.15-local.14/OpenCode-Local-0.9.15-local.14-arm64.apk) — 114,875,879 bytes (~110 MiB) |
| SHA-256 | `62580b3a566e741292e7dbb9c993e0b74f19dfa695d60b7efd94a89b03a27ea3` |
| Platform | Android 13+ (API 33), `arm64-v8a` |
| Package | `ai.opencode.mobilecode.local` |
| Release notes | <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.14> |
| Based on | Upstream `android/v0.9.15`; bundled OpenCode server 2.6.7 |
| Signing | Dedicated release key with v3 rotation lineage (updates preserve app data) |

## What is included

- **OpenCode server on the phone** — self-built `libopencode_server.so` (OpenCode 2.6.7,
  Bun/bionic arm64) bound to `127.0.0.1`, with a private HOME/XDG tree, workspace, per-install
  random Basic-auth password and a foreground service. The server payload is stored zstd-compressed
  and loaded through a small stub via `android_dlopen_ext` (file-backed mapping with an in-memory
  memfd fallback); code is never started with `execve`.
- **Lower memory footprint (`.10`)** — the models.dev catalog is compiled and decoded per provider,
  so only active/configured providers are loaded and models disabled by config are dropped from the
  Provider/Model state. Desktop-only discovery (file watcher, FFF scanner, Claude Code discovery,
  source previews) is disabled on Android. The server loader maps the decompressed image from an
  unlinked temporary file and periodically releases unused executable pages.
  On the test phone, idle foreground server PSS dropped from ~284 MB to ~200–215 MB (file mappings
  ~20–37 MB instead of ~60 MB memfd) while the app stayed at ~61–66 MB PSS; see
  [CHANGELOG.md](docs/CHANGELOG.md).
- **Low-power lifecycle** — idle server tuning (spaced Bun GC timer, no background concurrent JIT,
  longer mimalloc purge delay, no remote model-catalog or server self-update checks). After the app
  has been in the background for a 30 s grace period with no active session, pip job, toolchain
  install or PC sync, the local server and foreground service are stopped automatically. Reopening
  the app restarts them on the same saved port. On the test phone background mode leaves only the
  app (~63 MB PSS at ~0.08% CPU); foreground idle server CPU is ~1.1–1.6%.
- **Experimental AMOLED black (`.12`)** — Settings → Appearance → **AMOLED pure black (experimental)**
  forces pure `#000000` backgrounds, near-black cards/code bands/bubbles and a black session drawer in
  dark mode for any selected theme (including dynamic System colours), while keeping the theme's
  accent and syntax colours. Off by default; has no effect in light mode.
- **Compact `tar.zst` toolchain packs (`.14`)** — packs are now deterministic `tar.zst`
  archives (`manifest-v2.json`) instead of zip: all 11 packs shrink from **444.1 MB to 283.8 MB
  (36.1% smaller)**, and extraction uses a small native `libtarzst.so` (zstd decoder + streaming
  path-safe tar extractor) instead of Java unzip. Large downloads use up to 8 parallel HTTP Range
  connections with per-chunk resume, working around GitHub CDN single-connection throttling
  (`clang` 41.4 MiB: ~30 s vs ~154 s before). Existing zip packs stay available under the legacy
  `manifest.json` for older app versions.
- **Toolchain management, backup/restore, cleanup and diagnostics (`.13`)** — Compilers screen
  gains **Update all**, **Verify all packs** (metadata, binaries, PATH links and a version smoke test
  for every installed pack) and daily **Auto cleanup**; Settings → Phone tools adds **Backup and
  restore** (ZIP of settings, providers, sessions, server HOME and workspace with a pre-restore
  safety copy) and a **Diagnostics** page with live app/server PSS and CPU charts and text/ZIP
  report export. The new `nodejs` pack provides Node.js 24 LTS, npm, npx and corepack.
- **Android agent bridge** — an in-process MCP server on loopback exposes **45 `android_*` tools**
  for device info, clipboard, notifications, media, apps, settings, contacts, SMS, calendar,
  location and accessibility/UI control, toolchain management (`toolchains_list/install/remove`,
  `toolchains_update_all`, `toolchains_verify`), storage (`storage_status`, `storage_cleanup`),
  backups (`backup_create/restore/list`), diagnostics (`diagnostics_report`, `diagnostics_export`)
  and `auto_cleanup`. Dangerous actions (`sms_send`, `ui_tap`, `ui_swipe`, `ui_type`) require an
  in-app **Allow once / Allow for this session / Deny** confirmation unless disabled in Settings.
- **Hybrid runtimes and shell** — embedded Python 3.14.8 (Chaquopy/JNI) with `pip` 26.3.1 and
  `setuptools` 84.2.1, a standalone CLI `python`/`python3`, QuickJS-NG 0.18.0, TinyCC 0.9.28, and a
  self-built userland (bash 5.3, GNU coreutils 9.12, sed, gawk, grep, findutils, tar, xz, zstd,
  diffutils, jq, git, curl, wget, OpenSSL/libcurl, ripgrep 16.0.0, GNU make, pkg-config).
  Static tools are compressed and loaded in-process; compiled binaries in app storage run through
  `oc-run` or the Cargo runner because of Android W^X restrictions.
- **On-device pip builds** — `python_pip` supports prebuilt wheels and PEP 517 source builds:
  CPython 3.14.8 headers, Android compiler defaults and `libc++_shared.so` are bundled so C and C++
  extensions can be built and imported. Known sdists that reject Python's Android platform string
  are patched automatically for the build (verified with `psutil` 7.2.2, whose Linux implementation
  builds and imports). Long builds continue as background jobs polled with `python_pip_status`.
- **Downloadable toolchain packs** — heavy compilers stay out of the APK and are installed from
  [ZuzeTt/opencode-local-toolchains](https://github.com/ZuzeTt/opencode-local-toolchains) through
  Settings → Phone tools → Compilers or the MCP tools, with resumable downloads, SHA-256 checks and
  automatic dependencies. Packs are checked for free space, validated after unpacking and smoke
  tested (version command through the installed wrapper); a failed install rolls back to the
  previous state. The Compilers screen and `storage_status` show free space, pack/download/cache
  sizes, and can clear pip, uv, Cargo, Go and download caches without touching installed packs.
  All packs are loaded in-process through `libtool_loader.so`.

### Available toolchain packs

| Pack | Version | Contents | Download |
| --- | --- | --- | --- |
| `clang` | `23.1.8-6` | Clang/LLVM 23.1.8 + LLD, binutils, NDK r30 API 37 sysroot | 41.4 MiB |
| `gcc` | `1.1` | GCC-compatible driver aliases (`gcc`, `g++`) backed by Clang | <1 KiB |
| `rust` | `1.100.1-3` | Rust 1.100.1 (`rustc`, `cargo`, std) | 57.9 MiB |
| `rust-tools` | `1.100.1-3` | `rustfmt`, `clippy`, `rustdoc`, `rust-analyzer` | 16.4 MiB |
| `build-tools` | `1.4` | CMake 4.5.2, Ninja 1.13.2, Meson 1.13.0, m4, Perl, Autotools | 14.2 MiB |
| `go-tools` | `1.3` | Go 1.27.5, `gofmt`, `gh` 2.108.0, `shfmt` 3.15.0, delve 1.28.0 | 44.8 MiB |
| `debug-tools` | `1.2` | LLDB 23.1.8, `lldb-server`, GNU GDB 18.1 | 8.6 MiB |
| `media-tools` | `1.1` | FFmpeg/ffprobe 9.1, Tesseract 5.5.6, ImageMagick 7.1.2-38 | 20.2 MiB |
| `doc-tools` | `1.2` | qpdf 12.4.4, poppler-utils 26.12.0, pandoc 3.15 | 37.1 MiB |
| `shell-tools` | `1.2` | ShellCheck 0.12.0 | 3.6 MiB |
| `nodejs` | `1.0` | Node.js 24.24.0 LTS, npm 12.2.3, npx, corepack; bundled runtime libs | 26.4 MiB |

`gcc`/`g++` are GCC-compatible Clang driver commands, not GNU GCC. `-static` requests are
translated to dynamic linking with a warning because bionic does not provide a static libc.

- **PC → phone sync** — optional one-way sync pulls the PC's OpenCode config files (text files up
  to 1 MiB), default-location skills and provider credentials over the paired API in the
  background. Binaries, media and large files are skipped. The phone stays fully usable when the
  PC is offline.
- **Built-in updates** — Settings → Updates checks GitHub Releases on demand, downloads the next
  APK with progress, verifies SHA-256/package/signature and hands it to Android's system installer
  with data preserved. The startup check is **off by default** (no background update requests);
  an optional toggle enables one throttled check at launch.
- **Diagnostics and release tooling** — Settings → Phone tools → **Generate diagnostics report**
  (or `android_diagnostics_report`) writes a local text report with version/device/memory/storage,
  toolchain state and redacted log tails. Maintainers can build, check, sign, tag and publish a
  release with one local command: `scripts/release-local.sh <version> <versionCode>`.

## Install and update

Requirements: Android 13 or newer on an arm64 device.

1. Download `OpenCode-Local-0.9.15-local.14-arm64.apk` from the
   [release page](https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.14).
2. Install it over the previous version, preferably from **Settings → Updates** inside the app
   (available since `0.9.15-local.1`). If you are still on `0.9.11-local.25`, install `.1` or newer
   manually once, then use the built-in updater.
3. From a computer:

   ```sh
   adb install -r OpenCode-Local-0.9.15-local.14-arm64.apk
   ```

**Do not uninstall the app if you want to keep sessions, keys and synced configuration.**
Uninstalling clears private app storage; in-place updates preserve it. Every release is signed with
the same release key and v3 rotation lineage.

On first launch the local server starts under a foreground notification and the app connects to it
automatically. Free models work without an account; connect providers under Settings → Connections.
PC sync is optional: Settings → PC Sync → Connect a PC.

## Build from source

Prerequisites: Linux host, JDK 21, Android SDK platform 37.1 and build-tools 37.0.0, NDK r28c
(`28.2.13676358`), Zig 0.17.1, stable Rust with the `aarch64-linux-android` target, host
`python3.14`, plus clang, cmake, make, perl, patch, curl, git and zstd.

```sh
scripts/fetch-native.sh          # build native payloads from source (gitignored)
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.15-local.14 OC_VERSION_CODE=39 ./gradlew :app:assembleRelease -x lint
cd .. && scripts/sign-release.sh # sign with keystore/release.p12 + rotation.lin
```

For a complete local release (checks → build → sign → verify → tag → GitHub Release), use
`scripts/release-local.sh 0.9.15-local.14 39` (see [docs/BUILDING.md](docs/BUILDING.md#publishing-a-release)).

Native payloads and APKs are not committed to git; outputs land under
`android/app/build/outputs/apk/`. Release signing material lives in the gitignored `keystore/`
directory and must be backed up. Full instructions, the release checklist and the test matrix are
in [docs/BUILDING.md](docs/BUILDING.md).

There are no GitHub Actions workflows in this fork; builds, checks and releases are run locally
with `android/scripts/check.sh` and the commands above.

## Privacy and safety

- The local server listens only on `127.0.0.1` and stores data in private app storage.
- The Android MCP bridge is protected by a per-install random bearer token.
- PC sync is strictly one-way (PC → phone); secret values are never logged.
- Dangerous phone tools pass through the in-app confirmation gate by default.
- Android runtime permissions and service access (notifications, accessibility) still apply and
  are requested as needed.

## Known limitations

- Only `arm64-v8a` on Android 13+ is supported.
- Uninstalling removes sessions and keys; keep a backup of the release keystore for future updates.
- While a session, pip job, toolchain install or PC sync is active in the background, the local
  server stays running; otherwise it stops after the 30 s grace period.
- The foreground server remains the largest memory cost (~200–215 MB PSS after idle GC on the test phone).
- PC sync copies textual configs up to 1 MiB and default-location skills only; binaries, media and
  project-local skills of other PC projects are skipped.
- `gcc`/`g++` are Clang driver aliases, not GNU GCC; `-static` links dynamically with a warning.
- Some Python packages do not support Android (for example, `psutil` currently stops on its own
  `platform android is not supported` check).
- While the local server is running, the file-backed loader keeps a ~160 MB unlinked temporary file in app temp storage (freed when the server stops; falls back to memfd when unavailable).
- Node.js/npm are not bundled. Server plugins or MCP commands that require them need a native
  replacement or a separate pack.
- Remote model-catalog refresh and server self-update are disabled to save power; models are
  bundled and the app has its own updater.

## Documentation

- [Documentation index](docs/README.md)
- [Build, signing and testing](docs/BUILDING.md)
- [Agent tools, runtimes and toolchain packs](docs/TOOLS_AND_TOOLCHAINS.md)
- [Architecture](docs/ARCHITECTURE.md)
- [PC → phone sync](docs/PC_SYNC.md)
- [Troubleshooting](docs/TROUBLESHOOTING.md)
- [Release verification log](docs/VERIFICATION.md)
- [Changelog](docs/CHANGELOG.md)
- [Maintainer notes](docs/MAINTAINERS.md)

## Provenance and licence

OpenCode Local is MIT-licensed. Bundled components are built from source; third-party licences,
corresponding-source links and the GPL/LGPL written offer are in
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) and [`docs/licenses/`](docs/licenses/). The server
is built from OpenCode 2.6.7 with
[bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic) patches. TinyCC sysroot
headers and CRT come from Termux `ndk-sysroot`; Chaquopy/CPython, AndroidX and WebRTC/Jingle remain
Maven artifacts.
