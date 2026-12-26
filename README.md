# OpenCode Local

**English** | [Русский](README.ru.md)

OpenCode Local is a standalone Android fork of the official
[OpenCode Mobile](https://github.com/anomalyco/opencode-mobile) app. It runs the full OpenCode server
**on the phone itself**, keeping the phone as the primary workspace instead of a remote terminal for
a PC. An optional paired PC only feeds it: configs, skills and provider credentials sync to the
phone in the background. The app also ships an in-app Android MCP bridge (34 phone tools), hybrid
scripting runtimes and a self-built native payload.

## Current release: `0.9.15-local.9`

| | |
| --- | --- |
| Version | `0.9.15-local.9` (versionCode 34) |
| APK | `OpenCode-Local-0.9.15-local.9-arm64.apk` — **114,580,895 bytes** |
| SHA-256 | `7804d16662bf9328f7fb2f76f29204cf123fc47242ad93f377aeafcf75136a21` |
| Platform | Android 13+ (API 33), `arm64-v8a` |
| Package | `ai.opencode.mobilecode.local` — installs alongside the official `ai.opencode.mobilecode` |
| Release | <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.9> |
| Maintainer docs | [`docs/local/README.md`](docs/local/README.md) |
| Fork base | upstream `android/v0.9.15` (latest official Android release) |

## Highlights

- **Power optimization: low idle CPU and background server shutdown (`.9`)** — the bundled
  server now runs with Bun's GC timer spaced to 60 s (instead of every 1 s / 30 s), synchronous JSC
  JIT (`BUN_JSC_useConcurrentJIT=0`), and remote model-catalog / self-update checks disabled; this
  cuts idle server CPU roughly in half while retaining periodic memory reclamation. When the app
  is backgrounded and no session, pip job, toolchain install or PC sync is active for ~30 s, the
  local server + foreground service are stopped automatically; reopening the app restarts the
  server on the same port. On the phone this releases the entire server process (~284 MB PSS) and
  its idle CPU while backgrounded (app alone ~59 MB PSS, 0.07% CPU); foreground idle drops from
  ~1.8–2.6% to ~0.9–1.1% CPU (plus a short 60 s GC burst), app PSS ~63–75 MB, server PSS
  ~284 MB after GC (see CHANGELOG).
- **C++ pip extensions + background pip jobs (`.8`)** — the APK now bundles `libc++_shared.so`
  (same stripped NDK r28c runtime as the Clang pack), so C++ extensions built from sdists (e.g.
  `ujson`) import in in-process `python_run` too (previously `dlopen failed: library
  "libc++_shared.so" not found`). `python_pip` returns a running job handle after ~30 s for long
  builds (`{"running":true,"job":"1"}`) and the new `python_pip_status(job=...)` tool polls it
  until completion; pip keeps installing in the background, overall timeout default 600 s / max
  3600 s. Verified on phone: `ujson` 6.1.0 sdist built + imported in `python_run` (`ujson.dumps`
  works); 44 s build returned a job at 30 s and completed via status polling.
- **Pip source builds on the phone (`.7`)** — `python_pip` now builds sdists with PEP 517 build
  isolation instead of forcing `--only-binary=:all:`. Embedded Python uses the standalone CLI
  Python (`local-opencode/bin/python3`) for hook subprocesses; `PythonCliRuntime` extracts CPython
  3.14.8 headers (`scripts/build-python-headers.sh` → `assets/toolchains/python-include.zip`),
  materialises `__pip-runner__.py` / `_in_process.py` symlinks for Chaquopy's sourceless pip, and
  installs `oc_android_site.py` + `.pth` fixing build-host sysconfig paths; `ToolEnvironment`
  exports Android clang/ar/ranlib/CFLAGS/LDSHARED defaults (`-O3 -DNDEBUG`). Verified on phone with
  `markupsafe` sdist → native `cp314-android_24_arm64_v8a` wheel + compiled `_speedups` import.
- **Loader identity, `ld` alias, CMake Templates and Go DNS (`.6`)** — `libtool_loader.so` now
  interposes `readlink`/`readlinkat` for `/proc/self/exe`, passes the multicall wrapper path as
  `argv[0]` and exports `OC_PROGRAM_NAME`/`OC_PROGRAM_PATH`, so Perl `$^X` is the wrapper (not
  `libtool_loader.so`) and OpenSSL Makefiles work. Toolchain packs: Clang `23.1.8-6` adds `ld` /
  `aarch64-linux-android-ld` via LLD GNU driver (`-print-prog-name=ld` resolves to an absolute
  path); build-tools `1.4` bundles CMake `Templates/` for CPack; go-tools `1.3` patches Go's pure
  resolver to use `OPENCODE_DNS_SERVERS`/`OPENCODE_DNS_SEARCH` (plus `OPENCODE_DNS_SEARCH` in
  `ToolEnvironment`) and makes `os.Executable()` honor `OC_PROGRAM_PATH`.
- **LD_PRELOAD exec/path shim for every child process (`.5`)** — new `liboc_exec_shim.so` is
  injected via `LD_PRELOAD` into app-spawned processes (mksh, Python, Perl, dynamic CLI): it
  emulates `execve/execvp/execvpe/execl*/posix_spawn*/fexecve` for app-private targets (ELF→
  `oc-run`, `#!`/text scripts→interpreter) and maps `/tmp`→`$TMPDIR`, `/bin`→`/system/bin`,
  `/usr/bin`→`$OPENCODE_BIN`. Static coreutils (incl. `env`) now also has exec fallback wrappers
  and execute-bit/access compatibility; `/system/bin/sh -c './sc.sh'`, `make SHELL=/bin/sh`,
  `env ./tls5`, `python3 subprocess.run(['./tls5'])`, `perl system('./sc.sh')` work without relying
  on bash.
- **W^X script execution and `/tmp` for static userland (`.4`)** — bundled Bash now falls back
  on Android's `execve` EACCES: `#!` scripts run through their interpreter (mapping `/bin/sh`→bash,
  `/usr/bin/env`→PATH), ELF binaries in the workspace run through `oc-run`, and text scripts run via
  Bash; `oc-run` itself also recognises `#!` scripts. `make` recipes are forced to use the patched
  bundled Bash via a `SHELL=...` argument (`libcli_loader.so`), and `logger`/`oc-run` link static
  userland Bash + coreutils with a path shim (`/tmp`→`$TMPDIR`, `/bin`→`/system/bin`,
  `/usr/bin`→`local-opencode/bin`) so `touch /tmp/...`, redirections and `mktemp /tmp/...` work
  for the app UID. `OPENCODE_BIN` is exported with the unified env. Toolchain rows show **Update**
  for installed packs whose manifest version changed (e.g. Clang `23.1.8-2` → `23.1.8-3`).
