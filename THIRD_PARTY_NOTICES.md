# Third-Party Notices and GPL/LGPL Compliance

This document covers the third-party software bundled in **OpenCode Local** (`ai.opencode.mobilecode.local`),
release **0.9.15-local.10** (Android arm64-v8a APK). It lists the exact component versions, licenses,
upstream source archives, the scripts and patches used to build them in this repository, and how to
obtain the complete corresponding source for GPL/LGPL-covered binaries.

Full license texts are collected in [`docs/licenses/`](docs/licenses/):

| License | Local text |
|---|---|
| GNU GPL v2.0 | [`GPL-2.0.txt`](docs/licenses/GPL-2.0.txt) |
| GNU GPL v3.0 | [`GPL-3.0.txt`](docs/licenses/GPL-3.0.txt) |
| GNU LGPL v2.1 | [`LGPL-2.1.txt`](docs/licenses/LGPL-2.1.txt) |
| Apache License 2.0 | [`Apache-2.0.txt`](docs/licenses/Apache-2.0.txt) |
| MIT | [`MIT.txt`](docs/licenses/MIT.txt), [`MIT-quickjs.txt`](docs/licenses/MIT-quickjs.txt), [`MIT-ripgrep.txt`](docs/licenses/MIT-ripgrep.txt) |
| ISC (pkgconf) | [`ISC-pkgconf.txt`](docs/licenses/ISC-pkgconf.txt) |
| BSD 0-Clause (0BSD, XZ Utils) | [`BSD-0-Clause-xz.txt`](docs/licenses/BSD-0-Clause-xz.txt) |
| BSD 2-Clause (Oniguruma) | [`BSD-2-Clause-oniguruma.txt`](docs/licenses/BSD-2-Clause-oniguruma.txt) |
| BSD 3-Clause (Zstandard) | [`BSD-3-Clause-zstd.txt`](docs/licenses/BSD-3-Clause-zstd.txt) |
| bzip2 license | [`bzip2.txt`](docs/licenses/bzip2.txt) |
| curl license | [`curl.txt`](docs/licenses/curl.txt) |
| jq license (MIT + bundled notices) | [`jq.txt`](docs/licenses/jq.txt) |
| PCRE2 license (BSD-3-Clause WITH PCRE2-exception) | [`PCRE2-LICENSE.txt`](docs/licenses/PCRE2-LICENSE.txt) |
| zlib license | [`zlib.txt`](docs/licenses/zlib.txt) |
| Unlicense (ripgrep alternative) | [`Unlicense.txt`](docs/licenses/Unlicense.txt) |

The GPL-2.0, GPL-3.0, LGPL-2.1 and Apache-2.0 texts were copied verbatim from the system
`common-licenses` texts (standard FSF / Apache texts). The remaining texts were copied from the
corresponding upstream source trees listed below.

## Corresponding source and written offer

