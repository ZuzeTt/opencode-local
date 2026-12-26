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
| [VERIFICATION.md](VERIFICATION.md) | Detailed on-device verification log for every build, including `.20` ThinLTO/packs/Python CLI/make/pkg-config/TCC/cleanup and `.21` pip/pytest command + TCC re-extraction fixes. |
| [CHANGELOG.md](CHANGELOG.md) | Every local build from `0.9.11-local` through `0.9.15-local.9` with what was verified. |
| [licenses/](licenses/) + [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) | Third-party components, license texts, corresponding-source links and written offer (GPL/LGPL compliance). |

## Current state (as of 2026‑12‑26)

- Latest local version: **`0.9.15-local.9`** (versionCode 34), base upstream `android/v0.9.15`.
  APK `OpenCode-Local-0.9.15-local.9-arm64.apk`: 114,580,895 bytes (~109 MiB), SHA-256 `7804d16662bf9328f7fb2f76f29204cf123fc47242ad93f377aeafcf75136a21`.
- **`0.9.15-local.9` changes:** server idle-power tuning (`BUN_GC_TIMER_INTERVAL=60000`, `BUN_IDLE_GC_SECONDS=60,300,900`, `BUN_JSC_useConcurrentJIT=0`, `MIMALLOC_PURGE_DELAY=30000`, `OPENCODE_DISABLE_MODELS_FETCH=1`, `OPENCODE_DISABLE_AUTOUPDATE=1`) and background idle shutdown of the local server + foreground service after ~30 s when no session/pip/toolchain/PC-sync job is active; port preserved in prefs; see CHANGELOG for before/after measurements.
- **`0.9.15-local.8` changes:** APK bundles NDK r28c `libc++_shared.so` (`build-python-cli.sh` copies/strips
  it into `jniLibs/arm64-v8a/`), fixing in-process `python_run` imports of C++ pip extensions
  (`ujson` verified). `python_pip` returns `{"running":true,"job":"...","status":"running"}` after
  ~30 s for long builds; new `python_pip_status(job=...)` returns running/elapsed or the final pip
  JSON; pip continues in background; default timeout 600 s, max 3600 s.
- **`0.9.15-local.7` changes:** pip source builds work in embedded and CLI Python: `python_pip` no longer
  forces `--only-binary=:all:`, embedded `sys.executable` points to the standalone CLI Python for
  build-isolation hooks, pip runner scripts have `.py` symlinks, CPython 3.14.8 Android headers are
  extracted from `toolchains/python-include.zip` into `include/python3.14`, and
  `oc_android_site.py`/`.pth` + `opencode_python.py` fix Chaquopy's host sysconfig paths and export
  clang/ar/ranlib/CFLAGS/LDSHARED defaults (`-O3 -DNDEBUG`). Verified with `markupsafe` sdist.
- **`0.9.15-local.6` changes:** `libtool_loader.so` reports the multicall wrapper path for
  `/proc/self/exe` (via exported `readlink`/`readlinkat`), normalises `argv[0]` and exports
  `OC_PROGRAM_NAME`/`OC_PROGRAM_PATH` (fixes Perl `$^X` in OpenSSL Makefiles);
  `ToolEnvironment` exports `OPENCODE_DNS_SEARCH` next to `OPENCODE_DNS_SERVERS`. Packs: Clang
  `23.1.8-6` adds `ld`/`aarch64-linux-android-ld` → LLD GNU driver (`-print-prog-name=ld` absolute
  path); build-tools `1.4` adds CMake `share/cmake-4.5/Templates/` for CPack; go-tools `1.3` pure-Go
  resolver reads `OPENCODE_DNS_SERVERS`/`OPENCODE_DNS_SEARCH` (no `/etc/resolv.conf` needed) and
  `os.Executable()` honours `OC_PROGRAM_PATH`; `gh`/`shfmt`/`dlv` rebuilt with patched stdlib.
- **`0.9.15-local.5` changes:** new `liboc_exec_shim.so` injected via `LD_PRELOAD` into all
  app-spawned processes (mksh, Python, Perl, dynamic CLI) — emulates `execve/execvp/execvpe/execl/
  posix_spawn*/fexecve` for app-private ELF/scripts and maps `/tmp`/`/bin`/`/usr/bin`; static
  coreutils `env`/`touch` etc. rebuilt with exec-fallback wrappers and executable-bit/access
  compatibility; `bash`/coreutils both include `oc_path_shim.c`; shell chain verified for mksh,
  `env`, `make`, `oc-run`, Python/Perl-style posix_spawn/execvp.
