#!/usr/bin/env bash
# Self-build every remaining bundled native binary from source (only OpenCode's
# libopencode_server.so has a separate script) and package them into the APK:
#
#   - static musl PIE CLI tools (bash, GNU coreutils/sed/gawk/findutils/tar/xz/zstd/
#     diffutils/grep/gzip/bzip2, jq, QuickJS-NG) built with Zig 0.17.x
#   - Android NDK bionic network tools (OpenSSL, zlib, pcre2, libcurl, curl, wget, git)
#   - ripgrep (Rust, aarch64-linux-android, no PCRE2)
#   - TinyCC 0.9.28 (bionic), its self-built libtcc1.a/backtrace objects and wrapper
#
# The TCC sysroot C headers and Android CRT objects come from the Termux
# `ndk-sysroot` package (the same Android NDK sysroot headers adapted for TCC);
# all executables and shared libraries are compiled here from source.
#
# Requirements on the build host:
#   zig (0.17.x; override with ZIG=/path/to/zig), clang, cmake, make, patch,
#   curl, tar, xz, ar, git, Rust stable with aarch64-linux-android std,
#   Android NDK r28c (ANDROID_NDK_HOME/ANDROID_HOME auto-detected).
#
# Outputs: jniLibs/arm64-v8a/libcli_*.so, libqjs_cli.so, librg.so,
# libtcc_cli.so, libtcc_wrap.so, libul_*.so + assets/toolchains/{userland-map.txt,
# tcc-runtime.zip,cert.pem}. Existing build directories are reused incrementally
# (set FORCE_REBUILD=1 to reconfigure/rebuild every package).

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
ASSETS="$ROOT/android/app/src/main/assets/toolchains"
WORK="${OPENCODE_SELF_BUILD_DIR:-$HOME/.cache/opencode-local-selfbuild/userland}"
DL="$WORK/dl"
SRCDIR="$WORK/src"
BUILDDIR="$WORK/build"
PREFIX_MUSL="$WORK/prefix/musl"
PREFIX_NDK="$WORK/prefix/ndk"
OUT="$WORK/out"
STAMPS="$OUT/.stamps"
TCC_COMMIT=0f004a0883c640528d69a006706f867d56c809e5
JOBS="${JOBS:-$(nproc 2>/dev/null || echo 4)}"
FORCE_REBUILD="${FORCE_REBUILD:-0}"

mkdir -p "$DL" "$SRCDIR" "$BUILDDIR" "$PREFIX_MUSL" "$PREFIX_NDK" "$OUT" "$STAMPS" "$DEST" "$ASSETS"

log() { printf '\n==> %s\n' "$*"; }
die() { printf 'error: %s\n' "$*" >&2; exit 1; }

# ---------------------------------------------------------------------------
# Host toolchain discovery
# ---------------------------------------------------------------------------
ZIG="${ZIG:-$(command -v zig || true)}"
[ -n "$ZIG" ] && [ -x "$ZIG" ] || die "zig 0.17.x not found (set ZIG=/path/to/zig)"
HOST_CLANG="${HOST_CLANG:-$(command -v clang || true)}"
[ -n "$HOST_CLANG" ] || die "host clang not found (set HOST_CLANG)"
command -v make >/dev/null || die "make not found"
command -v cmake >/dev/null || die "cmake not found"
command -v patch >/dev/null || die "patch not found"
command -v curl >/dev/null || die "curl not found"
command -v perl >/dev/null || die "perl not found (needed for OpenSSL Configure)"
command -v git >/dev/null || die "git not found"

find_ndk() {
  local c
  for c in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" "${ANDROID_HOME:-}/ndk/28.2.13676358" \
           /mnt/disk_sdb3/Android-Studio/Sdk/ndk/28.2.13676358 ${ANDROID_HOME:-}/ndk/*; do
    [ -n "$c" ] || continue
    if [ -x "$c/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang" ]; then
      printf '%s\n' "$c"
      return 0
    fi
  done
  return 1
}
NDK="$(find_ndk || true)"
[ -n "$NDK" ] || die "Android NDK r28c (aarch64-linux-android33-clang) not found (set ANDROID_NDK_HOME)"
NDK_BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC_NDK="$NDK_BIN/aarch64-linux-android33-clang"
CXX_NDK="$NDK_BIN/aarch64-linux-android33-clang++"
AR_NDK="$NDK_BIN/llvm-ar"
RANLIB_NDK="$NDK_BIN/llvm-ranlib"
STRIP_NDK="$NDK_BIN/llvm-strip"

if [ -x "$HOME/.rustup/toolchains/stable-x86_64-unknown-linux-gnu/bin/cargo" ]; then
  CARGO="${CARGO:-$HOME/.rustup/toolchains/stable-x86_64-unknown-linux-gnu/bin/cargo}"
  RUSTC="${RUSTC:-$HOME/.rustup/toolchains/stable-x86_64-unknown-linux-gnu/bin/rustc}"
else
  CARGO="${CARGO:-$(command -v cargo || true)}"
  RUSTC="${RUSTC:-$(command -v rustc || true)}"
fi
[ -n "$CARGO" ] && [ -x "$CARGO" ] || die "Rust cargo not found"
[ -n "$RUSTC" ] && [ -x "$RUSTC" ] || die "Rust rustc not found"
RUST_SYSROOT="$("$RUSTC" --print sysroot)"
[ -d "$RUST_SYSROOT/lib/rustlib/aarch64-linux-android" ] || \
  die "Rust target aarch64-linux-android is not installed (rustup target add aarch64-linux-android)"

PATH="$(dirname "$ZIG"):$(dirname "$CARGO"):$NDK_BIN:$PATH"
export PATH

# zstd's Makefile passes CC through shell commands; use a wrapper so CC has no spaces.
ZIGCC="$WORK/bin/zigcc"
mkdir -p "$WORK/bin"
cat > "$ZIGCC" <<EOF
#!/bin/sh
exec "$ZIG" cc -target aarch64-linux-musl "\$@"
EOF
chmod 755 "$ZIGCC"