- **Loader TLS/path shim and clang compat layer (`.3`)** — `oc-run` now runs dynamic PIE programs
  through `/system/bin/linker64` in a child with a memfd copy, fixing non-zero `__thread` `.tdata`
  initialization; static/ET_EXEC and Go paths stay as before. `libtool_loader.so` maps `/tmp` →
  `$TMPDIR`, `/bin` → `/system/bin`, `/usr/bin` → `local-opencode/bin` for dynamic pack tools and
  sets default `TMPDIR`/`HOME`/`LANG`/`LC_ALL`. Clang pack **23.1.8-5** (65,157,201 bytes, SHA-256
  `70860ae3e8b20f3c36fec2c9cf7ffbaef1c9ce36c9d6040dd94ae8a52c11c68d`) defaults to `aarch64-linux-android37`, bundles bionic/glibc compat
  (`pthread_cancel*` stubs returning `ENOSYS`, `program_invocation_*`, `gnu_get_libc_version`,
  `-lrt/-lpthread/-lutil/-lcrypt/-lnsl/-lsocket/-lresolv` link scripts), warning-translates
  `-static` to dynamic, and exposes `gcc`/`g++` through the wrapper; GCC pack **1.1**
  (`488eb3f8f73c10274a8628bddf918500f67da5fec29d29bedde8959515d116c6`) follows.
