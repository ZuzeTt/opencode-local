#!/usr/bin/env bash
# Builds liboc_exec_shim.so (LD_PRELOAD exec + path shim for Android child processes).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
find_ndk() {
  local c
  for c in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" "${ANDROID_HOME:-}/ndk/28.2.13676358" \
           /mnt/disk_sdb3/Android-Studio/Sdk/ndk/28.2.13676358 ${ANDROID_HOME:-}/ndk/*; do
    [ -n "$c" ] || continue
    if [ -x "$c/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang" ]; then
      printf '%s\n' "$c"; return 0
    fi
  done
  return 1
}
NDK="$(find_ndk || true)"
[ -n "$NDK" ] || { echo "build-exec-shim: NDK not found" >&2; exit 1; }
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
mkdir -p "$DEST"
"$CC" -Os -fPIC -shared -Wl,-soname,liboc_exec_shim.so -Wl,--gc-sections -s \
  "$ROOT/scripts/oc_exec_shim.c" -ldl -o "$DEST/liboc_exec_shim.so"
"$STRIP" --strip-unneeded "$DEST/liboc_exec_shim.so" 2>/dev/null || true
chmod 644 "$DEST/liboc_exec_shim.so"
ls -lh "$DEST/liboc_exec_shim.so"