All native executables and shared libraries in the APK are self-built from the upstream sources
pinned below by scripts in this repository, with the exceptions noted in
[Third-party Maven/Android dependencies](#5-third-party-mavenandroid-dependencies-not-self-built),
the Termux `ndk-sysroot` headers/CRT data in the TinyCC section, and the CA certificate bundle data.

Build entry points in this repository:

- [`scripts/fetch-native.sh`](scripts/fetch-native.sh) — runs the native build steps in order
  (server, userland, zstd loaders, toolchain loader, Python CLI, exec shim, CPython headers).
- [`scripts/build-selfbuilt-userland.sh`](scripts/build-selfbuilt-userland.sh) — builds the
  static musl PIE CLI tools with Zig 0.17.1 (`-flto` for the static tools; QuickJS-NG is non-LTO),
  the NDK r28c bionic libraries/tools, ripgrep, and TinyCC + its self-built runtime objects.
- [`scripts/build-zstd-loaders.sh`](scripts/build-zstd-loaders.sh) — builds the zstd loader
  stubs (`scripts/zstd_server_loader.c`, `scripts/zstd_cli_loader.c`) against the zstd 1.6.0
  decompressor amalgamation generated from `zstd-1.6.0` (`build/single_file_libs/combine.py`), and
  compresses the server payload and static CLI payloads with `zstd -22 --ultra`.
- [`scripts/build-opencode-android.sh`](scripts/build-opencode-android.sh) — builds the
  OpenCode 2.6.7 server for Android/bionic.
- [`scripts/build-tool-loader.sh`](scripts/build-tool-loader.sh) — builds the generic downloadable
  toolchain loader `libtool_loader.so`.
- [`scripts/build-python-cli.sh`](scripts/build-python-cli.sh) — builds the standalone Python CLI
  launcher `libpython_cli.so` and bundles the stripped NDK r28c `libc++_shared.so`.
- [`scripts/build-exec-shim.sh`](scripts/build-exec-shim.sh) — builds `liboc_exec_shim.so`.
- [`scripts/build-python-headers.sh`](scripts/build-python-headers.sh) — packages CPython 3.14.8
  Android headers for pip source builds (`assets/toolchains/python-include.zip`).

Modifications applied in this repository:

- [`scripts/patches/gzip-head.patch`](scripts/patches/gzip-head.patch) — renames gzip's
  `head` macro to `gzip_head` to avoid a symbol clash on musl.
- [`scripts/patches/wget-openssl4.patch`](scripts/patches/wget-openssl4.patch) — guards the
  SSLv3 method call for OpenSSL 4.
- [`scripts/patches/wget-tmpdir.patch`](scripts/patches/wget-tmpdir.patch) — Android tmpdir
  path adjustment.
- [`scripts/patches/git-build-shell.patch`](scripts/patches/git-build-shell.patch) — uses
  `$(SHELL)` for build helper scripts.
- Inline `patch_zero_alloc` in `build-selfbuilt-userland.sh` — gnulib `xmalloc.c` compatibility
  change so zero-sized `realloc`/`reallocarray` requests are rounded up to one byte on musl. Applied
  to bash, coreutils, sed, gawk, findutils, tar, diffutils, grep and gzip.
- `scripts/build-opencode-android.sh` applies the `bd-loser/opencode-bionic` configuration delta
  and patches, then patches `packages/cli/script/build.ts` to use the bionic Bun runtime and stub
  the native TUI library. It also applies
  [`scripts/patches/opencode/lazy-models-catalog.patch`](scripts/patches/opencode/lazy-models-catalog.patch)
  to split the compiled model catalog per provider and load only needed providers (project code,
  MIT); the same script's file-backed/memfd server loader is project code in
  `scripts/zstd_server_loader.c`.

**Written offer for GPL/LGPL corresponding source.** For every GPL- or LGPL-covered binary
identified below (including bash, coreutils, sed, gawk, findutils, tar, diffutils, grep, gzip,
wget, git, TinyCC and LGPL-licensed parts of XZ Utils/git), the complete corresponding source is
the upstream release archive at the pinned version/URL in the tables, plus the build scripts,
patches and project source files in this repository (`scripts/`, `scripts/patches/`,
`scripts/tccwrap.c`, `scripts/zstd_server_loader.c`, `scripts/zstd_cli_loader.c`), plus the generated
`zstddeclib.c` amalgamation produced by the command in `scripts/build-zstd-loaders.sh`. The
repository is public at **https://github.com/ZuzeTt/opencode-local** (fork of
`https://github.com/anomalyco/opencode-mobile`). We will also provide the complete corresponding
source on written request — open an issue at
**https://github.com/ZuzeTt/opencode-local/issues** — valid for at least three years from the
release of `0.9.15-local.10`, for no more than the cost of distributing the source. No additional
license restrictions are placed on the GPL/LGPL code.

**LGPL-2.1 / TinyCC notice.** TinyCC is free software: you can redistribute it and/or modify it
under the terms of the GNU Lesser General Public License version 2.1 (see `LGPL-2.1.txt`). It is
distributed WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
FOR A PARTICULAR PURPOSE. TinyCC is shipped as `libtcc_cli.so`, `libtcc_wrap.so` (built from
`scripts/tccwrap.c`), and self-built runtime objects (`libtcc1.a`, `runmain.o`, `bt-exe.o`,
`bt-log.o`, `bcheck.o`, `bcheck_run.o`) plus TinyCC headers inside `assets/toolchains/tcc-runtime.zip`.
All are rebuilt from the pinned TinyCC commit and the provided build script; recipients may rebuild
or relink these components as permitted by LGPL-2.1 §6. The complete corresponding source for these
components is available as described above.