- **`0.9.15-local.4` changes:** patched bundled Bash `shell_execve` EACCES fallback (scripts via
  APK `OpenCode-Local-0.9.15-local.4-arm64.apk`: 113,671,347 bytes (~108 MiB), SHA-256 `c0562bdcb4e6f8bad921119b25ba1e361edaf921630dff444735f4b82a271a14`.
  interpreter/bash, ELF via `oc-run`, text scripts via bash); `oc-run` recognises `#!` scripts;
  `libcli_loader.so` adds `SHELL=$SHELL` to `make` args so recipes use patched Bash; Bash and
  coreutils static payloads link `scripts/patches/oc_path_shim.c` (`--wrap=open/stat/...` mapping
  `/tmp`→`TMPDIR`, `/bin`→`/system/bin`, `/usr/bin`→`OPENCODE_BIN`); `TOOL_ENVIRONMENT` exports
  `OPENCODE_BIN`; Compilers UI shows **Update** for installed packs with newer manifest version.
  Shell-verified: Bash redirection `> /tmp/file`, `touch /tmp/...`, `mktemp /tmp/...`, direct script
  execution via patched Bash, `make` recipe executing non-executable `scripts/build.sh` through
  `SHELL=/.../bash`, `oc-run ./sc.sh` executing `#!` scripts.
- **`0.9.15-local.3` changes:** `libtool_loader.so` runs `oc-run`/`oc-runner` dynamic PIEs via a
  `/system/bin/linker64` child using a memfd copy (fixes local-exec TLS `.tdata`; argv0 basename
  preserved via a short-lived TMPDIR symlink); adds libc path shims (`/tmp`→`$TMPDIR`,
  `/bin`→`/system/bin`, `/usr/bin`→`local-opencode/bin`) and default `TMPDIR/HOME/LANG/LC_ALL`;
  `ToolEnvironment`/`TccRuntime`/`CliRuntimes` share `LANG=C.UTF-8`, `LC_ALL=C.UTF-8`, `PATH`,
  `HOME`, `TMPDIR`. Clang pack `23.1.8-5` (`clang-23.1.8-5-arm64.zip`, 65,157,201 bytes,
  SHA-256 `70860ae3e8b20f3c36fec2c9cf7ffbaef1c9ce36c9d6040dd94ae8a52c11c68d`) defaults to
  `aarch64-linux-android37`, uses NDK 30 headers/API36 libs mapped to API37, bundles
  `oc_compat.h`/`liboc_compat.a` (`pthread_cancel*` stubs → `ENOSYS`, `program_invocation_*`,
  `gnu_get_libc_version`), `-lrt/-lpthread/-lutil/-lcrypt/-lnsl/-lsocket/-lresolv` linker scripts,
  `-static`→dynamic warning translation, and a wrapper script for `clang/clang++/cc/c++/gcc/g++`
  and triple aliases. GCC pack updated to `1.1` (`gcc-1.1-arm64.zip`, 426 bytes, SHA-256
  `488eb3f8f73c10274a8628bddf918500f67da5fec29d29bedde8959515d116c6`; wrapper-based gcc/g++).
  APK `OpenCode-Local-0.9.15-local.3-arm64.apk`: 113,708,211 bytes, SHA-256
  `62a448ba6d5317c26eff258971fd6613fd356b53b9c12f590479b1124aec0ff0`; installed with
  `adb install -r` over `.2` preserving firstInstallTime/data.
- **`0.9.15-local.2` changes:** parallel single-flight toolchain installs with transitive
  dependencies, per-pack background progress/completion notifications, cascade removal, and the
  initial GCC-compatible pack. Phone updated in place from `.1` → `.2` via Settings → Updates,
  preserving `firstInstallTime` and data/sessions.
- **`0.9.15-local.1` changes:** Settings → Updates with GitHub Releases check (full version
  comparison: main semver then local counter), resumable APK download, SHA-256/package/signature/
  actual-versionCode validation, `PackageInstaller` install flow, available/progress/ready
  notifications, and permission links; installed on phone via `adb install -r` over
  `0.9.11-local.25` preserving data.