- **Background toolchain installs, deeper dependencies and GCC pack (`.2`)** — Settings →
  Compilers now downloads the tapped pack and all transitive dependencies in parallel (each
  unpacks in its own staging dir and commits after dependencies succeed), keeps downloading in the
  background with per-pack progress/completion notifications, and cascades removal: removing a
  dependency removes every installed pack that depends on it. Adds the tiny `gcc` pack (`gcc`,
  `g++`, `gcc-ar`, `gcc-ranlib`) as a GCC-compatible Clang driver mode; installs `clang`
  automatically.
- **In-app app updates (`0.9.15-local.1`)** — Settings → Updates checks the fork's
  GitHub Releases, downloads the next APK with progress, verifies SHA-256/package/signature, and
  hands it to Android's system installer with data preserved. Shows an available-update badge,
  notification alerts and ongoing download-progress notifications, with links to grant install
  and notification permissions when needed.
- **On-device OpenCode 2.6.7 server** — self-built `libopencode_server.so` on `127.0.0.1`, with a
  private HOME, XDG dirs and workspace, a random per-install Basic-auth password, and a foreground
  service that keeps it alive in the background.
- **Background PC → phone sync** — optional pairing pulls config files, skills and provider
  credentials from a PC over its authenticated API. The flow is one-way; binaries, media and files
  over 1 MB are skipped, and the local Home always stays primary. If the PC is off, the phone keeps
  working.
- **Android MCP tools** — an in-app `android` bridge exposes 34 `android_*` tools: device info,
  clipboard, notifications, media, apps, settings, contacts, SMS, calendar, location and
  accessibility UI control. Side-effecting tools go through an **in-app confirmation gate**; since
  `.18` only `sms_send`, `ui_tap`, `ui_swipe` and `ui_type` prompt, with **Allow once / Allow for
  this session / Deny**.
- **Hybrid runtimes** — Python 3.14 through Chaquopy/JNI (with pip), QuickJS-NG 0.18, and TinyCC
  0.9.28 for C code, callable from tools or the shell.
- **Self-built userland** — bash, GNU coreutils, sed, gawk, findutils, tar, xz, zstd, diffutils, jq,
  grep, gzip, bzip2, git, curl, wget, ripgrep, OpenSSL/libcurl; static tools are built with LTO.
- **Custom in-memory zstd loader (`.17`)** — the server is decompressed through `memfd_create` +
  `android_dlopen_ext`, static CLI tools through an in-process ELF loader, using zstd `-22 --ultra`.
  The APK shrinks from 128.7 MB (`.16`) to 113.3 MB (`.17`): −15.4 MB (−11.95%).
- **Dedicated release signing key** — with v3 rotation lineage from the earlier debug key, so `.16`
  installs update in place without losing data.
- **Confirmation gate rework (`.18`)** — narrowed dangerous tools to SMS send and UI tap/swipe/type;
  three-button dialog (Allow once / Allow for this session / Deny) with an in-memory per-tool session
  allowance, plus a Settings → Phone tools toggle (default ON) and Android 14+ full-screen permission
  helper. The gate posts a high-priority notification with `setFullScreenIntent`, handles
  `singleTop`/`onNewIntent` and queues requests, so it appears even when the app is minimized.
- **Android-only repository (`.18`)** — removed the upstream `ios/` tree, the iOS release workflow
  and iOS issue-form options; the fork and its native payloads are Android-only.
- **Media, document and shell packs (`.25`)** — downloadable **`media-tools` 1.1** (FFmpeg 9.1 /
  ffprobe, Tesseract 5.5.6 with eng/rus/osd tessdata, ImageMagick 7.1.2-38 `magick`/`convert`
  + DejaVuSans), **`doc-tools` 1.1** (qpdf 12.4.4, poppler-utils 26.12.0, pandoc 3.15 static) and
  **`shell-tools` 1.1** (ShellCheck 0.12.0 static, patched for Android seccomp). `tool_loader.so`
  now maps static ET_EXEC binaries at fixed vaddrs and zeroes GPRs before entry (static glibc
  `rtld_fini`/atexit works), so `pandoc` and `shellcheck` run via `type=static`.
