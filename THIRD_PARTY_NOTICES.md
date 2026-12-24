# Third-Party Notices and GPL/LGPL Compliance

This document covers the third-party software bundled in **OpenCode Local** (`ai.opencode.mobilecode.local`),
release **0.9.11-local.25** (Android arm64-v8a APK). It lists the exact component versions, licenses,
upstream source archives, the scripts and patches used to build them in this repository, and how to
obtain the complete corresponding source for GPL/LGPL-covered binaries.

Full license texts are collected in [`docs/local/licenses/`](docs/local/licenses/):

| License | Local text |
|---|---|
| GNU GPL v2.0 | [`GPL-2.0.txt`](docs/local/licenses/GPL-2.0.txt) |
| GNU GPL v3.0 | [`GPL-3.0.txt`](docs/local/licenses/GPL-3.0.txt) |
| GNU LGPL v2.1 | [`LGPL-2.1.txt`](docs/local/licenses/LGPL-2.1.txt) |
| Apache License 2.0 | [`Apache-2.0.txt`](docs/local/licenses/Apache-2.0.txt) |
| MIT | [`MIT.txt`](docs/local/licenses/MIT.txt), [`MIT-quickjs.txt`](docs/local/licenses/MIT-quickjs.txt), [`MIT-ripgrep.txt`](docs/local/licenses/MIT-ripgrep.txt) |
| ISC (pkgconf) | [`ISC-pkgconf.txt`](docs/local/licenses/ISC-pkgconf.txt) |
| BSD 0-Clause (0BSD, XZ Utils) | [`BSD-0-Clause-xz.txt`](docs/local/licenses/BSD-0-Clause-xz.txt) |
| BSD 2-Clause (Oniguruma) | [`BSD-2-Clause-oniguruma.txt`](docs/local/licenses/BSD-2-Clause-oniguruma.txt) |
| BSD 3-Clause (Zstandard) | [`BSD-3-Clause-zstd.txt`](docs/local/licenses/BSD-3-Clause-zstd.txt) |
| bzip2 license | [`bzip2.txt`](docs/local/licenses/bzip2.txt) |
| curl license | [`curl.txt`](docs/local/licenses/curl.txt) |
| jq license (MIT + bundled notices) | [`jq.txt`](docs/local/licenses/jq.txt) |
| PCRE2 license (BSD-3-Clause WITH PCRE2-exception) | [`PCRE2-LICENSE.txt`](docs/local/licenses/PCRE2-LICENSE.txt) |
| zlib license | [`zlib.txt`](docs/local/licenses/zlib.txt) |
| Unlicense (ripgrep alternative) | [`Unlicense.txt`](docs/local/licenses/Unlicense.txt) |

The GPL-2.0, GPL-3.0, LGPL-2.1 and Apache-2.0 texts were copied verbatim from the system
`common-licenses` texts (standard FSF / Apache texts). The remaining texts were copied from the
corresponding upstream source trees listed below.

## Corresponding source and written offer