- **`.25` changes (published):** `run_static` maps ET_EXEC at fixed vaddrs, computes AT_PHDR,
  zeroes GPRs before entry (fixes static glibc atexit crash from loader x0 as rtld_fini), 8MB
  static stack; `media-tools` 1.1 (`media-tools-1.1-arm64.zip`, 34,440,570 bytes, SHA-256
  `8359b911f51ee917a54e476cce9f79ca9f98de332dd10e2ef951d46f51f618dc`), `doc-tools` 1.1
  (`doc-tools-1.1-arm64.zip`, 58,532,503 bytes, SHA-256
  `bb7154fa1a80a2e904881908cd2e4b99efc2ef78aefeaad07f73e7a7e6c5d083`), `shell-tools` 1.1
  (`shell-tools-1.1-arm64.zip`, 2,235,021 bytes, SHA-256
  `ae9c02f9190f1596a779b16a6c711e4982466522ce428c0073c7720fb16e032a`); all verified on phone.
- **`.24` changes (published):** `tool_loader.c` detects Go ELF (`.gopclntab`/`.note.go.buildid`),
  maps Go PIE via `android_dlopen_ext`, reads e_entry from file, enters Go `rt0` with a Linux-style
  stack frame on the current pthread stack (fixes `runtime/cgo: bad stack bounds`); `oc-run`
  auto-detects Go binaries. `go-tools` 1.2 published (`go-tools-1.2-arm64.zip`, 84,334,681 bytes,
  SHA-256 `39f76cc034c6cb1e18054407b476eb7e9e2f45b97ee930459c39c1f9021702ce`) with Go wrapper
  (`-toolexec`/`-exec=oc-run`, `go tool` interception, `OC_GO_EXEC_WRAPPER` vet patch).
- **`.23` changes (published):** `libtool_loader.so` `type=script` + `interpreter=` support;
  placeholder expansion for unpacked pack text files; `build-tools` 1.3 pack published in
  `ZuzeTt/opencode-local-toolchains` (`build-tools-1.3-arm64.zip`, 23,944,471 bytes, SHA-256
  `a9402c7efe0dbfd3106ba28767000fada7f7e31a28e80a5eebc7298ee358499f`), verified on phone: CMake
  configure/build/run, Meson setup/build/run, autoreconf/configure/make/run, libtoolize.
- **`.22` changes (published):** Android MCP tools `toolchains_list` / `toolchains_install` /
  `toolchains_remove` (visible as `android_toolchains_*`): list packs with version/size/requires/
  installed state/progress, start background install by id (synchronous busy mark, auto deps, poll
  list), remove packs. `ToolchainManager` disables HTTP caching (`useCaches=false`,
  `Cache-Control: no-cache`) so newly pushed manifests/assets appear immediately; first staged pack
  `rust-tools` 1.100.1-3 published in `ZuzeTt/opencode-local-toolchains` (`rust-tools-1.100.1-arm64.zip`,
  25,023,031 bytes, SHA-256 `0a2fa689a5dfa9704b1313578754c3ae3debae5ed64cae47d8367f61fd662451`)
  built with `-O3`/ThinLTO; patches 0016 (tool LLVM libdir) and 0017 (`OC_CLIPPY_DRIVER`), cargo-fmt
  `RUSTFMT` env.
- **`.21` changes (published):** `local-opencode/bin` now contains `pip`, `pip3`, `pip3.14`
  symlinks to `libpython_cli.so`; the launcher dispatches those names to `python -m pip` and syncs
  console scripts from `PYTHONHOME/bin` and `workspace/.pydeps/bin` into `local-opencode/bin`.
  `CliRuntimes.syncPythonConsoleScripts` runs at server start and after `python_pip`, so packages
  installed via the MCP `python_pip` tool (target `.pydeps`, scripts under `.pydeps/bin`) and via
  CLI `python -m pip` both get working commands (`pytest`, `py.test`, ...). TinyCC runtime marker
  bumped `.ready-v2` → `.ready-v3`; existing `.ready-v2` installs re-extract the patched
  `limits.h`/`math.h`/`uchar.h` on next app start.