- **Go tools pack (`.24`)** — downloadable `go-tools` 1.2 pack: **Go 1.27.5** Android arm64
  toolchain (`go`, `gofmt`, cross-built with host bootstrap and Termux Android netlink/pidfd
  patches), **gh 2.108.0**, **shfmt 3.15.0**, **delve 1.28.0** (`dlv`/`delve`). The in-process
  loader now enters Go's PIE `rt0` with a crafted startup stack inside the pthread stack, so Go
  and cgo binaries run from app storage; the `go` wrapper routes `pkg/tool` invocations and
  `go run`/`go test` through `oc-run` (`-toolexec`/`-exec`), and `go vet` honors
  `OC_GO_EXEC_WRAPPER`.
- **Build tools pack (`.23`)** — new downloadable `build-tools` 1.3 pack with **CMake 4.5.2**,
  **Ninja 1.13.2**, **Meson 1.13.0** (wrapper with bundled Android cross file), **m4 1.4.21**,
  **Perl 5.44.0**, **Autoconf 2.73**, **Automake 1.20** and **Libtool 2.6.2** (native tools
  built with `-O3`/ThinLTO; Perl cross-built with perl-cross). `libtool_loader.so` now runs pack
  scripts through `bash`/`python3`/`perl` (`type=script` + `interpreter=`), and
  `ToolchainManager` expands `@PACK@`/`@ROOT@`/`@BIN@` placeholders in unpacked text files so the
  Autotools/Perl scripts are relocatable. CMake fixes: Android libuv backend, Android `qsort_r`
  fallback, `OC_CMAKE_ROOT`/`OC_CMAKE_COMMAND` overrides and no PIE `thread_local` (avoids bionic
  TLS corruption under the in-process loader).
- **MCP toolchain downloads (`.22`)** — new `android_toolchains_list`, `android_toolchains_install`
  and `android_toolchains_remove` MCP tools let the local agent discover, download/install in the
  background (with automatic dependencies) and remove packs itself. First staged pack
  `rust-tools` 1.100.1-3 adds `rustfmt`/`cargo-fmt`, `cargo-clippy`/`clippy-driver`, `rustdoc`,
  `rust-analyzer` and `rust-analyzer-proc-macro-srv` (built with `-O3`/ThinLTO from the same Rust
  tree); manifest/download HTTP caching disabled so fresh packs appear immediately.
- **`.21` fixes** — `pip`/`pip3`/`pip3.14` are now commands in `PATH` out of the box, and console
  scripts such as `pytest` are exposed automatically from both `PYTHONHOME/bin` and
  `workspace/.pydeps/bin` (so `python_pip`/`--target` installs work as commands too). TinyCC runtime
  extraction now uses `.ready-v3`, forcing patched headers to be re-extracted on existing installs
  updated from older releases.
- **Toolchain and runtime polish (`.20`)** — ThinLTO rebuilds of both downloadable compiler packs
  (Clang/LLVM/LLD 23.1.8 with `LLVM_ENABLE_LTO=Thin`, Rust 1.100.1 with `lto = "thin"`), automatic
  toolchain dependency installation (Rust pulls/updates Clang first) and a compact one-card
  Compilers screen. Adds a standalone `python`/`python3` CLI (real separate CPython process,
  extension modules via memfd, `pip`/`pytest` console scripts), persistent `python_run` state with
  a 600 s timeout, GNU make + pkg-config in the userland, `rg` in `PATH`, TCC header fixes, stale
  `bin`/`ul-libs` symlink cleanup and automatic cleanup of cached pack downloads.
