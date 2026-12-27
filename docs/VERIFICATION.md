# Release verification log

This log records on-device verification for OpenCode Local releases. Build/APK metadata and full
change descriptions live in [CHANGELOG.md](CHANGELOG.md); hashes for older releases are kept there
and in GitHub Releases.

## Test environment and policy

- Device used for fork verification: Realme GT Neo 6 (RMX3852), Android 17 / API 37, arm64-v8a.
- The official `ai.opencode.mobilecode` app stayed installed and untouched. The fork is installed
  alongside it as `ai.opencode.mobilecode.local`.
- Release updates are always installed with `adb install -r` using the same package and release
  signing key; `firstInstallTime`, sessions, local database, keys and synced config were preserved.
  Debug builds (`ai.opencode.mobilecode.local.debug`) are installed separately for permission-gate
  testing and removed afterwards.
- Network/tool tests use the phone's local server and MCP bridge; temporary test credentials, adb
  forwards and test files are cleaned up after testing.

## `0.9.15-local.9` — power optimization (versionCode 34)

**Artifact:** `OpenCode-Local-0.9.15-local.9-arm64.apk`, 114,580,895 bytes, SHA-256
`7804d16662bf9328f7fb2f76f29204cf123fc47242ad93f377aeafcf75136a21`, signed with the release key +
v3 rotation lineage. Installed in place over `.8` with `adb install -r`; versionCode 34 /
versionName verified, `firstInstallTime` (2026-12-23 21:32:13) and data/sessions preserved.

**Verified on device:**

- Release build launches, foreground service runs, local server starts on `127.0.0.1:4096` and the
  existing session history loads.
- Idle CPU and memory measurements (`dumpsys meminfo`, `/proc/<pid>/stat` over 10–100 s windows):

  | State | App CPU | Server CPU | App PSS | Server PSS |
  | --- | --- | --- | --- | --- |
  | `.8` foreground idle (baseline) | ~0.6–0.9% | ~1.2–1.7% | ~132 MB | ~244 MB (+29 MB swap) |
  | `.8` background (baseline) | ~0.05–0.1% | ~1.0–1.5% | — | server stayed running |
  | `.9` foreground idle | ~0–0.2% | ~0.9% steady, short GC burst ~3.5% over 10 s at 60 s | ~63–75 MB | ~284 MB after GC |
  | `.9` background after ~40–48 s | ~0.07% | stopped | ~59 MB (+23 MB swap) | stopped |

  In `.8` background the combined app + server PSS was ~390–450 MB and the foreground notification
  stayed; in `.9` both the server process and the notification were gone.

- Background idle shutdown: pressing Home with no active session/pip/toolchain/PC-sync job stopped
  the server process and foreground notification within ~40–48 s. Reopening the app restarted the
  server on the saved port `4096`; event streams reconnected and data was preserved.
- Debug build verified the same shutdown with a non-default port (`45119`) preserved across
  restart, and verified that active-session/pip/toolchain/PC-sync guards keep the server alive.
- Standalone server tests: default idle ~3.05% CPU vs tuned ~0.45–0.9% CPU; fresh PSS
  ~160–169 MB. Server power env values are in [ARCHITECTURE.md](ARCHITECTURE.md).

## `0.9.15-local.8` — C++ extensions + background pip jobs (versionCode 33)

**Artifact:** `OpenCode-Local-0.9.15-local.8-arm64.apk`, 114,576,799 bytes, SHA-256
`584e146fc4ae06e2aa9f86a64497f62baa3fe76b2d8498ed5f2fc21a95a9aec4`.

- Bundled NDK r28c `libc++_shared.so` in `jniLibs/arm64-v8a/` so C++ pip extensions load in
  in-process `python_run` as well as CLI Python.
- Verified on phone: `ujson` 6.1.0 sdist built and imported in `python_run` (`ujson.dumps` works).
- A 44 s pip build returned a background job after ~30 s and completed through
  `python_pip_status` polling. Default timeout 600 s / max 3600 s verified.
- Installed in place over `.7`; debug/test artifacts cleaned up afterwards.

## `0.9.15-local.7` — pip source builds (versionCode 32)

**Artifact:** `OpenCode-Local-0.9.15-local.7-arm64.apk`, 114,175,315 bytes, SHA-256
`8187688f15f2b07ad0337cabe0d77abf1b37351ba318dffa96dbe8c79af5d6ed`.

- `python_pip` builds sdists with PEP 517 build isolation instead of forcing `--only-binary=:all:`.
  Embedded `sys.executable` points to the standalone CLI Python for hook subprocesses; pip runner
  symlinks, CPython 3.14.8 Android headers, `oc_android_site.py`/`.pth` sysconfig fixes and compiler
  environment exports were verified.
- Verified on phone: `markupsafe` sdist produced a `cp314-android_24_arm64_v8a` wheel and the
  compiled `_speedups` extension imported. Installed in place over `.6`, data preserved.

## `0.9.15-local.6` — loader identity, `ld`, CMake Templates and Go DNS (versionCode 31)

**Artifact:** `OpenCode-Local-0.9.15-local.6-arm64.apk`, 113,683,713 bytes, SHA-256
`e488992dfcbff3eda72258d5a0766ba73ac78e643635446a4c794845a58fa0ec`.

- `libtool_loader.so` reports the multicall wrapper path for `/proc/self/exe`, normalizes `argv[0]`
  and exports `OC_PROGRAM_NAME`/`OC_PROGRAM_PATH`, fixing Perl `$^X` in OpenSSL Makefiles;
  `ToolEnvironment` exports `OPENCODE_DNS_SEARCH` alongside `OPENCODE_DNS_SERVERS`.