---

## 1. Static musl PIE CLI tools (Zig 0.17.1, `-flto`)

These tools are compiled as static musl PIE binaries by `scripts/build-selfbuilt-userland.sh`
(`build_static_tools`). Since `.17`, the raw static payloads are compressed with zstd into
`jniLibs/arm64-v8a/libcli_payloads.so` and executed through `libcli_loader.so`; this packaging step
does not change their licenses. The compressed payloads contain:
`libcli_bash.so`, `libcli_bzip2.so`, `libcli_coreutils.so`, `libcli_diff.so`, `libcli_diff3.so`,
`libcli_find.so`, `libcli_gawk.so`, `libcli_grep.so`, `libcli_gzip.so`, `libcli_jq.so`,
`libcli_make.so`, `libcli_pkgconf.so`, `libcli_sdiff.so`, `libcli_sed.so`, `libcli_tar.so`,
`libcli_xargs.so`, `libcli_xz.so`, `libcli_xzdec.so`, `libcli_zstd.so` and `libcli_cmp.so`
(20 static payload frames; GNU make and pkgconf were added in `.20`).

| Component | Version | Bundled artifact(s) | License (SPDX) | Upstream source | Local build / patches |
|---|---|---|---|---|---|
| GNU Bash | 5.3 | `libcli_bash.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/bash/bash-5.3.tar.gz | `build_static_tools`; `patch_zero_alloc` |
| GNU coreutils (single multicall, 101 applets) | 9.12 | `libcli_coreutils.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/coreutils/coreutils-9.12.tar.xz | `build_static_tools` (`--enable-single-binary=symlinks`); `patch_zero_alloc` |
| GNU sed | 4.10 | `libcli_sed.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/sed/sed-4.10.tar.xz | `build_static_tools`; `patch_zero_alloc` |
| GNU gawk | 5.4.2 | `libcli_gawk.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/gawk/gawk-5.4.2.tar.xz | `build_static_tools`; `patch_zero_alloc` |
| GNU findutils (`find`, `xargs`) | 4.11.0 | `libcli_find.so`, `libcli_xargs.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/findutils/findutils-4.11.0.tar.xz | `build_static_tools`; `patch_zero_alloc` |
| GNU tar | 1.35 | `libcli_tar.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/tar/tar-1.35.tar.xz | `build_static_tools`; `patch_zero_alloc` |
| GNU diffutils (`diff`, `diff3`, `sdiff`, `cmp`) | 3.12 | `libcli_diff.so`, `libcli_diff3.so`, `libcli_sdiff.so`, `libcli_cmp.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/diffutils/diffutils-3.12.tar.xz | `build_static_tools`; `patch_zero_alloc` |
| GNU grep (no PCRE2) | 3.12 | `libcli_grep.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/grep/grep-3.12.tar.xz | `build_static_tools` (`--disable-perl-regexp`); `patch_zero_alloc` |
| GNU gzip | 1.15 | `libcli_gzip.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/gzip/gzip-1.15.tar.xz | `build_static_tools`; `patches/gzip-head.patch`; `patch_zero_alloc` |
| XZ Utils (`xz`, `xzdec`, liblzma) | 5.8.5 | `libcli_xz.so`, `libcli_xzdec.so` | 0BSD (GNU getopt_long fallback, if built, LGPL-2.1-or-later) | https://github.com/tukaani-project/xz/releases/download/v5.8.5/xz-5.8.5.tar.xz | `build_static_tools` |
| Zstandard (`zstd`) | 1.6.0 | `libcli_zstd.so` | BSD-3-Clause OR GPL-2.0-only (dual; distributed here under BSD-3-Clause) | https://github.com/facebook/zstd/releases/download/v1.6.0/zstd-1.6.0.tar.gz | `build_static_tools` |
| bzip2 | 1.0.8 | `libcli_bzip2.so` | bzip2-1.0.8 license (BSD-like) | https://sourceware.org/pub/bzip2/bzip2-1.0.8.tar.gz | `build_static_tools` |
| jq | 1.8.2 | `libcli_jq.so` | MIT (plus dtoa/decNumber/NetBSD notices in `jq.txt`) | https://github.com/jqlang/jq/releases/download/jq-1.8.2/jq-1.8.2.tar.gz | `build_static_tools`; links Oniguruma statically |
| Oniguruma | 6.9.10 | static library linked into `libcli_jq.so` | BSD-2-Clause | https://github.com/kkos/oniguruma/releases/download/v6.9.10/onig-6.9.10.tar.gz | `build_static_tools` (`--disable-shared --enable-static`) |
| GNU make (added in `.20`) | 4.4.1 | `libcli_make.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/make/make-4.4.1.tar.gz | `build_static_tools` (`--disable-nls`) |
| pkgconf (`pkg-config`, `pkgconf`; added in `.20`) | 2.5.1 | `libcli_pkgconf.so` | ISC (`ISC-pkgconf.txt`) | https://distfiles.ariadne.space/pkgconf/pkgconf-2.5.1.tar.xz | `build_static_tools` (`--disable-shared --enable-static --disable-nls --prefix=/usr`) |
| QuickJS-NG | 0.18.0 | `libqjs_cli.so` | MIT | https://github.com/quickjs-ng/quickjs/archive/refs/tags/v0.18.0.tar.gz | `build_static_tools` (CMake static PIE, non-LTO) |