- **Downloadable self-built compiler toolchains (`.19`)** — Settings → Phone tools → Compilers
  downloads optional self-built clang/LLD 23.1.8 and Rust 1.100.1 (rustc + cargo + std) packs from
  the separate [`ZuzeTt/opencode-local-toolchains`](https://github.com/ZuzeTt/opencode-local-toolchains)
  repository, verifies SHA-256 and loads them in-process from app-private storage through the tiny
  `libtool_loader.so` stub (Variant A, no `execve` of downloaded code). The in-APK stack is
  untouched; compile C/C++/Rust, use cargo (including build scripts and proc-macros), and run
  produced binaries with `oc-run ./binary`.

## Install / update

Download `OpenCode-Local-0.9.15-local.9-arm64.apk` from the
[release page](https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.9), then install
in place (or update from Settings → Updates inside the app):

```sh
adb install -r OpenCode-Local-0.9.15-local.8-arm64.apk
```

The in-app updater ships starting with `0.9.15-local.1`: if you are on `0.9.15-local.1` or newer,
install `.9` from Settings → Updates. If you are still on `0.9.11-local.25` (no updater yet),
install `.1`+ once manually, then future releases can be installed from Settings → Updates.

Requires Android 13+ on an arm64 device. **Do not uninstall the app if you want to keep sessions and
keys:** uninstalling clears private app storage. In-place updates preserve data.

On first launch the local server starts under the foreground notification and the app connects to
it automatically; free models work without an account, and providers are configured under
Settings → Connections. PC sync is optional: open Settings → PC Sync → Connect a PC.

## Build from source

Prerequisites: JDK 21, Android SDK platform 37.1 and build-tools 37.0.0, NDK r28c, Zig 0.17.1,
stable Rust with the `aarch64-linux-android` target, plus clang, cmake, make, perl, patch, curl and
zstd.

```sh
scripts/fetch-native.sh          # builds all native payloads from source
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.15-local.9 OC_VERSION_CODE=34 ./gradlew :app:assembleRelease -x lint
cd .. && scripts/sign-release.sh # signs with the release key + rotation lineage
```

Native payloads and APKs are not committed to git; build outputs land under
`android/app/build/outputs/apk/`. Signing secrets live in the gitignored `keystore/` directory —
back it up. CI on `main` runs the fast `assembleDebug` + unit-test gate with JDK 21 (native
payloads are not needed there); native payloads are built by `native-payloads.yml` on version tags.
Full instructions: [`docs/local/BUILD_TEST.md`](docs/local/BUILD_TEST.md).

## Privacy and safety

- The server listens only on loopback (`127.0.0.1`) and stores data in private app storage.
- PC sync is strictly one-way (PC → phone); secret values are never logged.
- Dangerous phone tools pass through the in-app Allow once / Allow for this session / Deny gate
  (can be turned off in Settings → Phone tools).
- Android runtime permissions and service access (notifications, accessibility) still apply and are
  requested as needed.

## Provenance and licences

OpenCode Local is MIT-licensed. Its bundled components are self-built from source; installed
libraries and their licences are listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) and
[`docs/local/licenses/`](docs/local/licenses/). GPL/LGPL components come with the corresponding
written offer. Chaquopy/CPython, AndroidX and WebRTC/Jingle remain Maven artifacts. TinyCC's sysroot
headers and CRT come from Termux `ndk-sysroot`; `libopencode_server.so` is built from OpenCode 2.6.7
with [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic) patches. See
[`docs/local/HANDOFF.md`](docs/local/HANDOFF.md).

## Documentation

- [`docs/local/README.md`](docs/local/README.md) — documentation index
- [`docs/local/VERIFICATION.md`](docs/local/VERIFICATION.md) — full on-device verification report
- [`docs/local/CHANGELOG.md`](docs/local/CHANGELOG.md) — release history
- [`docs/local/BUILD_TEST.md`](docs/local/BUILD_TEST.md) — build, signing, release and test guide
- [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md) — Android tools, MCP bridge and runtimes
- [`docs/local/ARCHITECTURE.md`](docs/local/ARCHITECTURE.md) — server, services and app state
- [`docs/local/PC_SYNC.md`](docs/local/PC_SYNC.md) — sync engine and limits
- [`docs/local/TROUBLESHOOTING.md`](docs/local/TROUBLESHOOTING.md) — known issues and fixes
- [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) — third-party licences

## Known limitations

- Only `arm64-v8a` is supported.
- State lives in private storage; uninstalling removes sessions and keys.
- Background work depends on the foreground service notification.
- PC sync skips binaries, media and files over 1 MB, and copies only the PC's default config location.
- Legacy upstream onboarding and live-activity app tests are excluded from this fork's CI gate.
