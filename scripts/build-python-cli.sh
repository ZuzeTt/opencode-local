#!/usr/bin/env bash
# Builds the tiny standalone `python`/`python3` CLI launcher (`libpython_cli.so`) for
# nativeLibraryDir. It dlopen()s Chaquopy's libpython3.14.so at runtime and runs Py_BytesMain
# against the app-extracted stdlib home; dlopen of app-private extension modules is redirected
# through memfd (Android W^X).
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
[ -n "$NDK" ] || { echo "python_cli: Android NDK r28c not found" >&2; exit 1; }
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
mkdir -p "$DEST"
"$CC" -Os -fPIE -pie -ffunction-sections -fdata-sections -Wl,--gc-sections -s \
  "$ROOT/scripts/python_cli.c" -ldl -o "$DEST/libpython_cli.so"
"$STRIP" "$DEST/libpython_cli.so"
chmod 755 "$DEST/libpython_cli.so"
ls -lh "$DEST/libpython_cli.so"
