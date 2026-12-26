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
# C++ Python extensions built by the Clang pack link NEEDED libc++_shared.so; bundle the same
# NDK r28c runtime in nativeLibraryDir so it resolves both in the embedded app process and in
# CLI Python subprocesses (LD_LIBRARY_PATH includes nativeLibraryDir).
LIBCXX_SRC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"
if [ -f "$LIBCXX_SRC" ]; then
  cp -L "$LIBCXX_SRC" "$DEST/libc++_shared.so"
  "$STRIP" --strip-all "$DEST/libc++_shared.so"
  chmod 755 "$DEST/libc++_shared.so"
  ls -lh "$DEST/libc++_shared.so"
else
  echo "python_cli: warning: $LIBCXX_SRC not found; C++ extensions may miss libc++_shared.so" >&2
fi