- **`.20` changes (published):** toolchain packs rebuilt in `ZuzeTt/opencode-local-toolchains`
  (commit `60cf813`): Clang `23.1.8-2` with `-DLLVM_ENABLE_LTO=Thin` (`clang-23.1.8-arm64.zip`,
  63,198,211 bytes, SHA-256
  `5663439159b6354c9325ad915bf5cc4695fd8486947c066f1632d505edf4c99f`) and Rust `1.100.1-3` with
  `[rust] lto = "thin"` (`rust-1.100.1-arm64.zip`, 86,489,560 bytes, SHA-256
  `f584f810e50e983743ebfc95d49522b4d5902bd2991b58d5e0946cbc4a34ab5e`, driver
  `librustc_driver-07bf6a22b5260a09.so`); `ToolchainManager` auto-installs/updates `requires`
  packs (Rust → Clang), deletes cached zip/part downloads after install/remove; Compilers screen
  is one grey card with one row per pack (title, version/size or installed/size, trailing
  download/remove action), no descriptions/licences/headers/footers. Standalone Python CLI:
  `libpython_cli.so` launcher + `PythonCliRuntime` extracting Chaquopy `.imy` assets to
  `files/local-opencode/python`, memfd `dlopen` interposer for `lib-dynload` extension modules,
  pip console-script symlink dispatch (`pytest` works), `python_run` persistent globals and
  600 s timeout. Static musl GNU make 4.4.1 and pkgconf 2.5.1 added to `libcli_payloads.so`
  (21 payloads, 132 aliases, 3,799,837 bytes) and `userland-map.txt`; `rg` symlink; TCC runtime
  header fixes for `limits.h`/`math.h`/`uchar.h`; `Userland` cleans stale `bin`/`ul-libs` symlinks
  at startup. Docs/READMEs/notices updated to `.20`.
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
- Latest published release: **`v0.9.11-local.25`**,
  <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.25>, APK
  `OpenCode-Local-0.9.11-local.25-arm64.apk` (113,658,946 bytes, SHA-256 `3ec2a16ebc5c98edc927702b8712af95ea040e9c4eda6b224489fa6425dc6732`).
  Previous published release: `v0.9.11-local.24` (versionCode 24), APK
  `OpenCode-Local-0.9.11-local.24-arm64.apk` (113,658,946 bytes, SHA-256
  `30aade74d37a09df4de45f7f9336b2a3724a60b734307babc743d8b5a9a1ee76`). Older:
  `v0.9.11-local.23` (versionCode 23, APK 113,654,850 bytes, SHA-256
  `5e4aec1b0c6013b4da83fd85dad976b53eab8fe545bdd4cc949a151560c122df`).
- Bundled server: self-built OpenCode **2.6.7** native bionic aarch64 (raw payload 158,992,648
  bytes), running on `127.0.0.1:4096` under the app's UID in a foreground service
  (`LocalServerService`). Since `.17` the payload is stored zstd-compressed in
  `libopencode_server_payload.so` (46,504,634-byte container); `libopencode_server.so` is a ~59 KB
  loader stub that decompresses into a `memfd` and loads it with
  `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`, calling the entry `main` directly without
  `execve`. Static musl CLI tools (21 payloads, 132 aliases) are compressed in
  `libcli_payloads.so` (3,799,837-byte container) and started in-process by `libcli_loader.so`.
  Other self-built userland/network libs/TinyCC/QuickJS/ripgrep live in `jniLibs/arm64-v8a`;
  Chaquopy/CPython 3.14, AndroidX and WebRTC/Jingle remain Maven artifacts.
- PC sync: user's real PC setup (global config `/home/akula/.config/opencode`, ~57 textual files,
  10 skills, 6 credentials) syncs in ~10–15 s over the `opencode pair --remote` OpenTunnel with
  live progress. Phone stays fully usable when the PC is off. `PcSync` now has pure credential
  planning helpers + 24 unit tests (`PcSyncTests`).
- GitHub: <https://github.com/ZuzeTt/opencode-local> (`main` branch, orphan single-commit history
  because the local clone was shallow/filtered; latest published release `v0.9.11-local.25`,
  previous `v0.9.11-local.24`). The fork is Android-only since `.18` (`ios/` removed).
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
   Release `v0.9.11-local.25` is published (latest; previous `v0.9.11-local.24`); do not publish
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
