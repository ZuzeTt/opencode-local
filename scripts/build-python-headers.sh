#!/usr/bin/env bash
# Builds the CPython 3.14.8 headers (Include/ + Android pyconfig.h) used by pip source builds
# in the embedded/CLI Python runtime. Chaquopy's libpython is 3.14.8 built for
# aarch64-linux-android API 24; we configure the matching Python source with the NDK r28c
# API24 cross compiler and package the headers as assets/toolchains/python-include.zip.
#
# PythonCliRuntime extracts the zip into files/local-opencode/python/include/python3.14
# on first start / APK update.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CACHE="${OPENCODE_SELF_BUILD_CACHE:-$HOME/.cache/opencode-local-selfbuild}/python-headers-3.14.8"
DEST="$ROOT/android/app/src/main/assets/toolchains/python-include.zip"
PYVER="3.14.8"
TARBALL_SHA="a65b20a728f169f4e66ae143f40b1bd3d33c38d770251663f627c9767b79b210"
mkdir -p "$CACHE" "$(dirname "$DEST")"

find_ndk() {
  local c
  for c in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" "${ANDROID_HOME:-}/ndk/28.2.13676358" \
           /mnt/disk_sdb3/Android-Studio/Sdk/ndk/28.2.13676358 ${ANDROID_HOME:-}/ndk/* \
           /mnt/disk_sdb3/Android-Studio/Sdk/ndk/*; do
    [ -n "$c" ] || continue
    if [ -x "$c/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang" ]; then
      printf '%s\n' "$c"; return 0
    fi
  done
  return 1
}
NDK="$(find_ndk || true)"
[ -n "$NDK" ] || { echo "python-headers: NDK with aarch64-linux-android24-clang not found" >&2; exit 1; }
NDK_BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
BUILD_PY="$(command -v python3.14 || command -v python3)"
[ -n "$BUILD_PY" ] || { echo "python-headers: host python3.14 not found" >&2; exit 1; }

cd "$CACHE"
if [ ! -f "Python-$PYVER.tgz" ]; then
  curl -fsSL --retry 3 -o "Python-$PYVER.tgz" "https://www.python.org/ftp/python/$PYVER/Python-$PYVER.tgz"
fi
echo "$TARBALL_SHA  Python-$PYVER.tgz" | sha256sum -c - >/dev/null
if [ ! -f "Python-$PYVER/pyconfig.h" ]; then
  rm -rf "Python-$PYVER"
  tar -xzf "Python-$PYVER.tgz"
  (
    cd "Python-$PYVER"
    export CC="$NDK_BIN/aarch64-linux-android24-clang"
    export CXX="$NDK_BIN/aarch64-linux-android24-clang++"
    export AR="$NDK_BIN/llvm-ar"
    export RANLIB="$NDK_BIN/llvm-ranlib"
    ./configure \
      --host=aarch64-linux-android \
      --build=x86_64-pc-linux-gnu \
      --with-build-python="$BUILD_PY" \
      --prefix=/data/local/tmp/ocpy/home \
      --disable-test-modules \
      --without-ensurepip
  ) > "$CACHE/configure.log" 2>&1 || { tail -40 "$CACHE/configure.log" >&2; exit 1; }
fi

STAGE="$CACHE/stage"
rm -rf "$STAGE"
mkdir -p "$STAGE"
cp -a "Python-$PYVER/Include/." "$STAGE/"
cp "Python-$PYVER/pyconfig.h" "$STAGE/"
rm -f "$DEST"
(cd "$STAGE" && zip -9 -r -q "$DEST" *)
sha256sum "$DEST"
stat -c '%s bytes' "$DEST"