# ---------------------------------------------------------------------------
# Download / extract / patch helpers
# ---------------------------------------------------------------------------
fetch() { # fetch <filename> <url>
  local name="$1" url="$2"
  if [ ! -s "$DL/$name" ]; then
    log "download $name"
    curl -fsSL --retry 3 -o "$DL/$name.part" "$url"
    mv "$DL/$name.part" "$DL/$name"
  fi
}

prepare_tar() { # prepare_tar <archive> <top-dir>
  local archive="$1" dir="$2"
  if [ ! -d "$SRCDIR/$dir" ]; then
    log "extract $archive"
    tar -xf "$DL/$archive" -C "$SRCDIR"
  fi
  [ -d "$SRCDIR/$dir" ] || die "archive $archive did not create $SRCDIR/$dir"
}

apply_patch() { # apply_patch <top-dir> <patch-file>
  local dir="$SRCDIR/$1" p="$2"
  if patch -d "$dir" -p1 -N --dry-run --batch --silent < "$p" >/dev/null 2>&1; then
    log "patch $(basename "$dir") <- $(basename "$p")"
    patch -d "$dir" -p1 -N --batch < "$p"
  elif patch -d "$dir" -p1 -R --dry-run --batch --silent < "$p" >/dev/null 2>&1; then
    return 0
  else
    die "cannot apply $(basename "$p") to $dir"
  fi
}


# GNU gnulib's xreallocarray/xirealloc expect reallocarray(NULL, 0, s) to return
# non-NULL (glibc behavior). musl returns NULL for realloc(ptr, 0), so make
# zero-sized checked allocations request one byte instead.
patch_zero_alloc() { # patch_zero_alloc <source-dir>
  local dir="$1"
  python3 - "$dir" <<'PY_ZERO'
import os, re, sys
root = sys.argv[1]
changed = []
for base, dirs, names in os.walk(root):
    if "xmalloc.c" not in names:
        continue
    p = os.path.join(base, "xmalloc.c")
    s = open(p, encoding="utf-8").read()
    o = s
    s = re.sub(r"\bireallocarray \(p, n, s\)", "ireallocarray (p, n ? n : 1, s ? s : 1)", s)
    s = re.sub(r"\breallocarray \(p, n, s\)", "reallocarray (p, n ? n : 1, s ? s : 1)", s)
    s = re.sub(r"\birealloc \(p, s\)", "irealloc (p, s ? s : 1)", s)
    s = re.sub(r"\brealloc \(p, s\)", "realloc (p, s ? s : 1)", s)
    if s != o:
        open(p, "w", encoding="utf-8").write(s)
        changed.append(os.path.relpath(p, root))
if changed:
    print("  zero-alloc compat:", ", ".join(changed))
PY_ZERO
}

stamp_ok() { # stamp_ok <name>
  [ -f "$STAMPS/$1.ok" ] && [ "$FORCE_REBUILD" != "1" ]
}

mark_ok() { touch "$STAMPS/$1.ok"; }

# ---------------------------------------------------------------------------
# 1. Static musl PIE CLI tools (Zig)
# ---------------------------------------------------------------------------
# LTO for static musl tools (QuickJS below stays non-LTO: its static-PIE binary grows with LTO).
S_CONFIGURE_CFLAGS="-Os -fno-stack-protector -ffunction-sections -fdata-sections -fPIE"
S_CONFIGURE_LDFLAGS="-fPIE -pie -static -s -Wl,--gc-sections"
S_CFLAGS="$S_CONFIGURE_CFLAGS -flto"
S_LDFLAGS="-fPIE -pie -static -flto -s -Wl,--gc-sections"
MUSL_CONFIGURE_COMMON=(--host=aarch64-linux-musl --build=x86_64-pc-linux-gnu --disable-nls --disable-gcc-warnings)
GL_CACHE=(gl_cv_func_strcasecmp_works=yes gl_cv_func_strncasecmp_works=yes)
export CC="$ZIGCC" CXX="$ZIG c++ -target aarch64-linux-musl" AR="zig ar" RANLIB="zig ranlib"
# Static-musl path shim (maps /tmp, /bin, /usr/bin) + wrapped libc entry points for bash/coreutils.
OC_SHIM_SRC="$ROOT/scripts/patches/oc_path_shim.c"
OC_SHIM_OBJ="$WORK/oc_path_shim.o"
OC_WRAP_FLAGS='-Wl,--wrap=open,--wrap=open64,--wrap=openat,--wrap=openat64,--wrap=access,--wrap=faccessat,--wrap=stat,--wrap=lstat,--wrap=fstatat,--wrap=fopen,--wrap=fopen64,--wrap=opendir,--wrap=unlink,--wrap=unlinkat,--wrap=mkdir,--wrap=mkdirat,--wrap=rename,--wrap=renameat,--wrap=execve,--wrap=execv,--wrap=execvp'
"$ZIGCC" -O2 -fPIC -fno-stack-protector -c "$OC_SHIM_SRC" -o "$OC_SHIM_OBJ"
S_WRAP_LDFLAGS="$S_LDFLAGS $OC_WRAP_FLAGS $OC_SHIM_OBJ"
export CFLAGS="$S_CONFIGURE_CFLAGS" CXXFLAGS="$S_CONFIGURE_CFLAGS" LDFLAGS="$S_CONFIGURE_LDFLAGS"
export CONFIG_SHELL=/bin/bash MAKEINFO=true HELP2MAN=true