Notes:

- GNU GPL-3.0 tools are licensed under GPL version 3 **or any later version** (their upstream
  `COPYING` is GPL-3.0; the programs' notices say "either version 3 of the License, or (at your
  option) any later version"). Full text: `GPL-3.0.txt`.
- Zstandard is dual-licensed BSD-3-Clause OR GPL-2.0; both `BSD-3-Clause-zstd.txt` and
  `GPL-2.0.txt` are included.
- XZ Utils' `COPYING` states that `liblzma`, `xz` and `xzdec` are 0BSD, except GNU `getopt_long`
  (lib) which is LGPL-2.1-or-later. `LGPL-2.1.txt` is included.
- jq's `COPYING` also covers David M. Gay's `dtoa.c`/`g_fmt.c`, ICU/decNumber, and NetBSD-related
  notices; the full upstream file is reproduced as `jq.txt`.

## 2. Bionic NDK r28c libraries and network tools

Built by `scripts/build-selfbuilt-userland.sh` (`build_network_tools`, `build_ripgrep`,
`build_tinycc`) with Android NDK r28c (28.2.13676358), API 33 clang, and linked against bionic.

| Component | Version | Bundled artifact(s) | License (SPDX) | Upstream source | Local build / patches |
|---|---|---|---|---|---|
| zlib | 1.3.1 | static `libz` linked into bundled network tools | Zlib | https://zlib.net/fossils/zlib-1.3.1.tar.gz | `build_network_tools` (`--static`) |
| OpenSSL | 4.1.1 | `libul_libcrypto.so`, `libul_libssl.so` | Apache-2.0 | https://github.com/openssl/openssl/releases/download/openssl-4.1.1/openssl-4.1.1.tar.gz | `build_network_tools` (`./Configure android-arm64 ... enable-shared`) |
| PCRE2 | 10.50 | static only (linked into wget build) | BSD-3-Clause WITH PCRE2-exception (JIT optionally BSD-2-Clause; see `PCRE2-LICENSE.txt`) | https://github.com/PCRE2Project/pcre2/releases/download/pcre2-10.50/pcre2-10.50.tar.bz2 | `build_network_tools` (`--disable-shared --enable-static --enable-pcre2-8`) |
| libcurl + curl CLI | 8.24.0 | `libul_libcurl.so`, `libcli_curl.so` | curl license (ISC-style) | https://curl.se/download/curl-8.24.0.tar.xz | `build_network_tools` (`--with-openssl ...`) |
| GNU wget | 1.25.0 | `libcli_wget.so` | GPL-3.0-or-later | https://ftp.gnu.org/gnu/wget/wget-1.25.0.tar.gz | `build_network_tools`; `patches/wget-openssl4.patch`; `patches/wget-tmpdir.patch` |
| Git | 2.98.0 | `libcli_git.so`, `libcli_git_git_remote_http.so`, `libcli_git_git_sh_i18n_envsubst.so` | GPL-2.0-only (tree also contains LGPL-2.1+ `compat/regex`, MIT `sha1dc`, BSD `reftable`; see `GPL-2.0.txt`, `LGPL-2.1.txt`, `MIT.txt`) | https://mirrors.kernel.org/pub/software/scm/git/git-2.98.0.tar.xz | `build_network_tools`; `patches/git-build-shell.patch`; links OpenSSL/curl/zlib |
| TinyCC + runtime + launcher | 0.9.28, commit `0f004a0883c640528d69a006706f867d56c809e5` | `libtcc_cli.so`, `libtcc_wrap.so` (built from `scripts/tccwrap.c`), `libtcc1.a`, `runmain.o`, `bt-exe.o`, `bt-log.o`, `bcheck.o`, `bcheck_run.o` + headers in `assets/toolchains/tcc-runtime.zip` | LGPL-2.1 (upstream `COPYING`; some files additionally permit MIT via `RELICENSING`) | https://github.com/TinyCC/tinycc (commit above; mirror https://repo.or.cz/tinycc.git) | `build_tinycc` (host cross-TCC for runtime objects + bionic NDK TCC); `scripts/tccwrap.c`; `LGPL-2.1.txt` |
| ripgrep | 16.0.0 | `librg.so` | MIT OR Unlicense (dual) | https://github.com/BurntSushi/ripgrep/archive/refs/tags/16.0.0.tar.gz | `build_ripgrep` (Cargo `release-lto`, `aarch64-linux-android`, no PCRE2) |

