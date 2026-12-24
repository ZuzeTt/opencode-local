# Verification report — OpenCode Local

This is the detailed on-device verification log moved out of the README. Device: Realme GT Neo 6
(RMX3852, Android 17/API 37, arm64-v8a), adb over Wi‑Fi. Every release update used `adb install -r`
with the same package/signing key, preserving app data and sessions.

## `0.9.11-local.25` (latest published, versionCode 25)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.25>
(previous published release `v0.9.11-local.24`, versionCode 24, 113,658,946 bytes, SHA-256
`30aade74d37a09df4de45f7f9336b2a3724a60b734307babc743d8b5a9a1ee76`).

- **Build/APK:** `0.9.11-local.25` (versionCode 25, versionName `0.9.11-local.25`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.25 OC_VERSION_CODE=25 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh`. APK `OpenCode-Local-0.9.11-local.25-arm64.apk`:
  **113,658,946 bytes**, SHA-256 `3ec2a16ebc5c98edc927702b8712af95ea040e9c4eda6b224489fa6425dc6732`.
- **Packs verified on phone (debug app + MCP):** `media-tools` 1.1 — ffmpeg/ffprobe 9.1,
  testsrc→PNG, `magick` PNG→JPG, annotate with bundled DejaVuSans, tesseract OCR
  (`HELLO OCR 123`, eng/rus/osd); `doc-tools` 1.1 — qpdf 12.4.4, poppler-utils 26.12.0 qpdf
  check/linearize + pdfinfo/pdftoppm, pandoc 3.15 markdown→HTML; `shell-tools` 1.1 — shellcheck
  0.12.0 version/lint, exit 1 on warnings, exit 0 on clean script.
- **Loader static ET_EXEC:** fixed-vaddr mapping + zeroed GPRs before entry + 8MB stack; static
  musl/multicall test `hello` and official static pandoc/shellcheck run under app UID.
- **Release `.25` in-place install:** `adb install -r OpenCode-Local-0.9.11-local.25-arm64.apk`
  over `.24` on the Realme GT Neo 6; versionCode 25 / versionName `0.9.11-local.25`;
  `firstInstallTime` preserved, data/sessions preserved. Debug package uninstalled, adb forwards
  cleaned, `svc power stayon false` restored.

## `0.9.11-local.24` (previous published, versionCode 24)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.24>
(previous published release `v0.9.11-local.23`, versionCode 23, 113,654,850 bytes, SHA-256
`5e4aec1b0c6013b4da83fd85dad976b53eab8fe545bdd4cc949a151560c122df`).

- **Build/APK:** `0.9.11-local.24` (versionCode 24, versionName `0.9.11-local.24`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.24 OC_VERSION_CODE=24 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh` (release key + v3 rotation lineage). APK
  `OpenCode-Local-0.9.11-local.24-arm64.apk`: **113,658,946 bytes**, SHA-256 `30aade74d37a09df4de45f7f9336b2a3724a60b734307babc743d8b5a9a1ee76`.
- **`go-tools` 1.2 pack verified on phone (debug app + MCP clean install, requires clang):**
  `go version` → go1.27.5 android/arm64; `gofmt`, `gh version 2.108.0`, `shfmt v3.15.0`,
  `dlv`/`delve` 1.28.0; `go build` + `oc-run ./hello` → "hello from go"; `go run .` → ok;
  cgo build + `oc-run` → C + Go output; `net.LookupHost("example.com")` → 4 addresses; `go test`
  and `go vet` ok; `go tool compile -V` ok. Pack zip 84,334,681 bytes, SHA-256
  `39f76cc034c6cb1e18054407b476eb7e9e2f45b97ee930459c39c1f9021702ce`.
- **Release `.24` in-place install:** `adb install -r OpenCode-Local-0.9.11-local.24-arm64.apk`
  over `.23` on the Realme GT Neo 6; versionCode 24 / versionName `0.9.11-local.24`;
  `firstInstallTime` preserved, data/sessions preserved. Debug package uninstalled, adb forwards
  cleaned, `svc power stayon false` restored; release `.24` left installed.

## `0.9.11-local.23` (previous published, versionCode 23)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.23>
(previous published release `v0.9.11-local.22`, versionCode 22, 113,642,562 bytes, SHA-256
`c70385bf9aa2cdf11594f9431b6236f09b985788a57a061f6f9ea07ef3db3d83`).

- **Build/APK:** `0.9.11-local.23` (versionCode 23, versionName `0.9.11-local.23`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.23 OC_VERSION_CODE=23 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh` (release key + v3 rotation lineage). APK
  `OpenCode-Local-0.9.11-local.23-arm64.apk`: **113,654,850 bytes**, SHA-256 `5e4aec1b0c6013b4da83fd85dad976b53eab8fe545bdd4cc949a151560c122df`.
- **`build-tools` 1.3 pack verified on phone (debug app + MCP clean install):** CMake 4.5.2,
  Ninja 1.13.2, Meson 1.13.0, m4 1.4.21, Perl 5.44.0 (File::Temp/Fcntl/File::Glob), Autoconf 2.73,
  Automake 1.20, aclocal 1.20, libtoolize 2.6.2. CMake C project configure with Ninja + build +
  `oc-run hello` → "hello from cmake"; Meson `meson setup` with default cross wrapper + `ninja` +
  `oc-run` → "hello from meson"; autotools sample `autoreconf -fi`, `bash ./configure
  --host=aarch64-linux-android CC=cc`, `make`, `oc-run ./hello` → "hello from autotools";
  `libtoolize --force --copy` + `autoreconf -fi` ok. Pack zip 23,944,471 bytes, SHA-256
  `a9402c7efe0dbfd3106ba28767000fada7f7e31a28e80a5eebc7298ee358499f`.
- **Release `.23` in-place install:** `adb install -r OpenCode-Local-0.9.11-local.23-arm64.apk`
  over `.22` on the Realme GT Neo 6; versionCode 23 / versionName `0.9.11-local.23`;
  `firstInstallTime` preserved, data/sessions preserved. Debug package uninstalled, adb forwards
  cleaned, `svc power stayon false` restored; release `.23` left installed.

## `0.9.11-local.22` (previous published, versionCode 22)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.22>
(previous published release `v0.9.11-local.21`, versionCode 21, 113,638,466 bytes, SHA-256
`b10773870137c0f0295c4b214d8fc6d7110fe994d15cdbe5c90c7e1c0457d08e`).

- **Build/APK:** `0.9.11-local.22` (versionCode 22, versionName `0.9.11-local.22`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.22 OC_VERSION_CODE=22 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh` (release key + v3 rotation lineage;
  signer cert SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`).
  APK `OpenCode-Local-0.9.11-local.22-arm64.apk`: **113,642,562 bytes**, SHA-256 `c70385bf9aa2cdf11594f9431b6236f09b985788a57a061f6f9ea07ef3db3d83`.
- **MCP toolchain bridge verified on phone (debug app, local MCP endpoint):**
  `tools/call toolchains_list` returned clang/rust packs; `toolchains_install {"id":"clang"}`
  returned `{ok:true,status:"started",...}` and polling showed progress 13→21→25→31→37→43→71%
  then `installed:true, installed_version:"23.1.8-2"`; `toolchains_remove {"id":"clang"}`
  removed it; manifest refresh picked up new `rust-tools` after disabling HTTP caching;
  `toolchains_install {"id":"rust-tools"}` auto-installed/verified clang + rust dependencies and
  installed rust-tools `1.100.1-3` (`installed:true, busy:false`).
- **Staged pack `rust-tools` 1.100.1-3:** built from Rust 1.100.1 source with `-O3`/ThinLTO
  using patches 0016 (`OC_TARGET_LLVM_LIBDIR`) and 0017 (`OC_CLIPPY_DRIVER`); zip
  `rust-tools-1.100.1-arm64.zip` 25,023,031 bytes, SHA-256
  `0a2fa689a5dfa9704b1313578754c3ae3debae5ed64cae47d8367f61fd662451`, uploaded to `packs-v1`.
  On phone (`untrusted_app`): `rustfmt --version` → 1.11.0-stable; `cargo fmt --version` →
  1.11.0-stable; `cargo clippy --version` → clippy 0.1.100; `cargo clippy` compiled a tiny crate
  successfully; `rustdoc --version` → 1.100.1 and generated docs for a sample crate; `rustfmt`
  formatted `fn main(){println!("hi");}`; `rust-analyzer --version` → 1.100.1.
- **Release `.22` in-place install:** `adb install -r OpenCode-Local-0.9.11-local.22-arm64.apk`
  over `.21` on the Realme GT Neo 6; versionCode 22 / versionName `0.9.11-local.22`;
  `firstInstallTime` preserved, data/sessions preserved. Debug package uninstalled, `svc power
  stayon false` restored; release `.22` left installed.

## `0.9.11-local.21` (previous published, versionCode 21)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.21>
(previous published release `v0.9.11-local.20`, versionCode 20, 113,638,466 bytes, SHA-256
`a62603bd82b5c882eeab1ccbd86e0cabe59d1b4a561595b5cab279a665d85e88`).

- **Build/APK:** `0.9.11-local.21` (versionCode 21, versionName `0.9.11-local.21`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.21 OC_VERSION_CODE=21 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh` (release key + v3 rotation lineage; signer cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`).
  APK `OpenCode-Local-0.9.11-local.21-arm64.apk`: **113,638,466 bytes**, SHA-256 `b10773870137c0f0295c4b214d8fc6d7110fe994d15cdbe5c90c7e1c0457d08e`.
- **Fixes from `.20` phone-agent report:**
  - `pip`, `pip3`, `pip3.14` commands now exist in `local-opencode/bin` as launcher symlinks and
    dispatch to `python -m pip`.
  - Console scripts are synced from both `PYTHONHOME/bin` and `workspace/.pydeps/bin` (and after
    `python_pip` MCP calls); `pytest`/`py.test` from `.pydeps` are exposed as commands.
  - `TccRuntime` marker bumped `.ready-v2` → `.ready-v3`, forcing re-extraction on existing
    installs so the patched TCC headers take effect.
- **Debug on-device verification (Realme GT Neo 6, Android 17, `untrusted_app`):**
  - `pip --version` / `pip3 --version` / `pip3.14 --version` → `pip 26.3.1`
    (`.../python/lib/python3.14/site-packages/pip`).
  - `python -m pip install --target .pydeps pytest` created `.pydeps/bin/{pytest,py.test}`;
    launcher sync created `local-opencode/bin/{pytest,py.test}` symlinks to `libpython_cli.so`;
    `pytest --version` → `pytest 9.2.0`; `pytest -q` → `1 passed`.
  - Simulated old TCC state: removed `.ready-v3`, wrote `.ready-v2`, replaced `math.h`/`uchar.h`
    with sentinels; after app restart `.ready-v3` existed, `.ready-v2` was gone, and
    `math.h`/`uchar.h`/`limits.h` all contained `OpenCode Local TCC fix` markers.
- **Release `.21` in-place install:** `adb install -r OpenCode-Local-0.9.11-local.21-arm64.apk`
  over `.20` on the Realme GT Neo 6; versionCode 21 / versionName `0.9.11-local.21`;
  `firstInstallTime` preserved, data/sessions preserved. Debug package uninstalled, `svc power
  stayon false` restored; release `.21` left installed.

## `0.9.11-local.20` (previous published, versionCode 20)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.20>
(previous published release `v0.9.11-local.19`, versionCode 19, 113,351,670 bytes, SHA-256
`dd3cc1fd57886427be3638aadcf6c554c26f83b937f4a8cbc7c9a50299498727`). Root
`README.md`/`README.ru.md` and docs updated to `.20`.

- **Build/APK:** `0.9.11-local.20` (versionCode 20, versionName `0.9.11-local.20`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.20 OC_VERSION_CODE=20 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh` (dedicated release key + v3 rotation lineage; signer cert
  SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`). APK
  `OpenCode-Local-0.9.11-local.20-arm64.apk`: **113,638,466 bytes**, SHA-256 `a62603bd82b5c882eeab1ccbd86e0cabe59d1b4a561595b5cab279a665d85e88`.
- **ThinLTO toolchains (toolchains repo commit `60cf813`):** Clang/LLVM/LLD 23.1.8 rebuilt with
  `LLVM_ENABLE_LTO=Thin` + `LLVM_USE_LINKER=lld` (pack `23.1.8-2`, `clang-23.1.8-arm64.zip`
  63,198,211 bytes, SHA-256
  `5663439159b6354c9325ad915bf5cc4695fd8486947c066f1632d505edf4c99f`); Rust 1.100.1 rebuilt with
  `[rust] lto = "thin"` and ThinLTO LLVM 23 (pack `1.100.1-3`, `rust-1.100.1-arm64.zip` 86,489,560
  bytes, SHA-256 `f584f810e50e983743ebfc95d49522b4d5902bd2991b58d5e0946cbc4a34ab5e`, driver
  `librustc_driver-07bf6a22b5260a09.so`). Both assets uploaded to `packs-v1`; manifest on `main`.
- **Debug-build on-device verification (`.debug`, Realme GT Neo 6, Android 17, `untrusted_app`;
  debug package uninstalled afterwards; release `.19` untouched during debug testing):**
  - Auto dependency: tapping Rust install/downloaded Clang `23.1.8-2` automatically first, then
    Rust `1.100.1-3`; `files/toolchains/downloads` was empty after completion and metadata had
    both packs; `bin` had `clang`, `gcc`, `g++`, `rustc`, `cargo`, `oc-run`, `make`, `pkg-config`,
    `pkgconf`, `rg`, `python`, `python3`.
  - Toolchains runtime: `gcc` compiled C (`C_THIN_OK`, exit 7 via `oc-run`), `g++` compiled C++
    (`CPP_THIN_OK`), `clang 23.1.8`, `rustc 1.100.1` compiled and `oc-run` ran `RUST_THIN_OK 42`;
    `cargo 1.100.1` + `cargo run` with `build.rs` printed `CARGO_THIN_OK build_ok`.
  - Standalone Python CLI: `python --version` → Python 3.14.8; `sys.prefix` at
    `files/local-opencode/python`; `python phello.py a b` → `SCRIPT_OK ['a', 'b'] 7`; background
    `python bgtest.py &` wrote `bg_done` file; `python -m pip --version` → pip 26.3.1; extension
    modules `ssl`, `sqlite3`, `ctypes`, `zlib`, `json`, `math`, `_struct`, `hashlib`, `asyncio`,
    `decimal`, `socket`, `select`, `uuid` imported via memfd `dlopen` interposer (`IMPORTS_OK`);
    `python -m pip install pytest` installed pytest 9.2.0; `pytest --version` worked via
    `local-opencode/bin/pytest` symlink dispatch; `pytest -q pt` → `1 passed`; pip-installed
    `pytest` and `python/bin` survived an in-place APK update.
  - `python_run` MCP persistence verified in app: `x = 41` then `print(x + 1)` → stdout `42
`
    (timeout limit now 600 s).
  - `make --version` → GNU Make 4.4.1 (aarch64 musl); `make -C mktest` ran Makefile and wrote
    `MAKE_BUILD_OK`; `pkg-config --version` → 2.5.1, custom `.pc` `--modversion` → 1.2.3,
    `--cflags` → `-DFOO=1`, `--libs` → `-lfoo`; `rg --version` → ripgrep 16.0.0 and `echo ... |
    rg rg` worked.
  - TCC header fixes: `tcc -run tcctest2.c` printed `TCC_LIMITS 9223372036854775807
    18446744073709551615 8 2147483647 -32768 4` and `TCC_MATH inf inf nan inf 2`.
  - Stale symlink cleanup: after APK update changed `nativeLibraryDir`, `bin`/`ul-libs` contained
    0 symlinks to the old `/data/app` path and 143 to the current one.
  - Compilers UI: one grey card; each pack one row with title, `version · size` or
    `Установлено: <ver> · <size>`, trailing `Скачать`/`Удалить`; removing Rust reverted row to
    `1.100.1-3 · 82.5 MB` + `Скачать`; no descriptions/licences/headers/footers.
- **Release `.20` in-place install verified:** `adb install -r OpenCode-Local-0.9.11-local.20-arm64.apk`
  over `.19` on the Realme GT Neo 6; versionCode 20 / versionName `0.9.11-local.20`; first install
  data/sessions preserved. Compilers screen opened in the release app; tapping download on Rust
  updated/installed Clang `23.1.8-2` automatically first, then Rust `1.100.1-3`; `downloads`
  directory empty afterwards; both rows show installed versions/sizes. Debug package uninstalled,
  `svc power stayon false` restored; release `.20` left installed.

## `0.9.11-local.19` (previous published, versionCode 19)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.19>
(previous published release `v0.9.11-local.18`, versionCode 18, 113,318,825 bytes, SHA-256
`6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`). Root
`README.md`/`README.ru.md` and docs updated to `.19`.

- **Build/APK:** `0.9.11-local.19` (versionCode 19, versionName `0.9.11-local.19`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.19 OC_VERSION_CODE=19 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh` (dedicated release key + v3 rotation lineage; v3 signer
  cert SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`). APK
  `OpenCode-Local-0.9.11-local.19-arm64.apk`: **113,351,670 bytes**, SHA-256
  `dd3cc1fd57886427be3638aadcf6c554c26f83b937f4a8cbc7c9a50299498727`.
- **Toolchains repo:** `https://github.com/ZuzeTt/opencode-local-toolchains` (`main` commit
  `94abaed`; manifest `https://raw.githubusercontent.com/ZuzeTt/opencode-local-toolchains/main/manifest.json`;
  release `packs-v1`). Assets:
  `clang-23.1.8-arm64.zip` (64,142,328 bytes, SHA-256
  `14573f143da0c49e60c695141413358ec37484994c3f534cba9cb990f460adf0`) and
  `rust-1.100.1-arm64.zip` (84,251,635 bytes, SHA-256
  `52a21f31eac9100fc736e62928fcf3812c91131e2249fefe846c6bc2962de114`, version `1.100.1-2`).
- **Rust self-build:** built from upstream `rustc-1.100.1-src` on the host (stage0
  `/opt/rust-bin-1.100.0`, NDK r28c, host = target `aarch64-linux-android`) against self-built
  LLVM/LLD 23.1.8 (`libLLVM.so` shared from the Clang pack) with Termux patches and local patches
  0011 (unused crate deps), 0012 (`OC_TARGET_LLVM_CONFIG`), 0013 (`OC_RUST_SYSROOT` env override
  because rustc runs from a memfd image), 0014 (cargo build scripts via `OC_HOST_RUNNER`), 0015
  (vendored OpenSSL keeps stdio on Android so `X509_STORE_load_file`/crates.io HTTPS works; vendor
  checksum refreshed). Cargo built with `vendored-openssl`; pack 84.3 MB zip / 233.7 MB unpacked.
- **Loader tests:** `libtool_loader.so` (14 KB) tested on phone: dynamic main export + GOT
  fallback, preload of pack libraries, `dlopen()` interposer loading a plugin `.so` from
  app-private workspace (`PLUG=42`), `oc-run`/`oc-runner` executing a compiled PIE with exit code
  preserved.
- **Debug build (`.debug`, installed separately, uninstalled afterwards; release `.18` untouched
  during debug testing):** Settings → Phone tools → Compilers fetched the manifest from GitHub;
  with only Clang missing the Rust card showed dependency notice (unformatted `%1$s` bug found in
  first debug APK, fixed to `Требуется: Clang/LLVM 23.1.8 + LLD`); Clang downloaded/verified/installed
  (shows `Установлено: 23.1.8-1`, 190.0 MB); Rust downloaded/verified/installed (shows
  `Установлено: 1.100.1-1`, 233.7 MB); update to `1.100.1-2` re-downloaded only when hash
  changed; remove Clang while Rust installed was blocked with `Required by installed pack: rust`;
  remove Rust then Clang succeeded and Rust card reverted to dependency notice; reinstall both
  from cached zips succeeded. All tests ran in the real `untrusted_app` domain (`u:r:untrusted_app`)
  through the app's own OpenCode `/api/shell` on the debug server:
  - `rustc --version` → `rustc 1.100.1 (20ddd0171 2026-11-25) (built from a source tarball)`;
    `cargo --version` → `cargo 1.100.1 (3acc79c0c 2026-11-05)`.
  - `rustc hello.rs -o hello` succeeded; direct `./hello` failed with `Permission denied` under
    W^X (expected), `oc-run hello` printed `RUST_OK 42` / `GEN_RUST_OK`.
  - `cargo run` on a project with `build.rs` (`cargo:rustc-env`) + local proc-macro crate
    compiled and ran: `CARGO_GEN_OK 42 runner_ok`.
  - `cargo run` with crates.io dependency `cc = "1"`: downloaded `cc 1.15.0`, `shlex 2.0.1`,
    `find-msvc-tools 0.1.18` over HTTPS, compiled `foo.c` via the Clang pack and linked it into
    Rust: `CC_GEN_OK 42`.
  - `gcc u.c -o uc` + `oc-run uc` exit code 7; `g++ u.cpp -o ucpp` + `oc-run ucpp` printed
    `CPP_UNTRUSTED_OK`; `aarch64-linux-android33-clang u.c` succeeded; `ul-libs/libc++_shared.so`
    symlink pointed into the Clang pack and C++ ran without restarting the server.
- **Release `.19` in-place install:** `adb install -r OpenCode-Local-0.9.11-local.19-arm64.apk`
  over `.18` (no uninstall/clear); `versionCode=19`, `versionName=0.9.11-local.19`,
  `firstInstallTime` preserved (2026‑12‑23 21:32:13), old session history visible. In the release
  app Settings → Phone tools → Compilers loaded the remote manifest; Rust showed
  `Требуется: Clang/LLVM 23.1.8 + LLD`; downloading Clang installed `23.1.8-1` (190.0 MB), then
  Rust installed `1.100.1-2` (233.7 MB) from the release UI. Debug package uninstalled, temp files
  removed, `svc power stayon false` restored; release `.19` left installed with packs ready.

## `0.9.11-local.18` (previous published, versionCode 18)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.18>
(latest published; previous published release `v0.9.11-local.17`, versionCode 17, 113,310,633
bytes, SHA-256 `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`). Root
`README.md`/`README.ru.md` updated to `.18`; `THIRD_PARTY_NOTICES.md` unchanged.

- **Build/APK:** `0.9.11-local.18` (versionCode 18, versionName `0.9.11-local.18`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.18 OC_VERSION_CODE=18 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh`: dedicated release key + v3 proof-of-rotation lineage
  (v3 signer cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`). APK
  `OpenCode-Local-0.9.11-local.18-arm64.apk`: **113,318,825 bytes**, SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`.
- **In-place install verified:** on Realme GT Neo 6 (Android 17) with `adb install -r` over `.17`
  (no uninstall/clear); `versionCode=18` / `versionName=0.9.11-local.18` verified, app data and
  sessions preserved, app + local server running.
- **Confirmation gate changes:** `DANGEROUS_TOOLS` narrowed to exactly `sms_send`, `ui_tap`,
  `ui_swipe`, `ui_type` (the other 11 `.17` tools no longer prompt). Dialog has Allow once / Allow
  for this session / Deny; session allowance is in-memory per tool until process restart. Settings →
  Phone tools → "Confirm dangerous tools" (`SharedKeys.toolConfirmationEnabled`, default ON; OFF
  makes `requireApproval` a no-op), plus Android 14+ "Allow full-screen confirmations"
  (`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`, fallback app notification settings). Launch uses a
  high-priority notification (`tool_confirmations` channel, category call, ongoing, 90 s timeout,
  tag `tool_confirmation` id 4100, `setFullScreenIntent` + `contentIntent`,
  `USE_FULL_SCREEN_INTENT`); on Android 17 with screen on/unlocked the same PendingIntent is sent
  explicitly. `ToolConfirmationActivity` is `singleTop` + `onNewIntent`; FIFO queue serializes
  requests; notification cancelled on resolve/timeout. `requireApproval` fails fast with
  `ToolException` if notifications disabled/permission missing/full-screen not allowed.
- **Device verification (Realme GT Neo 6, Android 17, debug build
  `ai.opencode.mobilecode.local.debug` installed separately; release `.17` app/data untouched
  during the debug test, debug package uninstalled afterwards):** app minimized to Home; MCP
  `sms_send` call triggered while backgrounded → full dialog appeared with title
  `Разрешить android_sms_send?` and all three buttons; tapping Deny returned JSON-RPC error
  `User denied confirmation for android_sms_send`; tapping "Разрешить на эту сессию" resolved
  `approved=true` in logs. The `.18` release was then installed in place over `.17` with data
  preserved.
- **Tests:** new `android/app/src/test/kotlin/ai/opencode/app/local/ToolConfirmationTests.kt`
  (5 tests: exact 4 dangerous tools; requiresConfirmation true/false for old tools/benign; per-tool
  session allowance + reset; summarize relevant args/truncation/no args); 24 `PcSyncTests` remain.
  `android/scripts/check.sh` runs translations ru, `assembleDebug`, `lintDebug`,
  `:app:testDebugUnitTest --tests PcSyncTests --tests ToolConfirmationTests`. Lint suppression
  `@SuppressLint("MissingPermission")` on `postNotification` (notification checks happen in
  `confirmationBlocker`). Local `check.sh` passed (`BUILD SUCCESSFUL`); `:app:compileReleaseKotlin`
  passed. Full plain `:app:testDebugUnitTest` still has 18 legacy upstream app-test failures
  (remote-only Home assumptions), excluded from the fork gate as before.
- **CI:** `.github/workflows/ci.yml` is the fast fork gate only (push/PR `main` +
  `workflow_dispatch`; ubuntu-24.04, JDK 21, SDK platform 37.1 + build-tools 37.0.0; **no** NDK,
  Zig, Rust, host deps, `fetch-native`, lint or translations; runs `./gradlew :app:assembleDebug
  :app:testDebugUnitTest --console=plain --tests 'ai.opencode.app.sync.PcSyncTests' --tests
  'ai.opencode.app.local.ToolConfirmationTests'`). Verified locally with `jniLibs` and
  `assets/toolchains` temporarily hidden → `BUILD SUCCESSFUL`. Heavy pipeline lives in
  `.github/workflows/native-payloads.yml` (tags `v*` + `workflow_dispatch`; NDK 28.2.13676358,
  host deps incl zstd/cmake/clang, Zig 0.17.1, Rust stable + aarch64-linux-android, cache,
  `JOBS=4 scripts/fetch-native.sh`, `:app:assembleDebug -x lint`, uploads
  `native-payloads-<ref>` + debug APK artifacts). `.github/workflows/close-outside-prs.yml`
  deleted.
- **Android-only cleanup:** entire upstream `ios/` tree removed (2139 files, ~43 MB) and
  `.github/workflows/ios-release.yml` removed; issue templates + `label-issue-platform.yml`
  made Android-only; root `AGENTS.md` refreshed. Upstream `android-release.yml`,
  `relay-deploy.yml`, `label-issue-platform.yml` remain (`label-issue-platform.yml` Android-only);
  `relay/` and `packages/` remain.

- Local-only build: fresh launch opens a ready session on the local server; chat/streaming, title
  generation, `bash` and `grep` tools work in the private workspace.
- Updates were always installed with `adb install -r` (no uninstall, no clear data): the existing
  session and messages survived from `0.9.11-local` → `.2` → `.3` → `.4`.
- PC sync tested against an isolated temporary PC OpenCode server on the LAN with synthetic
  config/agents/commands/skills (including a project-local skill) and synthetic API credentials:
  - pairing via pasted `…/auth/connect/<code>` link succeeded while the local Home stayed active;
  - sync reported files/skills/credentials; synced command appeared in `/` autocomplete, synced
    skill loaded through the model's skill tool, synced credentials appeared in Settings →
    Подключения (OpenAI, OpenCode Go) and were actually picked up by the local provider catalog;
  - cold start with the PC online auto-synced a newly added PC command in parallel with local
    connect;
  - with the PC server stopped, the app reopened, showed the local sessions and replied to a new
    message (`Offline check: reply OK` → `OK`), while the sync source showed the offline error.
- Test artifacts/fake keys were removed from the phone afterwards.
- Sync against the real PC setup (global config ~280 MB / 2600 files including `m3-expressive`
  visuals and a 271 MB `~/.opencode/bin/opencode`, 44 projects, 6 stored credentials) via the
  OpenTunnel address:
  - first version hung because it tried to download the huge files and queried every project
    location (booting PC plugins/MCP servers);
  - after pruning binary/visual dirs and limiting skill discovery to the default PC location,
    sync completes in roughly 10–15 s over the tunnel with live progress (`Файлы конфигурации:
    49 из 57`, then `Навыки…`, `Подключения…`, `Применение настроек…`) and finishes with
    `Синхронизировано: файлов 57, навыков 10, подключений 6`.
- Android tools (`.9`): installed in place preserving data; in chat the free model invoked
  `android_device_info` (reply: phone RMX3852/realme, Android 17, battery 89%) and
  `android_permissions_status` (listed granted POST_NOTIFICATIONS/CAMERA, missing contacts/SMS/
  calendar/location, listener/accessibility not yet enabled). Permission-gated tools return
  guidance until the user grants/enables them.
- Scripting runtimes (`.10`): installed in place preserving data; model called
  `android_python_run` (CPython 3.14.8 printed 42), `android_js_run` (QuickJS printed 42),
  `android_runtimes_status` (Python JNI + qjs 0.18.0 in PATH) and ran shell
  `qjs -e 'print(21+21)'` → 42.
- Python packaging & TinyCC (`.11`): installed in place preserving data; verified `pip 26.3.1`,
  `setuptools 84.2.1`, `ensurepip 26.3.1`; `android_python_pip install six` → `.pydeps`, then
  `android_python_run` imported `six 1.17.0`; `android_python_pip --version` printed the pip
  version; `android_c_run` printed `C=42`; shell `tcc -run t.c` printed `T=42`; `tcc -o t t.c`
  compiled successfully while `./t` was blocked by Android W^X (use `tcc -run`/`android_c_run`).
- GNU userland + pip fix (`.12`): installed in place preserving data; bash 5.3.20, coreutils 9.12,
  sed 4.10, gawk 5.4.2, tar 1.35, xz 5.8.5, zstd 1.6.0, diff 3.12, grep 3.12, git 2.98.0
  init/add/commit/log, curl https → HTTP 200, wget example.com, gzip round-trip; `pip install
  numpy` → 2.6.0rc1 android_arm64_v8a in `.pydeps`, imported and computed 15.
- Runtime fixes (`.13`): installed in place preserving data; local git push/clone/push worked;
  tar -czf/-xzf round-trip worked; from `python_run` subprocess calls to bash/git/tcc succeeded and
  env vars (LD_LIBRARY_PATH, GIT_EXEC_PATH, SSL_CERT_FILE, OPENCODE_TCC_BIN) were present;
  `dns.resolver.resolve('example.com','A')` returned 8.6.112.7; `freeze_time('2020-01-01')`
  completed instantly with `datetime.now().year == 2020`.
- Attached images as files (`.14`): attached a red 64×64 PNG through the composer; the model answered
  “solid red square” and reported the saved read-only blob path
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/<hash>`.
- Self-built server (`.15`): installed in place preserving data; app starts, chat + MCP bridge work
  (`android_runtimes_status` reply “SELF BUILD OK; Python … Chaquopy”). APK 132,922,008 bytes
  (~127 MiB). Custom zstd loader test: `memfd_create` + exec from the app UID fails with
  `PermissionError: [Errno 13] Permission denied: '/proc/self/fd/…'` (Android W^X/SELinux), so it
  was not integrated.
- All remaining binaries self-built (`.16`): installed in place with data preserved (existing
  session survived). `android_c_run` printed `C=42`; shell `tcc` compiled a linked executable and a
  shared object (and `tcc -run` worked); `qjs -e 'print(42)'` → 42; bash/sed/awk/tar/xz/zstd/diff/
  grep/jq versions printed; gzip/bzip2/xz/zstd round-trips and diff worked; curl HTTPS → HTTP 200,
  wget fetched example.com; git local init/commit/push/clone/log worked, and `git ls-remote` over
  HTTPS returned the GitHub HEAD; LTO `grep -E`/`sed s///` and `bash` extracted from the APK were
  checked on the phone. APK 128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; published as
  `v0.9.11-local.16` (previous published release).
- Custom zstd loader, release signing, confirmation gate, tests/CI (`.17`):
  - **Build/APK:** `0.9.11-local.17` (versionCode 17), Android 13+/arm64; APK
    `OpenCode-Local-0.9.11-local.17-arm64.apk` **113,310,633 bytes**, SHA-256
    `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`; savings vs `.16`
    −15,377,556 bytes (−11.95% from 128,688,189). LTO remains from `.16` for static musl tools
    except QuickJS.
  - **Release signing rotation:** dedicated PKCS12 release key `keystore/release.p12` (cert
    SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`) with v3
    proof-of-rotation lineage from the previous debug cert (SHA-256
    `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`); `scripts/sign-release.sh`
    signs Gradle's `app-release.apk` with only v3 (`--rotation-min-sdk-version 33`). Verified
    `adb install -r` over debug-signed `.16` succeeded and preserved app data/sessions.
  - **zstd loader verified in the release app on the phone:** server payload compressed
    `zstd -22 --ultra` into `libopencode_server_payload.so` (46,504,634-byte container; raw
    158,992,648 bytes); `libopencode_server.so` ~59 KB stub decompresses into a `memfd` and loads
    with `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`, calling `main` resolved via entry GOT
    directly (no `execve`). Static musl CLI payloads (18 payloads, 129 aliases) compressed into
    `libcli_payloads.so` (3,519,851-byte container); `libcli_loader.so` maps ELF segments in
    anonymous memory and starts musl `_start` with crafted auxv; `userland-map.txt` points static
    commands to `libcli_loader.so`. Verified: server running, `grep -E`, `sed s///`, `qjs`,
    `git --version`, `tar --version` all work through the zstd loader.
  - **Confirmation gate verified (`.17` as shipped; superseded by `.18`):**
    15 dangerous tools blocked on the two-button Allow once / Deny dialog (e.g.
    `Разрешить android_vibrate?`); tapping Deny returned
    `User denied confirmation for android_vibrate` without executing the action; 90 s timeout
    returns `Confirmation timed out for android_<name>` (code path). Tool descriptions from MCP
    note the confirmation requirement; English/Russian dialog strings added.
  - **Tests/CI (`.17` as shipped; CI rewritten in `.18`):** `PcSyncTests` 24 tests (path
    traversal/symlink escape/denied paths/skill dir/credential merge branches + activation);
    `android/scripts/check.sh` ran `translations.py ru`, `assembleDebug`, `lintDebug`,
    `:app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests'`; legacy upstream
    onboarding/live-activity tests (18) excluded. Local run passed (`BUILD SUCCESSFUL`). `.17`
    `.github/workflows/ci.yml` built native payloads itself (NDK 28.2.13676358, Zig 0.17.1, Rust,
    `JOBS=4 scripts/fetch-native.sh`) then ran `check.sh`; in `.18` those moved to
    `native-payloads.yml` and `ci.yml` became the fast gate. Lint fixes
    (camera/telephony uses-feature required=false, missing-permission suppression on location) are
    in place.
  - **Docs/licensing:** `THIRD_PARTY_NOTICES.md` + `docs/local/licenses/` added (GPL-2.0/GPL-3.0/
    LGPL-2.1/Apache-2.0/MIT/BSD/0BSD/bzip2/curl/jq/PCRE2/zlib/Unlicense, source URLs, build
    scripts/patches, written offer, TinyCC LGPL notice, Maven note); README trimmed to `README.md`
    (English) + `README.ru.md` (Russian) with other translations removed; detailed verification
    moved to this file.
- The final build (`.18`, non-debuggable, release-key-signed with rotation lineage) is installed
  in place over `.17` alongside the untouched official app (`ai.opencode.mobilecode`, 0.9.15);
  all app data and sessions were preserved across every in-place update.