- Pack updates verified: Clang `23.1.8-6` adds `ld`/`aarch64-linux-android-ld` through LLD's GNU
  driver (`-print-prog-name=ld` returns an absolute path); build-tools `1.4` bundles CMake
  `Templates/` for CPack; go-tools `1.3` reads `OPENCODE_DNS_SERVERS`/`OPENCODE_DNS_SEARCH` in its
  patched pure-Go resolver and makes `os.Executable()` honor `OC_PROGRAM_PATH`.
- Installed in place over `.5`, data preserved.

## Earlier `0.9.15-local` releases

| Release | versionCode | Verified behaviour |
| --- | --- | --- |
| `0.9.15-local.5` | 30 | `liboc_exec_shim.so` injected via `LD_PRELOAD` for all app-spawned processes; emulated exec/spawn and `/tmp`/`/bin`/`/usr/bin` mapping; static coreutils/bmake exec fallback; verified `/system/bin/sh -c './sc.sh'`, `make SHELL=/bin/sh`, `env ./tls5`, Python `subprocess`, Perl `system`. |
| `0.9.15-local.4` | 29 | W^X script fallback in bundled Bash, `oc-run` shebang handling, `make` forced to patched Bash, `/tmp` path shim for static bash/coreutils; verified redirections, `touch /tmp/...`, `mktemp /tmp/...`, `make` recipes and `oc-run ./sc.sh`. |
| `0.9.15-local.3` | 28 | `oc-run` TLS `.tdata` fix via `/system/bin/linker64` + memfd; loader path shim; Clang `23.1.8-3`/GCC `1.1` compat packs; verified on release app. |
| `0.9.15-local.2` | 27 | Parallel background toolchain downloads with dependency staging, cascading removal and GCC-compatible pack; verified through Settings. |
| `0.9.15-local.1` | 26 | Reset local counter on upstream `android/v0.9.15`; in-app updater verified: GitHub release check, progress, SHA-256/package/signature verification and system installer handoff with data preserved. |

Hashes and full descriptions for these releases are in [CHANGELOG.md](CHANGELOG.md).

## Earlier `0.9.11-local` releases

| Release | versionCode | Verified highlights |
| --- | --- | --- |
| `.25` | 25 | `media-tools` 1.1 (ffmpeg/ffprobe, ImageMagick, Tesseract eng/rus/OCR), `doc-tools` 1.2 (qpdf, poppler, pandoc), `shell-tools` 1.2 (ShellCheck); static ET_EXEC loader mapping; installed in place. |
| `.24` | 24 | `go-tools` 1.2 (Go 1.27.5, `gh`, `shfmt`, `dlv`); verified `go build` + `oc-run`, `go run`, cgo, DNS lookup, `go test`, `go vet` on phone. |
| `.23` | 23 | `build-tools` 1.3 (CMake, Ninja, Meson, m4, Perl, Autoconf, Automake, Libtool); verified CMake/Meson/Autotools sample projects and libtoolize. |
| `.22` | 22 | MCP `toolchains_list/install/remove` bridge; `rust-tools` 1.100.1-3 (`rustfmt`, clippy, rustdoc, rust-analyzer) verified on phone. |
| `.21` | 21 | `pip`/`pip3`/`pip3.14` commands in PATH; `pytest` console scripts from `.pydeps`; TCC `.ready-v3` marker re-extraction verified. |
| `.20` | 20 | ThinLTO Clang/Rust packs, automatic dependencies, standalone Python CLI, `make`/`pkg-config`, 600 s `python_run` timeout, stale symlink cleanup; extensive debug/release checks. |
| `.19` | 19 | First downloadable Clang/Rust packs in the release app; Rust/Cargo build scripts, proc macros, crates.io and C dependencies through `oc-run`. |
| `.18` | 18 | Confirmation gate narrowed to `sms_send`/`ui_tap`/`ui_swipe`/`ui_type` with Allow once/Allow for session/Deny; background dialog verified with debug build; Android-only cleanup. |
| `.17` | 17 | Zstd in-memory server/CLI loaders, release signing key + v3 rotation lineage (in-place update over debug-signed `.16`), 24 `PcSyncTests`. |
| `.16` | 16 | All remaining CLI/runtime binaries self-built from source with LTO; no Termux packages; APK 128,688,189 bytes. |
| `.15` | 15 | Self-built OpenCode server; confirmed `execve` of memfd/app-storage binaries is blocked on Android 17, motivating `.17`'s in-process loaders. |
| `.14` | 14 | Image attachments stored as deduplicated media blobs and exposed as file paths to the model. |
| `.10`–`.13` | 10–13 | Hybrid Python/QuickJS/TinyCC runtimes, GNU userland and pip fixes verified on phone (earlier Termux-based binaries were replaced by self-built ones in `.16`). |
| `.9` | 9 | First Android MCP tools; `android_device_info` and `android_permissions_status` verified via chat. |

## Cross-release checks

- **Data preservation:** every release update verified that app data and session history survived
  `adb install -r` with `firstInstallTime` unchanged.
- **Signing:** release APK signature and v3 rotation lineage checked with `apksigner verify
  --print-certs`; in-place update from debug-signed `.16` to release-key-signed `.17` worked via
  lineage. Later releases use the same release key.
- **Cleanup:** after each device test, the debug package, temporary adb forwards, test files and
  synthetic credentials were removed; the release app was left installed and the official package
  untouched.
- **Known exclusions:** legacy upstream onboarding/live-activity tests (about 18) still assume a
  remote-only Home and are excluded from the fork test gate; full details are in
  [MAINTAINERS.md](MAINTAINERS.md) and [BUILDING.md](BUILDING.md).
