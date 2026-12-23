#!/usr/bin/env bash
# Downloads/assembles the arm64-v8a native payloads this fork bundles into the APK:
#   libopencode_server.so  - OpenCode 2.6.7 self-built headless Android (bionic aarch64) ~159 MB
#                            (set OPENCODE_PREBUILT=1 for the old ~199 MB prebuilt fallback)
#   librg.so               - Termux ripgrep 16.0.0 (Android-compatible)
#   libpcre2-8.so          - Termux pcre2 10.50 runtime dependency of rg
#   libqjs_cli.so/libqjs.so - Termux quickjs-ng 0.18.0 CLI runtime + its shared library
#   libtcc_cli.so/libtcc.so/libtcc_wrap.so - Termux tinycc 0.9.28 C compiler + launcher
#   assets/toolchains/tcc-runtime.zip - tcc internal libs + ndk-sysroot headers/crt (generated)
#   libcli_*.so / libul_*.so + assets/toolchains/userland-map.txt - GNU CLI userland (generated)
# They are excluded from git because libopencode_server.so exceeds GitHub's 100 MB
# per-file limit. Run from the repository root or anywhere: scripts/fetch-native.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/opencode-local-native.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

mkdir -p "$DEST"

echo "[1/6] OpenCode server 2.6.7 (bionic aarch64)…"
if [ "${OPENCODE_PREBUILT:-0}" = "1" ]; then
  echo "  using old prebuilt bd-loser binary (OPENCODE_PREBUILT=1)"
  curl -fsSL --retry 3 -o "$TMP/opencode.deb" \
    "https://github.com/bd-loser/opencode-bionic/releases/download/v2.6.7/opencode_2.6.7_aarch64.deb"
  mkdir -p "$TMP/opencode"
  (cd "$TMP/opencode" && ar x ../opencode.deb && tar xf data.tar.xz)
  cp "$TMP/opencode/data/data/com.termux/files/usr/bin/opencode" "$DEST/libopencode_server.so"
  chmod 755 "$DEST/libopencode_server.so"
  EXPECTED_SERVER="e803f8a0a9ab1359a8cebf047eddb2508425bff4419eabfb4f579dcea8f89dbb"
  ACTUAL_SERVER="$(sha256sum "$DEST/libopencode_server.so" | awk '{print $1}')"
  if [ "$ACTUAL_SERVER" != "$EXPECTED_SERVER" ]; then
    echo "Unexpected libopencode_server.so SHA-256: $ACTUAL_SERVER" >&2
    exit 1
  fi
else
  bash "$ROOT/scripts/build-opencode-android.sh" "$DEST/libopencode_server.so"
fi

echo "[2/6] ripgrep 16.0.0 (Termux aarch64)…"
curl -fsSL --retry 3 -o "$TMP/rg.deb" \
  "https://packages.termux.dev/apt/termux-main/pool/main/r/ripgrep/ripgrep_16.0.0_aarch64.deb"
mkdir -p "$TMP/rg"
(cd "$TMP/rg" && ar x ../rg.deb && tar xf data.tar.xz)
cp "$TMP/rg/data/data/com.termux/files/usr/bin/rg" "$DEST/librg.so"
chmod 755 "$DEST/librg.so"

echo "[3/6] pcre2 10.50 runtime (Termux aarch64)…"
curl -fsSL --retry 3 -o "$TMP/pcre2.deb" \
  "https://packages.termux.dev/apt/termux-main/pool/main/p/pcre2/pcre2_10.50_aarch64.deb"
mkdir -p "$TMP/pcre2"
(cd "$TMP/pcre2" && ar x ../pcre2.deb && tar xf data.tar.xz)
cp "$TMP/pcre2/data/data/com.termux/files/usr/lib/libpcre2-8.so" "$DEST/libpcre2-8.so"
chmod 644 "$DEST/libpcre2-8.so"

echo "[4/6] quickjs-ng 0.18.0 CLI runtime (Termux aarch64)…"
curl -fsSL --retry 3 -o "$TMP/qjs.deb" \
  "https://packages.termux.dev/apt/termux-main/pool/main/q/quickjs-ng/quickjs-ng_0.18.0_aarch64.deb"
mkdir -p "$TMP/qjs"
(cd "$TMP/qjs" && ar x ../qjs.deb && tar xf data.tar.xz)
cp "$TMP/qjs/data/data/com.termux/files/usr/bin/qjs" "$DEST/libqjs_cli.so"
chmod 755 "$DEST/libqjs_cli.so"
cp "$TMP/qjs/data/data/com.termux/files/usr/lib/libqjs.so" "$DEST/libqjs.so"
chmod 644 "$DEST/libqjs.so"
EXPECTED_QJS_CLI="924984de54288000eaee85b83d629eb0b546b10059688c044350cfc2dcd399c0"
ACTUAL_QJS_CLI="$(sha256sum "$DEST/libqjs_cli.so" | awk '{print $1}')"
if [ "$ACTUAL_QJS_CLI" != "$EXPECTED_QJS_CLI" ]; then
  echo "Unexpected libqjs_cli.so SHA-256: $ACTUAL_QJS_CLI" >&2
  exit 1