build_static_tools() {
  log "Static musl tools (Zig)"

  fetch zstd-1.6.0.tar.gz https://github.com/facebook/zstd/releases/download/v1.6.0/zstd-1.6.0.tar.gz
  prepare_tar zstd-1.6.0.tar.gz zstd-1.6.0
  if ! stamp_ok zstd; then
    (cd "$SRCDIR/zstd-1.6.0" && MAKELEVEL=0 make -j"$JOBS" zstd CC="$ZIGCC" AR="zig ar" RANLIB="zig ranlib" \
      CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS" HAVE_ZLIB=0 HAVE_LZMA=0 HAVE_LZ4=0)
    install -m 755 "$SRCDIR/zstd-1.6.0/programs/zstd" "$OUT/libcli_zstd.so"
    mark_ok zstd
  fi

  fetch sed-4.10.tar.xz https://ftp.gnu.org/gnu/sed/sed-4.10.tar.xz
  prepare_tar sed-4.10.tar.xz sed-4.10
  patch_zero_alloc "$SRCDIR/sed-4.10"
  if ! stamp_ok sed; then
    (cd "$SRCDIR/sed-4.10" && [ -f Makefile ] || ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" --without-selinux)
    (cd "$SRCDIR/sed-4.10" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/sed-4.10/sed/sed" "$OUT/libcli_sed.so"
    mark_ok sed
  fi

  fetch gzip-1.15.tar.xz https://ftp.gnu.org/gnu/gzip/gzip-1.15.tar.xz
  prepare_tar gzip-1.15.tar.xz gzip-1.15
  patch_zero_alloc "$SRCDIR/gzip-1.15"
  apply_patch gzip-1.15 "$ROOT/scripts/patches/gzip-head.patch"
  if ! stamp_ok gzip; then
    (cd "$SRCDIR/gzip-1.15" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}")
    (cd "$SRCDIR/gzip-1.15" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/gzip-1.15/gzip" "$OUT/libcli_gzip.so"
    mark_ok gzip
  fi

  fetch diffutils-3.12.tar.xz https://ftp.gnu.org/gnu/diffutils/diffutils-3.12.tar.xz
  prepare_tar diffutils-3.12.tar.xz diffutils-3.12
  patch_zero_alloc "$SRCDIR/diffutils-3.12"
  if ! stamp_ok diffutils; then
    (cd "$SRCDIR/diffutils-3.12" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}")
    (cd "$SRCDIR/diffutils-3.12" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    for t in diff diff3 sdiff cmp; do
      install -m 755 "$SRCDIR/diffutils-3.12/src/$t" "$OUT/libcli_$t.so"
    done
    mark_ok diffutils
  fi

  fetch grep-3.12.tar.xz https://ftp.gnu.org/gnu/grep/grep-3.12.tar.xz
  prepare_tar grep-3.12.tar.xz grep-3.12
  patch_zero_alloc "$SRCDIR/grep-3.12"
  if ! stamp_ok grep; then
    (cd "$SRCDIR/grep-3.12" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" --disable-perl-regexp)
    (cd "$SRCDIR/grep-3.12" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/grep-3.12/src/grep" "$OUT/libcli_grep.so"
    mark_ok grep
  fi

  fetch findutils-4.11.0.tar.xz https://ftp.gnu.org/gnu/findutils/findutils-4.11.0.tar.xz
  prepare_tar findutils-4.11.0.tar.xz findutils-4.11.0
  patch_zero_alloc "$SRCDIR/findutils-4.11.0"
  if ! stamp_ok findutils; then
    (cd "$SRCDIR/findutils-4.11.0" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" --without-selinux)
    (cd "$SRCDIR/findutils-4.11.0" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/findutils-4.11.0/find/find" "$OUT/libcli_find.so"
    install -m 755 "$SRCDIR/findutils-4.11.0/xargs/xargs" "$OUT/libcli_xargs.so"
    mark_ok findutils
  fi

  fetch tar-1.35.tar.xz https://ftp.gnu.org/gnu/tar/tar-1.35.tar.xz
  prepare_tar tar-1.35.tar.xz tar-1.35
  patch_zero_alloc "$SRCDIR/tar-1.35"
  if ! stamp_ok tar; then
    (cd "$SRCDIR/tar-1.35" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" --without-selinux)
    (cd "$SRCDIR/tar-1.35" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/tar-1.35/src/tar" "$OUT/libcli_tar.so"
    mark_ok tar
  fi

  fetch gawk-5.4.2.tar.xz https://ftp.gnu.org/gnu/gawk/gawk-5.4.2.tar.xz
  prepare_tar gawk-5.4.2.tar.xz gawk-5.4.2
  patch_zero_alloc "$SRCDIR/gawk-5.4.2"
  if ! stamp_ok gawk; then
    (cd "$SRCDIR/gawk-5.4.2" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" \
      --disable-extensions --disable-mpfr --disable-libsigsegv \
      gl_cv_func_strcasecmp_works=yes gl_cv_func_strncasecmp_works=yes)
    (cd "$SRCDIR/gawk-5.4.2" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/gawk-5.4.2/gawk" "$OUT/libcli_gawk.so"
    mark_ok gawk
  fi

  fetch bzip2-1.0.8.tar.gz https://sourceware.org/pub/bzip2/bzip2-1.0.8.tar.gz
  prepare_tar bzip2-1.0.8.tar.gz bzip2-1.0.8
  if ! stamp_ok bzip2; then
    (cd "$SRCDIR/bzip2-1.0.8" && make -j"$JOBS" CC="$ZIGCC" AR="zig ar" RANLIB="zig ranlib" \
      CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS" bzip2)
    install -m 755 "$SRCDIR/bzip2-1.0.8/bzip2" "$OUT/libcli_bzip2.so"
    mark_ok bzip2
  fi

  fetch xz-5.8.5.tar.xz https://github.com/tukaani-project/xz/releases/download/v5.8.5/xz-5.8.5.tar.xz
  prepare_tar xz-5.8.5.tar.xz xz-5.8.5
  if ! stamp_ok xz; then
    (cd "$SRCDIR/xz-5.8.5" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" \
      --disable-shared --enable-static --disable-doc --disable-scripts --disable-ifunc)
    (cd "$SRCDIR/xz-5.8.5" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/xz-5.8.5/src/xz/xz" "$OUT/libcli_xz.so"
    install -m 755 "$SRCDIR/xz-5.8.5/src/xzdec/xzdec" "$OUT/libcli_xzdec.so"
    mark_ok xz
  fi

  fetch coreutils-9.12.tar.xz https://ftp.gnu.org/gnu/coreutils/coreutils-9.12.tar.xz
  prepare_tar coreutils-9.12.tar.xz coreutils-9.12
  patch_zero_alloc "$SRCDIR/coreutils-9.12"
  if ! stamp_ok coreutils; then
    (cd "$SRCDIR/coreutils-9.12" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" \
      --without-selinux --enable-single-binary=symlinks)
    (cd "$SRCDIR/coreutils-9.12" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_WRAP_LDFLAGS")
    install -m 755 "$SRCDIR/coreutils-9.12/src/coreutils" "$OUT/libcli_coreutils.so"
    mark_ok coreutils
  fi

  fetch bash-5.3.tar.gz https://ftp.gnu.org/gnu/bash/bash-5.3.tar.gz
  prepare_tar bash-5.3.tar.gz bash-5.3
  patch_zero_alloc "$SRCDIR/bash-5.3"
  # Android W^X: on EACCES in shell_execve, run scripts via their interpreter/bash and ELF
  # binaries via `oc-run` instead of failing with "Permission denied".
  apply_patch bash-5.3 "$ROOT/scripts/patches/bash-android-exec-fallback.patch"
  if ! stamp_ok bash; then
    (cd "$SRCDIR/bash-5.3" && CFLAGS="$S_CONFIGURE_CFLAGS -std=gnu17" ./configure "${MUSL_CONFIGURE_COMMON[@]}" "${GL_CACHE[@]}" \
      --without-bash-malloc --enable-multibyte --without-installed-readline \
      bash_cv_job_control_missing=present bash_cv_sys_siglist=yes \
      bash_cv_func_sigsetjmp=present bash_cv_unusable_rtsigs=no \
      ac_cv_func_mbsnrtowcs=no bash_cv_dev_fd=whacky bash_cv_getcwd_malloc=yes)
    (cd "$SRCDIR/bash-5.3" && make -j"$JOBS" CFLAGS="$S_CFLAGS -std=gnu17" LDFLAGS="$S_WRAP_LDFLAGS" \
      CFLAGS_FOR_BUILD="-g -O2 -DCROSS_COMPILING -std=gnu17")
    install -m 755 "$SRCDIR/bash-5.3/bash" "$OUT/libcli_bash.so"
    mark_ok bash
  fi

  fetch make-4.4.1.tar.gz https://ftp.gnu.org/gnu/make/make-4.4.1.tar.gz
  prepare_tar make-4.4.1.tar.gz make-4.4.1
  patch_zero_alloc "$SRCDIR/make-4.4.1"
  if ! stamp_ok make; then
    (cd "$SRCDIR/make-4.4.1" && ./configure "${MUSL_CONFIGURE_COMMON[@]}" --disable-nls)
    (cd "$SRCDIR/make-4.4.1" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_WRAP_LDFLAGS")
    install -m 755 "$SRCDIR/make-4.4.1/make" "$OUT/libcli_make.so"
    mark_ok make
  fi

  fetch pkgconf-2.5.1.tar.xz https://distfiles.ariadne.space/pkgconf/pkgconf-2.5.1.tar.xz
  prepare_tar pkgconf-2.5.1.tar.xz pkgconf-2.5.1
  if ! stamp_ok pkgconf; then
    (cd "$SRCDIR/pkgconf-2.5.1" && ./configure --host=aarch64-linux-musl --build=x86_64-pc-linux-gnu \
      --disable-shared --enable-static --disable-nls --prefix=/usr)
    (cd "$SRCDIR/pkgconf-2.5.1" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS")
    install -m 755 "$SRCDIR/pkgconf-2.5.1/pkgconf" "$OUT/libcli_pkgconf.so"
    mark_ok pkgconf
  fi

  fetch onig-6.9.10.tar.gz https://github.com/kkos/oniguruma/releases/download/v6.9.10/onig-6.9.10.tar.gz
  prepare_tar onig-6.9.10.tar.gz onig-6.9.10
  if ! stamp_ok oniguruma; then
    (cd "$SRCDIR/onig-6.9.10" && ./configure --host=aarch64-linux-musl --build=x86_64-pc-linux-gnu \
      --prefix="$PREFIX_MUSL" --disable-shared --enable-static --disable-dependency-tracking)
    (cd "$SRCDIR/onig-6.9.10" && make -j"$JOBS" CFLAGS="$S_CFLAGS" LDFLAGS="$S_LDFLAGS" && make install)
    mark_ok oniguruma
  fi

  fetch jq-1.8.2.tar.gz https://github.com/jqlang/jq/releases/download/jq-1.8.2/jq-1.8.2.tar.gz
  prepare_tar jq-1.8.2.tar.gz jq-1.8.2
  if ! stamp_ok jq; then
    (cd "$SRCDIR/jq-1.8.2" && ./configure --host=aarch64-linux-musl --build=x86_64-pc-linux-gnu \
      --disable-maintainer-mode --disable-docs --with-oniguruma="$PREFIX_MUSL")
    (cd "$SRCDIR/jq-1.8.2" && make -j"$JOBS" \
      CFLAGS="$S_CFLAGS -I$PREFIX_MUSL/include" LDFLAGS="$S_LDFLAGS -L$PREFIX_MUSL/lib")
    install -m 755 "$SRCDIR/jq-1.8.2/jq" "$OUT/libcli_jq.so"
    mark_ok jq
  fi

  fetch v0.18.0.tar.gz https://github.com/quickjs-ng/quickjs/archive/refs/tags/v0.18.0.tar.gz
  prepare_tar v0.18.0.tar.gz quickjs-0.18.0
  if ! stamp_ok quickjs; then
    (cd "$SRCDIR/quickjs-0.18.0" && rm -rf build-aarch64 && \
      cmake -B build-aarch64 -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=aarch64 \
        -DCMAKE_C_COMPILER="$ZIGCC" -DCMAKE_BUILD_TYPE=MinSizeRel \
        -DCMAKE_C_FLAGS="-Os -ffunction-sections -fdata-sections -fPIE" \
        -DCMAKE_EXE_LINKER_FLAGS="-fPIE -pie -static -s -Wl,--gc-sections" \
        -DQJS_BUILD_CLI_STATIC=ON -DQJS_BUILD_EXAMPLES=OFF -DQJS_BUILD_LIBC=OFF && \
      cmake --build build-aarch64 -j"$JOBS")
    install -m 755 "$SRCDIR/quickjs-0.18.0/build-aarch64/qjs" "$OUT/libqjs_cli.so"
    mark_ok quickjs
  fi
}

# ---------------------------------------------------------------------------
# 2. NDK bionic libraries and network tools
# ---------------------------------------------------------------------------
N_CFLAGS="-Os -fPIC -ffunction-sections -fdata-sections"
N_LDFLAGS="-Wl,--gc-sections -Wl,-z,max-page-size=16384"

use_ndk_env() {
  export ANDROID_NDK_ROOT="$NDK" ANDROID_NDK_HOME="$NDK"
  export CC="$CC_NDK" CXX="$CXX_NDK" AR="$AR_NDK" RANLIB="$RANLIB_NDK" STRIP="$STRIP_NDK"
  export CFLAGS="$N_CFLAGS" CXXFLAGS="$N_CFLAGS" LDFLAGS="$N_LDFLAGS -L$PREFIX_NDK/lib"
  export CPPFLAGS="-I$PREFIX_NDK/include" PKG_CONFIG_PATH="$PREFIX_NDK/lib/pkgconfig"
}

build_network_tools() {
  log "NDK bionic libraries and network tools"
  use_ndk_env

  fetch zlib-1.3.1.tar.gz https://zlib.net/fossils/zlib-1.3.1.tar.gz
  prepare_tar zlib-1.3.1.tar.gz zlib-1.3.1
  if ! stamp_ok zlib; then
    (cd "$SRCDIR/zlib-1.3.1" && rm -f Makefile && ./configure --prefix="$PREFIX_NDK" --static)
    (cd "$SRCDIR/zlib-1.3.1" && make -j"$JOBS" libz.a && make install)
    mark_ok zlib
  fi

  fetch openssl-4.1.1.tar.gz https://github.com/openssl/openssl/releases/download/openssl-4.1.1/openssl-4.1.1.tar.gz
  prepare_tar openssl-4.1.1.tar.gz openssl-4.1.1
  if ! stamp_ok openssl; then
    (cd "$SRCDIR/openssl-4.1.1" && rm -f Makefile && \
      ./Configure android-arm64 -D__ANDROID_API__=33 --prefix="$PREFIX_NDK" --openssldir=/etc/ssl \
        enable-shared -Os no-acvp-tests no-allocfail-tests no-apps no-asan no-atexit no-brotli \
        no-brotli-dynamic no-buildtest-c++ no-crypto-mdebug no-ct-validation no-demos no-docs \
        no-dtls no-dtls1 no-dtls1_2 no-dtls1_3 no-dynamic-engine no-ec_explicit_curves \
        no-ec_nistp_64_gcc_128 no-egd no-engine no-external-tests no-fips no-fips-jitter \
        no-fips-post no-fips-securitychecks no-fuzz-afl no-fuzz-libfuzzer no-h3demo no-hqinterop \
        no-jitter no-ktls no-legacy no-lms no-md2 no-module no-msan no-pie no-rc5 no-sctp \
        no-sslkeylog no-static-engine no-static-vcruntime no-tests no-tfo \
        no-tls-deprecated-ec no-trace no-ubsan no-unit-test no-unit-tests no-uplink \
        no-weak-ssl-ciphers no-winstore no-zlib no-zlib-dynamic no-zstd no-zstd-dynamic && \
      make -j"$JOBS" build_libs && make install_dev)
    mark_ok openssl
  fi

  fetch pcre2-10.50.tar.bz2 https://github.com/PCRE2Project/pcre2/releases/download/pcre2-10.50/pcre2-10.50.tar.bz2
  prepare_tar pcre2-10.50.tar.bz2 pcre2-10.50
  if ! stamp_ok pcre2; then
    (cd "$SRCDIR/pcre2-10.50" && ./configure --host=aarch64-linux-android33 --build=x86_64-pc-linux-gnu \
      --prefix="$PREFIX_NDK" --disable-shared --enable-static --enable-pcre2-8 \
      --disable-pcre2-16 --disable-pcre2-32 --disable-pcre2grep --disable-pcre2test \
      --disable-pcre2posix --disable-docs)
    (cd "$SRCDIR/pcre2-10.50" && make -j"$JOBS" && make install)
    mark_ok pcre2
  fi

  fetch curl-8.24.0.tar.xz https://curl.se/download/curl-8.24.0.tar.xz
  prepare_tar curl-8.24.0.tar.xz curl-8.24.0
  if ! stamp_ok curl; then
    (cd "$SRCDIR/curl-8.24.0" && ./configure --host=aarch64-linux-android33 --build=x86_64-pc-linux-gnu \
      --prefix="$PREFIX_NDK" --with-openssl="$PREFIX_NDK" --with-zlib="$PREFIX_NDK" \
      --enable-shared --disable-static --disable-docs --disable-manual --disable-ldap --disable-ldaps \
      --disable-rtsp --disable-dict --disable-telnet --disable-tftp --disable-pop3 --disable-imap \
      --disable-smb --disable-smtp --disable-gopher --disable-mqtt --without-libidn2 --without-libpsl \
      --without-brotli --without-zstd --without-nghttp2 --without-ngtcp2 --without-nghttp3 \
      --without-libssh2 --without-librtmp --disable-ntlm-wb && \
      make -j"$JOBS" && make install)
    install -m 755 "$PREFIX_NDK/bin/curl" "$OUT/libcli_curl.so"
    mark_ok curl
  fi

  fetch wget-1.25.0.tar.gz https://ftp.gnu.org/gnu/wget/wget-1.25.0.tar.gz
  prepare_tar wget-1.25.0.tar.gz wget-1.25.0
  apply_patch wget-1.25.0 "$ROOT/scripts/patches/wget-openssl4.patch"
  apply_patch wget-1.25.0 "$ROOT/scripts/patches/wget-tmpdir.patch"
  if ! stamp_ok wget; then
    (cd "$SRCDIR/wget-1.25.0" && ./configure --host=aarch64-linux-android33 --build=x86_64-pc-linux-gnu \
      --prefix="$PREFIX_NDK" --with-ssl=openssl --without-libpsl --without-libidn2 \
      --without-libunistring-prefix --disable-iri --disable-nls --disable-docs \
      ac_cv_func_getpass=yes ac_cv_libunistring=no)
    (cd "$SRCDIR/wget-1.25.0" && make -j"$JOBS")
    install -m 755 "$SRCDIR/wget-1.25.0/src/wget" "$OUT/libcli_wget.so"
    mark_ok wget
  fi

  fetch git-2.98.0.tar.xz https://mirrors.kernel.org/pub/software/scm/git/git-2.98.0.tar.xz
  prepare_tar git-2.98.0.tar.xz git-2.98.0
  apply_patch git-2.98.0 "$ROOT/scripts/patches/git-build-shell.patch"
  if ! stamp_ok git; then
    (cd "$SRCDIR/git-2.98.0" && ./configure --host=aarch64-linux-android33 --build=x86_64-pc-linux-gnu \
      --prefix="$PREFIX_NDK" --with-curl="$PREFIX_NDK" --without-expat --with-openssl="$PREFIX_NDK" \
      --with-shell=/system/bin/sh ac_cv_fread_reads_directories=yes ac_cv_header_libintl_h=no \
      ac_cv_iconv_omits_bom=no ac_cv_snprintf_returns_bogus=no)
    (cd "$SRCDIR/git-2.98.0" && make -j"$JOBS" git git-remote-http git-sh-i18n--envsubst \
      SHELL=/bin/bash SHELL_PATH=/system/bin/sh \
      NO_RUST=YesPlease NO_PTHREADS=YesPlease NO_GECOS_IN_PWENT=YesPlease NO_TCLTK=YesPlease \
      NO_GETTEXT=YesPlease NO_PERL=YesPlease NO_PYTHON=YesPlease NO_INSTALL_HARDLINKS=YesPlease \
      INSTALL_SYMLINKS=YesPlease CSPRNG_METHOD=openssl DEFAULT_PAGER=cat DEFAULT_EDITOR=true NO_NSEC=YesPlease)
    install -m 755 "$SRCDIR/git-2.98.0/git" "$OUT/libcli_git.so"
    install -m 755 "$SRCDIR/git-2.98.0/git-remote-http" "$OUT/libcli_git_git_remote_http.so"
    install -m 755 "$SRCDIR/git-2.98.0/git-sh-i18n--envsubst" "$OUT/libcli_git_git_sh_i18n_envsubst.so"
    mark_ok git
  fi

  # Copy self-built shared libraries (strip debug symbols).
  for pair in "libcrypto.so:libul_libcrypto.so" "libssl.so:libul_libssl.so" "libcurl.so:libul_libcurl.so"; do
    src="${pair%%:*}"; dst="${pair##*:}"
    cp "$PREFIX_NDK/lib/$src" "$OUT/$dst"
    chmod 755 "$OUT/$dst"
    "$STRIP_NDK" --strip-unneeded "$OUT/$dst" 2>/dev/null || "$STRIP_NDK" "$OUT/$dst"
  done
  for f in "$OUT/libcli_curl.so" "$OUT/libcli_wget.so" "$OUT/libcli_git.so" \
           "$OUT/libcli_git_git_remote_http.so" "$OUT/libcli_git_git_sh_i18n_envsubst.so"; do
    "$STRIP_NDK" --strip-unneeded "$f" 2>/dev/null || "$STRIP_NDK" "$f"
  done
}

# ---------------------------------------------------------------------------
# 3. ripgrep (Rust, bionic, no PCRE2 feature)
# ---------------------------------------------------------------------------
build_ripgrep() {
  log "ripgrep 16.0.0 (Rust aarch64-linux-android)"
  fetch 16.0.0.tar.gz https://github.com/BurntSushi/ripgrep/archive/refs/tags/16.0.0.tar.gz
  prepare_tar 16.0.0.tar.gz ripgrep-16.0.0
  if ! stamp_ok ripgrep; then
    rm -f "$SRCDIR/ripgrep-16.0.0/.cargo/config.toml"
    (
      cd "$SRCDIR/ripgrep-16.0.0"
      CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_NDK" \
      CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C strip=symbols" \
      RUSTC="$RUSTC" "$CARGO" build --profile release-lto --target aarch64-linux-android
    )
    install -m 755 "$SRCDIR/ripgrep-16.0.0/target/aarch64-linux-android/release-lto/rg" "$OUT/librg.so"
    mark_ok ripgrep
  fi
}

# ---------------------------------------------------------------------------
# 4. TinyCC (bionic compiler + self-built runtime + sysroot zip + wrapper)
# ---------------------------------------------------------------------------
build_tinycc() {
  log "TinyCC 0.9.28 (bionic + self-built libtcc1.a)"
  local TCCSRC="$SRCDIR/tinycc"
  if [ ! -d "$TCCSRC/.git" ]; then
    log "clone TinyCC @ $TCC_COMMIT"
    git clone https://github.com/TinyCC/tinycc.git "$TCCSRC"
    git -C "$TCCSRC" checkout "$TCC_COMMIT"
  fi

  local SYSROOT="$WORK/ndk-sysroot"
  if [ ! -d "$SYSROOT/data/data/com.termux/files/usr/include" ]; then
    fetch ndk-sysroot_30_aarch64.deb https://packages.termux.dev/apt/termux-main/pool/main/n/ndk-sysroot/ndk-sysroot_30_aarch64.deb
    rm -rf "$SYSROOT" && mkdir -p "$SYSROOT"
    (cd "$SYSROOT" && ar x "$DL/ndk-sysroot_30_aarch64.deb" && tar -xf data.tar.xz)
  fi
  local SYSROOT_USR="$SYSROOT/data/data/com.termux/files/usr"

  for kind in host bionic; do
    local dir="$BUILDDIR/tinycc-$kind"
    if [ ! -d "$dir" ]; then
      log "prepare tinycc-$kind source"
      mkdir -p "$dir"
      tar -C "$TCCSRC" --exclude=.git -cf - . | tar -C "$dir" -xf -
    fi
    if [ "$FORCE_REBUILD" = "1" ]; then
      (cd "$dir" && make distclean >/dev/null 2>&1 || true)
    fi
  done

  # Host x86_64 cross-TCC producing arm64 runtime objects (libtcc1.a etc).
  if ! stamp_ok tcc-runtime; then
    log "build host cross-TCC runtime objects"
    (
      cd "$BUILDDIR/tinycc-host"
      rm -f config.mak config.h config.texi
      ./configure --cc="$HOST_CLANG" --cpu=arm64 --targetos=Termux --sysroot="$SYSROOT_USR" \
        --tcc-switches="-D__ANDROID_MIN_SDK_VERSION__=33" --extra-cflags="-std=gnu17 -O2"
      make -j"$JOBS" tcc libtcc1.a
    )
    mark_ok tcc-runtime
  fi

  if ! stamp_ok tcc-bionic; then
    log "build bionic tcc (NDK clang, dynamic)"
    (
      cd "$BUILDDIR/tinycc-bionic"
      rm -f config.mak config.h config.texi
      CC="$CC_NDK" AR="$AR_NDK" CFLAGS="$N_CFLAGS" LDFLAGS="$N_LDFLAGS" \
        ./configure --cc="$CC_NDK" --cpu=arm64 --targetos=Termux \
          --sysroot=/data/user/0/ai.opencode.mobilecode.local/files/toolchains/tcc \
          --enable-static --tcc-switches="-D__ANDROID_MIN_SDK_VERSION__=33" \
          --extra-cflags="-Os -ffunction-sections -fdata-sections -std=gnu17" \
          --extra-ldflags="-s -Wl,--gc-sections -Wl,-z,max-page-size=16384"
      "$HOST_CLANG" -DC2STR conftest.c -o c2str.exe
      make -j"$JOBS" CONFIG_pthread=no tcc
    )
    install -m 755 "$BUILDDIR/tinycc-bionic/tcc" "$OUT/libtcc_cli.so"
    mark_ok tcc-bionic
  fi

  # Self-built launcher for shell `tcc` (links against Android CRT system libs).
  "$CC_NDK" -O2 -fPIE -pie -s "$ROOT/scripts/tccwrap.c" -o "$OUT/libtcc_wrap.so"
  chmod 755 "$OUT/libtcc_wrap.so"

  log "package tcc-runtime.zip"
  python3 - "$SYSROOT_USR" "$BUILDDIR/tinycc-host" "$BUILDDIR/tinycc-bionic" "$WORK/tcc-runtime.zip" <<'PY_TCC'
import os, shutil, sys, tempfile, zipfile
sysroot, host, src, out = sys.argv[1:5]
stage = tempfile.mkdtemp(prefix="tcc-runtime.")
try:
    os.makedirs(stage + "/include")
    os.makedirs(stage + "/lib/tcc/include")
    # Android sysroot headers + CRT/runtime stubs (filtered to arm64).
    inc_src = os.path.join(sysroot, "include")
    for entry in sorted(os.listdir(inc_src)):
        if entry in ("c++", "arm-linux-androideabi") or (entry.endswith("-linux-android") and entry != "aarch64-linux-android"):
            continue
        sp = os.path.join(inc_src, entry); dp = os.path.join(stage, "include", entry)
        if os.path.isdir(sp) and not os.path.islink(sp):
            shutil.copytree(sp, dp, symlinks=True)
        else:
            shutil.copy2(sp, dp, follow_symlinks=False)
    # TCC compatibility fixes for the bionic sysroot headers (TCC lacks clang's built-in
    # <limits.h> macros, HUGE_VAL/INFINITY/NAN builtins and __CHAR16_TYPE__/__CHAR32_TYPE__).
    limits_path = stage + "/include/limits.h"
    with open(limits_path, "a", encoding="utf-8") as f:
        f.write("""

/* OpenCode Local TCC fix: C99 integer limits normally provided by clang's <limits.h>. */
#ifndef CHAR_BIT
#define CHAR_BIT __CHAR_BIT__
#endif
#ifndef SCHAR_MIN
#define SCHAR_MIN (-128)
#define SCHAR_MAX 127
#define UCHAR_MAX 255
#endif
#ifdef __CHAR_UNSIGNED__
#ifndef CHAR_MIN
#define CHAR_MIN 0
#define CHAR_MAX UCHAR_MAX
#endif
#else
#ifndef CHAR_MIN
#define CHAR_MIN SCHAR_MIN
#define CHAR_MAX SCHAR_MAX
#endif
#endif
#ifndef SHRT_MIN
#define SHRT_MIN (-32768)
#define SHRT_MAX 32767
#define USHRT_MAX 65535
#endif
#ifndef INT_MIN
#define INT_MIN (-__INT_MAX__ - 1)
#define INT_MAX __INT_MAX__
#define UINT_MAX (__INT_MAX__ * 2U + 1U)
#endif
#ifndef LONG_MIN
#define LONG_MIN (-__LONG_MAX__ - 1L)
#define LONG_MAX __LONG_MAX__
#define ULONG_MAX (__LONG_MAX__ * 2UL + 1UL)
#endif
#ifndef LLONG_MAX
#define LLONG_MAX __LONG_LONG_MAX__
#define LLONG_MIN (-__LONG_LONG_MAX__ - 1LL)
#define ULLONG_MAX (__LONG_LONG_MAX__ * 2ULL + 1ULL)
#endif
#ifndef MB_LEN_MAX
#define MB_LEN_MAX 16
#endif
""")
    math_path = stage + "/include/math.h"
    math_src = open(math_path, encoding="utf-8").read()
    if "OpenCode Local TCC fix" not in math_src:
        compat = """/* OpenCode Local TCC fix: TCC has no clang builtins for HUGE_VAL/INFINITY/NAN. */
#ifndef __TINYC__
/* nothing */
#else
#define __builtin_huge_val()      (1.0/0.0)
#define __builtin_huge_valf()     (1.0f/0.0f)
#define __builtin_huge_vall()     (1.0L/0.0L)
#define __builtin_inff()          ((float)(1.0/0.0))
#define __builtin_nanf(s)         ((float)(0.0/0.0))
#endif

"""
        math_src = math_src.replace("#define HUGE_VAL __builtin_huge_val()", compat + "#define HUGE_VAL __builtin_huge_val()", 1)
        open(math_path, "w", encoding="utf-8").write(math_src)
    uchar_path = stage + "/include/uchar.h"
    uchar_src = open(uchar_path, encoding="utf-8").read()
    if "OpenCode Local TCC fix" not in uchar_src:
        guard = """/* OpenCode Local TCC fix: TCC does not predefine __CHAR16_TYPE__/__CHAR32_TYPE__. */
#ifndef __CHAR16_TYPE__
#define __CHAR16_TYPE__ unsigned short
#endif
#ifndef __CHAR32_TYPE__
#define __CHAR32_TYPE__ unsigned int
#endif
"""
        uchar_src = uchar_src.replace("typedef __CHAR16_TYPE__ char16_t;", guard + "typedef __CHAR16_TYPE__ char16_t;", 1)
        open(uchar_path, "w", encoding="utf-8").write(uchar_src)
    for name in sorted(os.listdir(os.path.join(sysroot, "lib"))):
        p = os.path.join(sysroot, "lib", name)
        if os.path.isfile(p) or os.path.islink(p):
            shutil.copy2(p, stage + "/lib/" + name, follow_symlinks=True)
    # Self-built TinyCC internal headers.
    for name in sorted(os.listdir(os.path.join(src, "include"))):
        p = os.path.join(src, "include", name)
        if os.path.isfile(p):
            shutil.copy2(p, stage + "/lib/tcc/include/" + name)
    shutil.copy2(os.path.join(src, "tcclib.h"), stage + "/lib/tcc/include/tcclib.h")
    # Self-built arm64 runtime objects produced by the host cross-TCC.
    for name in ("libtcc1.a", "runmain.o", "bt-exe.o", "bt-log.o", "bcheck.o", "bcheck_run.o"):
        shutil.copy2(os.path.join(host, name), stage + "/lib/tcc/" + name)
    files = []
    for root, dirs, names in os.walk(stage):
        dirs.sort(); names.sort()
        for f in names:
            full = os.path.join(root, f)
            if os.path.isfile(full) and not os.path.islink(full):
                files.append(full)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for full in files:
            arc = "tcc-runtime/" + os.path.relpath(full, stage)
            info = zipfile.ZipInfo(arc, date_time=(2025, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            with open(full, "rb") as fh:
                z.writestr(info, fh.read(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    print(f"  tcc-runtime.zip: {len(files)} files, {os.path.getsize(out)} bytes")
finally:
    shutil.rmtree(stage, ignore_errors=True)
PY_TCC
}

# ---------------------------------------------------------------------------
# 5. Install payloads + manifest
# ---------------------------------------------------------------------------
install_payloads() {
  log "package native payloads into jniLibs and assets"
  rm -f "$DEST"/libcli_*.so "$DEST"/libul_*.so "$DEST"/libqjs*.so \
        "$DEST"/libtcc*.so "$DEST"/librg.so "$DEST"/libpcre2-8.so
  for f in "$OUT"/libcli_*.so "$OUT"/libqjs_cli.so "$OUT"/librg.so \
           "$OUT"/libtcc_cli.so "$OUT"/libtcc_wrap.so; do
    [ -f "$f" ] || die "missing build output $f"
    install -m 755 "$f" "$DEST/"
  done
  for f in "$OUT"/libul_*.so; do
    [ -f "$f" ] || die "missing build output $f"
    install -m 755 "$f" "$DEST/"
  done
  cp "$ROOT/scripts/userland-map.txt" "$ASSETS/userland-map.txt"
  cp "$WORK/tcc-runtime.zip" "$ASSETS/tcc-runtime.zip"
  if [ ! -s "$ASSETS/cert.pem" ]; then
    log "download CA bundle cert.pem"
    curl -fsSL --retry 3 -o "$ASSETS/cert.pem" https://curl.se/ca/cacert.pem
  fi
  # Verify every manifest target exists in jniLibs.
  python3 - "$ASSETS/userland-map.txt" "$DEST" "$ASSETS/tcc-runtime.zip" <<'PY_CHECK'
import os, sys, zipfile
manifest, dest, tcczip = sys.argv[1:4]
missing = []
for line in open(manifest, encoding="utf-8"):
    line = line.strip()
    if not line or line.startswith("#"):
        continue
    kind, name, target = line.split("\t")
    if not os.path.isfile(os.path.join(dest, target)):
        missing.append(target)
if not os.path.isfile(os.path.join(dest, "libtcc_cli.so")):
    missing.append("libtcc_cli.so")
if not os.path.isfile(os.path.join(dest, "libqjs_cli.so")):
    missing.append("libqjs_cli.so")
if not os.path.isfile(os.path.join(dest, "librg.so")):
    missing.append("librg.so")
with zipfile.ZipFile(tcczip) as z:
    for required in ("tcc-runtime/lib/tcc/libtcc1.a", "tcc-runtime/lib/crtbegin_dynamic.o",
                     "tcc-runtime/include/stdio.h", "tcc-runtime/lib/tcc/include/tcclib.h"):
        if required not in z.namelist():
            missing.append("tcc-runtime.zip:" + required)
if missing:
    raise SystemExit("missing packaged files: " + ", ".join(sorted(set(missing))))
print("  packaged files verified:", len(os.listdir(dest)), "jniLibs entries")
PY_CHECK
}

build_static_tools
build_network_tools
build_ripgrep
build_tinycc
install_payloads
log "Done. All bundled CLI/libraries were self-built from source."
ls -lh "$DEST"
