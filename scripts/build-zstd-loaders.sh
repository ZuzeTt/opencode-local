#!/usr/bin/env bash
# Builds the tiny native zstd loader stubs and compressed payload containers:
#  - libopencode_server.so          : loader stub (replaces the raw 159 MB server)
#    libopencode_server_payload.so  : zstd -22 --ultra compressed server (+ dummy ELF prefix)
#  - libcli_loader.so               : loader stub for static musl PIE CLI tools
#    libcli_payloads.so             : zstd -22 --ultra compressed CLI payloads + command index
# and rewrites assets/toolchains/userland-map.txt so static commands symlink to libcli_loader.so.
#
# The loaders avoid execve(2) of decompressed binaries (blocked by Android W^X/SELinux):
# the server payload is loaded via android_dlopen_ext() from a memfd, and static musl PIE
# payloads are mapped in-process and entered via their normal musl _start with a crafted auxv.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
ASSETS="$ROOT/android/app/src/main/assets/toolchains"
WORK="${OPENCODE_SELF_BUILD_DIR:-$HOME/.cache/opencode-local-selfbuild/userland}"
ZSTD_SRC="$WORK/src/zstd-1.6.0"
LOADER_WORK="$WORK/zstd-loader"
ZSTD="${ZSTD:-$(command -v zstd || true)}"

die() { echo "build-zstd-loaders: $*" >&2; exit 1; }
[ -n "$ZSTD" ] && [ -x "$ZSTD" ] || die "host zstd not found (set ZSTD=/path/to/zstd)"
[ -d "$ZSTD_SRC" ] || die "missing zstd source at $ZSTD_SRC (run scripts/fetch-native.sh or build-selfbuilt-userland.sh first)"
[ -f "$DEST/libopencode_server.so" ] || die "missing $DEST/libopencode_server.so"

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
[ -n "$NDK" ] || die "Android NDK r28c not found"
CC_NDK="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang"
STRIP_NDK="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
mkdir -p "$LOADER_WORK" "$DEST" "$ASSETS"

echo "==> generate zstd decoder amalgamation"
(cd "$ZSTD_SRC" && python3 build/single_file_libs/combine.py -r lib -x legacy/zstd_legacy.h \
  -o "$LOADER_WORK/zstddeclib.c" build/single_file_libs/zstddeclib-in.c) >/dev/null
"$CC_NDK" -Os -fPIC -ffunction-sections -fdata-sections -c "$LOADER_WORK/zstddeclib.c" \
  -o "$LOADER_WORK/zstddeclib.o"

echo "==> build tiny dummy ELF + loader stubs"
cat > "$LOADER_WORK/dummy.c" <<'C'
int oc_dummy_payload_container;
C
"$CC_NDK" -O2 -shared -fPIC "$LOADER_WORK/dummy.c" -o "$LOADER_WORK/dummy.so"
LD_FLAGS=(-Os -fPIE -pie -ffunction-sections -fdata-sections -Wl,--gc-sections -s -fvisibility=hidden)
"$CC_NDK" "${LD_FLAGS[@]}" "$ROOT/scripts/zstd_server_loader.c" "$LOADER_WORK/zstddeclib.o" -lm -ldl \
  -o "$LOADER_WORK/libopencode_server.so"
"$CC_NDK" "${LD_FLAGS[@]}" "$ROOT/scripts/zstd_cli_loader.c" "$LOADER_WORK/zstddeclib.o" -lm -ldl \
  -o "$LOADER_WORK/libcli_loader.so"

echo "==> compress OpenCode server with zstd -22 --ultra"
# Skip if already converted (small loader stub + existing payload).
SERVER_SIZE=$(stat -c%s "$DEST/libopencode_server.so")
if [ "$SERVER_SIZE" -gt 1000000 ] || [ ! -f "$DEST/libopencode_server_payload.so" ]; then
  "$ZSTD" -22 --ultra -q -c "$DEST/libopencode_server.so" > "$LOADER_WORK/server.zst"
  python3 - "$LOADER_WORK/dummy.so" "$LOADER_WORK/server.zst" "$DEST/libopencode_server.so" \
    "$DEST/libopencode_server_payload.so" <<'PY'