fi
EXPECTED_QJS_LIB="efce255e37cbfbfb0690dc8c09b161e00f0d0a446833e4819906c4c6bf69a043"
ACTUAL_QJS_LIB="$(sha256sum "$DEST/libqjs.so" | awk '{print $1}')"
if [ "$ACTUAL_QJS_LIB" != "$EXPECTED_QJS_LIB" ]; then
  echo "Unexpected libqjs.so SHA-256: $ACTUAL_QJS_LIB" >&2
  exit 1
fi

echo "[5/6] tinycc 0.9.28 + ndk-sysroot headers (Termux aarch64)…"
curl -fsSL --retry 3 -o "$TMP/tcc.deb" \
  "https://packages.termux.dev/apt/termux-main/pool/main/t/tcc/tcc_1:0.9.28~p20261118_aarch64.deb"
mkdir -p "$TMP/tcc"
(cd "$TMP/tcc" && ar x ../tcc.deb && tar xf data.tar.xz)
cp "$TMP/tcc/data/data/com.termux/files/usr/bin/tcc" "$DEST/libtcc_cli.so"
chmod 755 "$DEST/libtcc_cli.so"
cp "$TMP/tcc/data/data/com.termux/files/usr/lib/libtcc.so" "$DEST/libtcc.so"
chmod 644 "$DEST/libtcc.so"
curl -fsSL --retry 3 -o "$TMP/ndk-sysroot.deb" \
  "https://packages.termux.dev/apt/termux-main/pool/main/n/ndk-sysroot/ndk-sysroot_30_aarch64.deb"
mkdir -p "$TMP/sysroot"
(cd "$TMP/sysroot" && ar x ../ndk-sysroot.deb && tar xf data.tar.xz)
ASSETS="$ROOT/android/app/src/main/assets/toolchains"
mkdir -p "$ASSETS"
python3 - "$TMP/tcc/data/data/com.termux/files/usr" "$TMP/sysroot/data/data/com.termux/files/usr" "$ASSETS/tcc-runtime.zip" <<'PY_TCC'
import os, sys, zipfile
tcc_prefix, sysroot, out = sys.argv[1:4]
stage = os.path.join(os.path.dirname(out), ".tcc-stage")
import shutil
shutil.rmtree(stage, ignore_errors=True)
os.makedirs(stage + "/lib")
shutil.copytree(os.path.join(tcc_prefix, "lib/tcc"), stage + "/lib/tcc")
for name in os.listdir(os.path.join(sysroot, "lib")):
    p = os.path.join(sysroot, "lib", name)
    if os.path.isfile(p) or os.path.islink(p):
        shutil.copy2(p, stage + "/lib/" + name, follow_symlinks=True)
inc_src = os.path.join(sysroot, "include")
os.makedirs(stage + "/include")
for entry in os.listdir(inc_src):
    if entry == "c++" or entry == "arm-linux-androideabi" or (entry.endswith("-linux-android") and entry != "aarch64-linux-android"):
        continue
    sp = os.path.join(inc_src, entry); dp = os.path.join(stage, "include", entry)
    if os.path.isdir(sp) and not os.path.islink(sp):
        shutil.copytree(sp, dp, symlinks=True)
    else:
        shutil.copy2(sp, dp, follow_symlinks=False)
files = []
for root, dirs, names in os.walk(stage):
    dirs.sort(); names.sort()
    for f in names:
        full = os.path.join(root, f)
        if os.path.islink(full) or not os.path.isfile(full):
            continue
        files.append(full)
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for full in files:
        arc = "tcc-runtime/" + os.path.relpath(full, stage)
        info = zipfile.ZipInfo(arc, date_time=(2025, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = 0o100644 << 16
        with open(full, "rb") as fh:
            z.writestr(info, fh.read(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
shutil.rmtree(stage, ignore_errors=True)
print(f"  tcc runtime: {len(files)} files, {os.path.getsize(out)} bytes")
PY_TCC
# Launcher (needs an NDK clang; optional if only the MCP c_run tool is used).
NDK_CLANG=""
for candidate in "${ANDROID_NDK_HOME:-}" ${ANDROID_HOME:-}/ndk/* /mnt/disk_sdb3/Android-Studio/Sdk/ndk/*; do
  [ -n "$candidate" ] || continue
  if [ -x "$candidate/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang" ]; then
    NDK_CLANG="$candidate/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang"
    break
  fi
done
if [ -n "$NDK_CLANG" ]; then
  "$NDK_CLANG" -O2 -fPIE -pie -s "$ROOT/scripts/tccwrap.c" -o "$DEST/libtcc_wrap.so"
  chmod 755 "$DEST/libtcc_wrap.so"
else
  echo "  warning: NDK clang not found; libtcc_wrap.so (shell tcc wrapper) was not built" >&2
fi

echo "[6/6] GNU CLI userland: bash, coreutils, sed, gawk, findutils, tar, xz, zstd, diffutils, jq, git, curl, wget…"
python3 "$ROOT/scripts/fetch-userland.py" "$DEST" "$ROOT/android/app/src/main/assets/toolchains" "$ROOT" "$ROOT/scripts/build-userland.py"

echo "Done. Native payloads are in $DEST"
ls -lh "$DEST"