TinyCC sysroot note: the C headers and Android CRT objects packaged inside
`assets/toolchains/tcc-runtime.zip` come from the Termux `ndk-sysroot` package
`ndk-sysroot_30_aarch64.deb` (https://packages.termux.dev/apt/termux-main/pool/main/n/ndk-sysroot/ndk-sysroot_30_aarch64.deb),
which provides Android NDK system headers and libraries adapted for TCC. They are data files, not
self-built executables; Termux package metadata points to its `NCSA.txt` license file and the
Android NDK headers/CRT carry their own Android/NDK notices.

Bundled data file: `assets/toolchains/cert.pem` is the Mozilla CA certificate bundle downloaded
from https://curl.se/ca/cacert.pem by `build-selfbuilt-userland.sh` if absent. It is certificate
data for TLS verification, not executable code.

## 3. Zstandard loaders and compressed payloads (added in `.17`)

The `.17` release wraps the OpenCode server and static musl CLI payloads in zstd-compressed
containers loaded by small native stubs:

| Component | Version | Bundled artifact(s) | License | Upstream source | Local build / patches |
|---|---|---|---|---|---|
| zstd decompressor amalgamation (`zstddeclib.c`) | 1.6.0 | linked into `libopencode_server.so` (loader stub) and `libcli_loader.so` | BSD-3-Clause OR GPL-2.0-only | https://github.com/facebook/zstd/releases/download/v1.6.0/zstd-1.6.0.tar.gz | Generated in `scripts/build-zstd-loaders.sh` from `lib/` via `build/single_file_libs/combine.py`; compiled with NDK clang |
| Project loader stubs | — | `libopencode_server.so` (loader, replaces raw server), `libcli_loader.so` | Project code (OpenCode Local; see repository `LICENSE`) + zstd decompressor terms | This repository: `scripts/zstd_server_loader.c`, `scripts/zstd_cli_loader.c` | `scripts/build-zstd-loaders.sh` |
| Compressed payload containers | — | `libopencode_server_payload.so`, `libcli_payloads.so` | Contain only the self-built programs listed in §1/§3; no new third-party code | Built from the artifacts above | `scripts/build-zstd-loaders.sh` (`zstd -22 --ultra -q`) |

## 3a. Optional downloadable toolchain packs (added in `.19`)

These components are **not bundled in the APK**. They are self-built by the separate public
repository [`ZuzeTt/opencode-local-toolchains`](https://github.com/ZuzeTt/opencode-local-toolchains)
(release `packs-v1`) and downloaded on demand from Settings → Phone tools → Compilers or via the
MCP toolchain tools. The APK ships only the project's generic in-process loader stub
`libtool_loader.so` (project code, MIT).

The toolchains repository's `manifest.json` is the authoritative list of current pack ids,
versions, sizes, SHA-256 hashes, commands and dependencies; each pack includes its own `notices/`
directory with the full licence texts and upstream sources. Packs currently include:

- `clang` 23.1.8-6 — Clang/LLVM/LLD 23.1.8 built with ThinLTO, bionic/glibc compat layer, NDK r30
  stable API 37 sysroot (Apache-2.0 WITH LLVM-exception; NDK notices Apache-2.0);
- `gcc` 1.1 — GCC-compatible driver aliases backed by the Clang pack (not GNU GCC);
- `rust` 1.100.1-3 and `rust-tools` 1.100.1-3 — Rust compiler/Cargo/std and rustfmt/clippy/rustdoc/
  rust-analyzer built from Rust 1.100.1 with Termux and local patches, ThinLTO, linked against the
  Clang pack (MIT OR Apache-2.0; Cargo third-party notices in the pack);
- `build-tools` 1.4 — CMake 4.5.2, Ninja 1.13.2, Meson 1.13.0, m4, Perl, Autoconf, Automake and
  Libtool (GPL/BSD/Apache/MIT licences; notices in the pack);
- `go-tools` 1.3 — Go 1.27.5 Android arm64 toolchain plus gh, shfmt and delve (BSD/MIT licences;
  notices in the pack);
- `debug-tools` 1.2 — LLDB 23.1.8, lldb-server and GNU GDB 18.1;
- `media-tools` 1.1 — FFmpeg 9.1, Tesseract 5.5.6, leptonica and ImageMagick 7.1.2-38;
- `doc-tools` 1.2 — qpdf 12.4.4, poppler-utils 26.12.0 and pandoc 3.15;
- `shell-tools` 1.2 — ShellCheck 0.12.0.

Corresponding source for the optional packs is the upstream LLVM, Rust, Android NDK and tool
source trees plus the build scripts, patches and packaging files in the toolchains repository; the
zips and manifest are published there in release `packs-v1`.

## 4. OpenCode server and embedded runtime

| Component | Version | Bundled artifact(s) | License | Upstream source | Local build / patches |
|---|---|---|---|---|---|
| OpenCode server | 2.6.7 | `libopencode_server_payload.so` (compressed raw server, loaded by `libopencode_server.so` loader) | MIT (repository root `LICENSE`, Copyright (c) 2026 Anomaly) | https://github.com/anomalyco/opencode.git (tag `v2.6.7`) | `scripts/build-opencode-android.sh`; applies `bd-loser/opencode-bionic` config delta/patches and build.ts tweaks |
| bd-loser opencode-bionic patches/config | branch/tarball fetched at build time | build-time patches only (applied to upstream OpenCode) | Upstream project terms; see repo | https://github.com/bd-loser/opencode-bionic.git | Used by `scripts/build-opencode-android.sh` |
| Bun runtime (host build + bionic standalone runtime) | host 1.4.5; bionic `1.4.5-patched` | embedded/compiled into the server executable (`bun-linux-x64` + `bun-termux` runtime) | MIT (Bun); bionic patch artifact license not separately stated in build script | https://github.com/oven-sh/bun/releases/download/bun-v1.4.5/bun-linux-x64.zip ; https://github.com/bd-loser/bun-termux/releases/download/v1.4.5-patched/bun_1.4.5-patched_aarch64.deb | See `scripts/build-opencode-android.sh` |
| bd-loser bun-pty addon and opencode-pty daemon | bun-pty-v0.4.11; opencode-pty-v0.6.1 (fallback v0.2.0) | bionic PTY support used by the OpenCode build | See upstream projects (license metadata not explicitly captured in build script) | https://github.com/bd-loser/bun-termux/releases (URLs pinned in `scripts/build-opencode-android.sh`) | `scripts/build-opencode-android.sh` |

The compiled OpenCode server also embeds its JavaScript/npm dependencies installed during the
build (`bun install --os="*" --cpu="*" --libc="*"` from the upstream OpenCode lockfile). Those
packages retain their own licenses (predominantly MIT/Apache-2.0/BSD/ISC); their license files are
shipped in the upstream packages/node_modules and can be reproduced by running the pinned build
script. The OpenCode Local fork's own code and scripts are under the repository root `LICENSE`
(MIT).

## 5. Third-party Maven/Android dependencies (not self-built)

The Android app also uses Maven/Gradle dependencies that are **not** self-built and are not covered
by the build scripts above. Each artifact carries its own license; coordinates and versions are
pinned in `android/gradle/libs.versions.toml`. Major examples:

- **Chaquopy** `com.chaquo.python:gradle` / runtime **17.2.0** — MIT (per Gradle POM), embedding
  **CPython 3.14.8** (`com.chaquo.python:target:3.14.8-0`) under the Python Software Foundation
  License (PSF-2.0) and its bundled Python packages (e.g. `attrs`, `pip`, etc.) under their own
  licenses (see `android/app/build/python/.../site-packages/*.dist-info`).
- **AndroidX** (Compose, Activity, Lifecycle, Navigation3, Work, Media3, CameraX, WebKit, Core,
  Glance, ProfileInstaller, etc., versions in `libs.versions.toml`) — predominantly
  **Apache-2.0** (see `Apache-2.0.txt`), with some test-only artifacts and transitive deps under
  their own licenses.
- **WebRTC / Jingle**: `io.getstream:stream-webrtc-android` **1.3.10** — wrapper POM declares
  Apache-2.0; it bundles `libjingle_peerconnection_so.so` (Google WebRTC/Jingle, BSD-3-Clause
  style terms; see the artifact's own notices/license file).
- Other runtime Maven deps listed in `android/gradle/libs.versions.toml` (Kotlin/Coroutines/
  Serialization, OkHttp, Coil, Firebase Messaging, ZXing, jlatexmath, Compose tooling, etc.) —
  retain their respective upstream licenses.

These Maven artifacts are fetched from Google Maven / Maven Central and are not modified by this
repository's native build scripts.

---

## 6. License uncertainties and follow-up notes

1. **bd-loser prebuilt artifacts in the OpenCode server build**: `scripts/build-opencode-android.sh`
   downloads the bionic `bun-termux` runtime (`v1.4.5-patched`), `librust_pty_arm64.so`
   (`bun-pty-v0.4.11`), and `opencode-pty-android-aarch64` (`opencode-pty-v0.6.1` or `v0.2.0`)
   from GitHub releases. The script does not pin source commits or record their exact license
   metadata. Confirm the license/provenance of these artifacts and include their notices before
   relying on this document as a complete audit of the compiled server.
2. **Embedded npm/JS dependencies in the OpenCode server**: the compiled server bundles all
   OpenCode npm dependencies. This document does not enumerate every transitive npm package;
   generate a full SBOM/notices list from the upstream `bun.lock`/`node_modules` of OpenCode 2.6.7
   if required.
3. **TinyCC sysroot data**: `tcc-runtime.zip` includes Termux `ndk-sysroot` headers and CRT
   objects (package metadata copyright points to `NCSA.txt`; Android NDK headers/CRT have their
   own notices). These are data, not self-built executables, and the Termux package does not ship
   the referenced license file in the extracted usr tree used by the build script. Include the
   Android NDK/Termux notices if strict notice compliance for the sysroot data is required.
4. **CA bundle `cert.pem`**: downloaded certificate data from curl.se; not code, and certificate
   licensing/terms follow the CA/Browser Forum/Mozilla bundle terms rather than a software license.
5. **XZ Utils**: built `xz`/`xzdec` are 0BSD per upstream `COPYING`; the optional GNU
   `getopt_long` fallback is LGPL-2.1-or-later and `LGPL-2.1.txt` is included. Confirm at release
   time whether musl provided `getopt_long` (no LGPL code linked) or the bundled fallback was used.
6. **Git composite licensing**: Git's top-level `COPYING` is GPL-2.0-only, while the source tree
   includes some LGPL-2.1+ (`compat/regex`), MIT (`sha1dc`) and BSD (`reftable`) components. All
   three license texts are included; the shipped git binaries are treated as GPL-2.0-only.
7. **PCRE2**: `PCRE2-LICENSE.txt` is BSD-3-Clause WITH PCRE2-exception; if JIT is enabled in a
   build, its separate 2-clause BSD terms (noted in the upstream LICENCE file) also apply. Only
   static PCRE2 is linked into the wget build and no standalone PCRE2 shared library is shipped.
8. **Maven transitive dependencies**: not audited file-by-file here; the versions are pinned in
   `android/gradle/libs.versions.toml` and their Maven POMs/licenses apply.