import os, struct, sys
dummy, zst, raw, out = sys.argv[1:5]
d = open(dummy, 'rb').read()
z = open(zst, 'rb').read()
raw_size = os.path.getsize(raw)
data = d + z + struct.pack('<8sQQQ', b'OCZSTD1\0', len(d), len(z), raw_size)
open(out, 'wb').write(data)
print(f"  server payload: {len(z)} -> container {len(data)} bytes (raw {raw_size})")
PY
  install -m 755 "$LOADER_WORK/libopencode_server.so" "$DEST/libopencode_server.so"
else
  echo "  server already wrapped; keeping $DEST/libopencode_server_payload.so"
  install -m 755 "$LOADER_WORK/libopencode_server.so" "$DEST/libopencode_server.so"
fi

echo "==> compress static musl CLI payloads and build command index"
STATIC_TARGETS=(
  libcli_bash.so libcli_bzip2.so libcli_cmp.so libcli_coreutils.so
  libcli_diff3.so libcli_diff.so libcli_find.so libcli_gawk.so
  libcli_grep.so libcli_gzip.so libcli_jq.so libcli_make.so libcli_pkgconf.so
  libcli_sdiff.so libcli_sed.so libcli_tar.so libcli_xargs.so libcli_xz.so
  libcli_xzdec.so libcli_zstd.so
)
for t in "${STATIC_TARGETS[@]}"; do
  [ -f "$DEST/$t" ] || die "missing static payload $DEST/$t"
done
python3 - "$ZSTD" "$LOADER_WORK/dummy.so" "$DEST" "$ROOT/scripts/userland-map.txt" \
  "$ASSETS/userland-map.txt" "$DEST/libcli_payloads.so" "${STATIC_TARGETS[@]}" <<'PY'
import os, struct, subprocess, sys
zstd, dummy, dest, mapfile, out_map, out = sys.argv[1:7]
targets = sys.argv[7:]
data = bytearray(open(dummy, 'rb').read())
frames = {}
for t in targets:
    raw = open(os.path.join(dest, t), 'rb').read()
    comp = subprocess.run([zstd, '-22', '--ultra', '-q', '-c'], input=raw,
                          stdout=subprocess.PIPE, check=True).stdout
    frames[t] = (len(data), len(comp), len(raw))
    data += comp
# Parse the template manifest and rewrite static BIN targets to libcli_loader.so.
new_map = []
index = []
static = set(targets)
for line in open(mapfile, encoding='utf-8'):
    s = line.rstrip('\n')
    if not s or s.startswith('#'):
        new_map.append(s + '\n')
        continue
    parts = s.split('\t')
    if len(parts) == 3 and parts[0] == 'BIN' and parts[2] in static:
        cmd, target = parts[1], parts[2]
        off, zs, raw = frames[target]
        index.append(f'{cmd}\t{off}\t{zs}\t{raw}\n')
        new_map.append(f'BIN\t{cmd}\tlibcli_loader.so\n')
    else:
        new_map.append(s + '\n')
idx = ''.join(index).encode()
idx_off = len(data)
data += idx
data += struct.pack('<8sQQQ', b'OCZCLI1\0', idx_off, len(idx), 0)
open(out, 'wb').write(data)
open(out_map, 'w', encoding='utf-8').writelines(new_map)
print(f"  cli payloads: {len(frames)} files, {len(index)} command aliases, container {len(data)} bytes")
PY
install -m 755 "$LOADER_WORK/libcli_loader.so" "$DEST/libcli_loader.so"
# Remove raw static payloads from jniLibs (they now live compressed in libcli_payloads.so).
for t in "${STATIC_TARGETS[@]}"; do rm -f "$DEST/$t"; done
"$STRIP_NDK" --strip-unneeded "$DEST/libcli_loader.so" 2>/dev/null || true
"$STRIP_NDK" --strip-unneeded "$DEST/libopencode_server.so" 2>/dev/null || true
echo "==> done (zstd loaders)"
ls -lh "$DEST/libopencode_server.so" "$DEST/libopencode_server_payload.so" \
       "$DEST/libcli_loader.so" "$DEST/libcli_payloads.so"