All native executables and shared libraries in the APK are self-built from the upstream sources
pinned below by scripts in this repository, with the exceptions noted in
[Third-party Maven/Android dependencies](#5-third-party-mavenandroid-dependencies-not-self-built),
the Termux `ndk-sysroot` headers/CRT data in the TinyCC section, and the CA certificate bundle data.

Build entry points in this repository:

- [`scripts/fetch-native.sh`](scripts/fetch-native.sh) — runs the three build steps below.
- [`scripts/build-selfbuilt-userland.sh`](scripts/build-selfbuilt-userland.sh) — builds the
  static musl PIE CLI tools with Zig 0.17.1 (`-flto` for the static tools; QuickJS-NG is non-LTO),
  the NDK r28c bionic libraries/tools, ripgrep, and TinyCC + its self-built runtime objects.
- [`scripts/build-zstd-loaders.sh`](scripts/build-zstd-loaders.sh) — builds the zstd loader
  stubs (`scripts/zstd_server_loader.c`, `scripts/zstd_cli_loader.c`) against the zstd 1.6.0
  decompressor amalgamation generated from `zstd-1.6.0` (`build/single_file_libs/combine.py`), and
  compresses the server payload and static CLI payloads with `zstd -22 --ultra`.
- [`scripts/build-opencode-android.sh`](scripts/build-opencode-android.sh) — builds the
  OpenCode 2.6.7 server for Android/bionic.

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
  the native TUI library.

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
release of `0.9.11-local.17`, for no more than the cost of distributing the source. No additional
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
`libcli_xargs.so`, `libcli_xz.so`, `libcli_xzdec.so`, `libcli_zstd.so` (plus `libcli_cmp.so`
alias/generated targets; 21 static payload frames, 132 command aliases in `.20`).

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

## 3a. Optional downloadable compiler toolchains (added in `.19`)

These components are **not bundled in the APK**. They are self-built by the separate public
repository [`ZuzeTt/opencode-local-toolchains`](https://github.com/ZuzeTt/opencode-local-toolchains)
(release `packs-v1`) and downloaded on demand from Settings → Phone tools → Compilers. The APK ships
only the project's generic in-process loader stub `libtool_loader.so` (project code, MIT).

| Component | Version | Artifact | License | Upstream source | Local build / patches |
|---|---|---|---|---|---|
| Clang / LLVM / LLD | 23.1.8 | `clang-23.1.8-arm64.zip` (63,198,211 bytes; SHA-256 `5663439159b6354c9325ad915bf5cc4695fd8486947c066f1632d505edf4c99f`) | Apache-2.0 WITH LLVM-exception (`notices/LLVM-LICENSE.txt` in the pack) | https://github.com/llvm/llvm-project/releases/download/llvmorg-23.1.8/llvm-project-23.1.8.src.tar.xz | `scripts/build-llvm.sh`, `scripts/package-clang.sh` in the toolchains repo (NDK r28c, arm64/API 33; only clang/lld/LLVM binutils + resource headers) |
| Android NDK sysroot/resource headers and compiler runtime | NDK r28c (sysroot headers/libs API 33; compiler-rt/libunwind from clang 19 in NDK r28c) | included in the Clang pack (`sysroot/`, `lib/clang/23/lib/...`) | Apache-2.0 (`notices/NDK-NOTICE.txt` in the pack) | https://dl.google.com/android/repository/android-ndk-r28c-linux.zip | Packaged by `scripts/package-clang.sh` |
| Rust compiler, Cargo, standard library | 1.100.1 (Cargo 0.101.0 / cargo 1.100.1) | `rust-1.100.1-arm64.zip` (86,489,560 bytes; SHA-256 `f584f810e50e983743ebfc95d49522b4d5902bd2991b58d5e0946cbc4a34ab5e`) | MIT OR Apache-2.0; Cargo third-party notices included in pack `notices/` | https://static.rust-lang.org/dist/rustc-1.100.1-src.tar.xz | `scripts/build-rust.sh`, `scripts/package-rust.sh` + `patches/rust/0001–0017` in the toolchains repo; Termux Android patches + local patches; built against the LLVM 23 above |
| Rust tools (rustfmt/cargo-fmt, cargo-clippy/clippy-driver, rustdoc, rust-analyzer, rust-analyzer-proc-macro-srv) — added in `.22` | 1.100.1-3 | `rust-tools-1.100.1-arm64.zip` (25,023,031 bytes; SHA-256 `0a2fa689a5dfa9704b1313578754c3ae3debae5ed64cae47d8367f61fd662451`) | MIT OR Apache-2.0; notices copied from the Rust pack | Same Rust 1.100.1 source tree (in-tree tools) | `scripts/build-rust-tools.sh`, `scripts/package-rust-tools.sh`; patches 0016/0017; ThinLTO `-O3` |
| Build tools (CMake 4.5.2, Ninja 1.13.2, Meson 1.13.0, m4 1.4.21, Perl 5.44.0 + perl-cross 1.6.5, Autoconf 2.73, Automake 1.20, Libtool 2.6.2) — added in `.23` | 1.3 | `build-tools-1.3-arm64.zip` (23,944,471 bytes; SHA-256 `a9402c7efe0dbfd3106ba28767000fada7f7e31a28e80a5eebc7298ee358499f`) | BSD-3-Clause (CMake), Apache-2.0 (Ninja), Apache-2.0 (Meson), GPL-3.0-or-later (m4, Autoconf, Automake, Libtool, Perl Artistic/GPL); notices bundled in pack `notices/` | CMake https://cmake.org/files/v4.5/cmake-4.5.2.tar.gz; Ninja https://github.com/ninja-build/ninja/archive/refs/tags/v1.13.2.tar.gz; Meson https://pypi.org/project/meson/1.13.0/; m4 https://ftp.gnu.org/gnu/m4/m4-1.4.21.tar.xz; Perl https://www.cpan.org/src/5.0/perl-5.44.0.tar.xz + https://github.com/arsv/perl-cross/archive/refs/tags/1.6.5.tar.gz; Autoconf/Automake/Libtool https://ftp.gnu.org/gnu/ | Pack `build-tools` in `ZuzeTt/opencode-local-toolchains`; `scripts/package-build-tools.sh`, `patches/cmake/0001-android-build.patch`; built with NDK r28c clang `-O3`/ThinLTO |
| Go tools (Go 1.27.5 toolchain, gh 2.108.0, shfmt 3.15.0, delve 1.28.0) — added in `.24` | 1.2 | `go-tools-1.2-arm64.zip` (84,334,681 bytes; SHA-256 `39f76cc034c6cb1e18054407b476eb7e9e2f45b97ee930459c39c1f9021702ce`) | BSD-3-Clause (Go), MIT (gh, shfmt, delve); notices bundled in pack `notices/` | Go https://go.dev/dl/go1.27.5.src.tar.gz; gh https://github.com/cli/cli; shfmt https://github.com/mvdan/sh; delve https://github.com/go-delve/delve | Pack `go-tools` in `ZuzeTt/opencode-local-toolchains`; `scripts/package-go-tools.sh`, `patches/go/`; Go toolchain cross-built from source; gh/shfmt/dlv built with host Go `-trimpath -ldflags="-s -w"` |
| Media tools (FFmpeg 9.1, Tesseract 5.5.6, leptonica 1.87.0, ImageMagick 7.1.2-38, DejaVuSans) — added in `.25` | 1.1 | `media-tools-1.1-arm64.zip` (34,440,570 bytes; SHA-256 `8359b911f51ee917a54e476cce9f79ca9f98de332dd10e2ef951d46f51f618dc`) | LGPL-2.1+/GPL-3.0 (FFmpeg build configured without --enable-gpl), Apache-2.0 (Tesseract/Leptonica), ImageMagick License; notices in pack `notices/` | https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz, https://github.com/tesseract-ocr/tesseract, https://github.com/DanBloomberg/leptonica, https://github.com/ImageMagick/ImageMagick, https://github.com/tesseract-ocr/tessdata_fast | Pack `media-tools` in `ZuzeTt/opencode-local-toolchains`; `scripts/package-media-tools.sh` |
| Document tools (qpdf 12.4.4, poppler-utils 26.12.0, pandoc 3.15 GHC-cross) — added in `.25`, GHC-cross 1.2 | 1.2 | `doc-tools-1.2-arm64.zip` (65 MB; SHA-256 `eea261f4885c6269c8f65855948813020db5e1be16d368e7576e24afd7e1440c`) | Apache-2.0 (qpdf), GPL-2.0+ (poppler), GPL-2.0+ (pandoc), GHC RTS BSD-3, LGPL/MIT runtime libs; notices in pack | https://github.com/qpdf/qpdf, https://poppler.freedesktop.org, https://github.com/jgm/pandoc, Termux ghc-cross-tools | Pack `doc-tools`; qpdf/poppler NDK clang -O3; pandoc cross-compiled with GHC 9.12.2 (ghc-cross) + bundled Termux runtime libs |
| Shell tools (ShellCheck 0.12.0 GHC-cross) — added in `.25`, GHC-cross 1.2 | 1.2 | `shell-tools-1.2-arm64.zip` (5.1 MB; SHA-256 `d68bd276e5f9732f876d1687377c2f8ca48169a6465a7c3ac9e5c1793513e442`) | GPL-3.0-or-later, GHC RTS BSD-3, LGPL/MIT runtime libs | https://github.com/koalaman/shellcheck, Termux ghc-cross-tools | Pack `shell-tools`; GHC 9.12.2 cross-compiled from source + bundled runtime libs |
| OpenSSL (vendored into Cargo), curl, libgit2, zlib-rs and other Cargo crate dependencies | OpenSSL 3.6.3 (openssl-src 300.6.1+3.6.3); curl 8.21.0 (curl-sys 0.4.90); libgit2 1.9.1 (libgit2-sys); versions pinned by `src/tools/cargo/Cargo.lock` in Rust 1.100.1 | statically linked into `rust/bin/cargo` (and `rustc_driver` where applicable) | OpenSSL: Apache-2.0 (OpenSSL 3); curl: curl license; libgit2: GPL-2.0 WITH linking exception; other crates: their respective MIT/Apache-2.0/BSD/ISC licenses (listed in `CARGO-LICENSE-THIRD-PARTY.txt` / crate metadata) | Upstream crates fetched from crates.io by Cargo at build time (`Cargo.lock` pinned); OpenSSL from the vendored `openssl-src` crate | Built by `scripts/build-rust.sh` with Cargo `vendored-openssl` and patch 0015 (keep stdio on Android) |

Corresponding source for the optional packs is the upstream LLVM 23.1.8, Rust 1.100.1 and Android
NDK r28c source trees plus the build scripts/patches in the toolchains repository; the zips and
manifest are published there in release `packs-v1`.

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
