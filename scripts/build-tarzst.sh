#!/usr/bin/env bash
# Builds libtarzst.so: a small Android arm64 JNI library that extracts .tar.zst toolchain packs
# using zstd's decoder-only amalgamation and a streaming, path-safe tar extractor.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
WORK="${TARZST_WORK:-${OPENCODE_SELF_BUILD_DIR:-$HOME/.cache/opencode-local-selfbuild/userland}/zstd-loader}"
ZSTD_SRC="${ZSTD_SRC:-}"
if [ -z "$ZSTD_SRC" ]; then
  for c in "$HOME/.cache/opencode-local-selfbuild/userland/src/zstd-1.6.0" \
           "$HOME/.cache/selfbuild/src/zstd-1.6.0" \
           "${OPENCODE_SELF_BUILD_DIR:-/nonexistent}/src/zstd-1.6.0"; do
    if [ -d "$c" ]; then ZSTD_SRC="$c"; break; fi
  done
fi
[ -n "$ZSTD_SRC" ] && [ -d "$ZSTD_SRC" ] || { echo "build-tarzst: zstd-1.6.0 source not found (set ZSTD_SRC)" >&2; exit 1; }
find_ndk() {
  local c
  for c in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" "${ANDROID_HOME:-}/ndk/28.2.13676358" \
           /mnt/disk_sdb3/Android-Studio/Sdk/ndk/28.2.13676358 ${ANDROID_HOME:-}/ndk/*; do
    [ -n "$c" ] || continue
    if [ -x "$c/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang" ]; then printf '%s\n' "$c"; return 0; fi
  done
  return 1
}
NDK="$(find_ndk || true)"
[ -n "$NDK" ] || { echo "build-tarzst: Android NDK r28c not found" >&2; exit 1; }
CC_NDK="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang"
STRIP_NDK="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
JNI_INC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include"
mkdir -p "$WORK" "$DEST"

if [ ! -f "$WORK/zstddeclib.c" ]; then
  (cd "$ZSTD_SRC" && python3 build/single_file_libs/combine.py -r lib -x legacy/zstd_legacy.h \
    -o "$WORK/zstddeclib.c" build/single_file_libs/zstddeclib-in.c) >/dev/null
fi
if [ ! -f "$WORK/zstddeclib.o" ] || [ "$WORK/zstddeclib.c" -nt "$WORK/zstddeclib.o" ]; then
  "$CC_NDK" -Os -fPIC -ffunction-sections -fdata-sections -I"$ZSTD_SRC/lib" -c "$WORK/zstddeclib.c" -o "$WORK/zstddeclib.o"
fi
"$CC_NDK" -Os -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections \
  -I"$ZSTD_SRC/lib" -I"$JNI_INC" -c "$ROOT/scripts/tarzst_extract.c" -o "$WORK/tarzst_extract.o"
"$CC_NDK" -shared -fPIC -Wl,--gc-sections -Wl,-soname,libtarzst.so \
  "$WORK/tarzst_extract.o" "$WORK/zstddeclib.o" -o "$DEST/libtarzst.so"
"$STRIP_NDK" --strip-unneeded "$DEST/libtarzst.so" 2>/dev/null || true
chmod 755 "$DEST/libtarzst.so"
ls -lh "$DEST/libtarzst.so"
