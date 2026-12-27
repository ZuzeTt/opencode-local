#!/usr/bin/env bash
# Builds/assembles the arm64-v8a native payloads this fork bundles into the APK,
# entirely from source:
#   libopencode_server.so  - OpenCode 2.6.7 self-built headless Android (bionic aarch64)
#                            (set OPENCODE_PREBUILT=1 for the old prebuilt fallback)
#   libopencode_server.so + libopencode_server_payload.so - zstd loader stub + payload
#   libcli_*.so / libul_*.so - self-built GNU/CLI userland, network tools, TinyCC
#   libcli_loader.so + libcli_payloads.so - zstd loader stub + static musl payloads
#   libqjs_cli.so          - self-built QuickJS-NG 0.18.0 static-PIE CLI
#   librg.so               - self-built ripgrep 16.0.0 (bionic, no PCRE2)
#   libtcc_cli.so / libtcc_wrap.so - self-built TinyCC 0.9.28 + launcher
#   libpython_cli.so       - standalone python/python3 CLI launcher over Chaquopy libpython
#   assets/toolchains/{userland-map.txt,tcc-runtime.zip,cert.pem}
# They are excluded from git because libopencode_server.so exceeds GitHub's 100 MB
# per-file limit. Run from the repository root or anywhere: scripts/fetch-native.sh
# See scripts/build-selfbuilt-userland.sh for the userland build requirements.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/opencode-local-native.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

mkdir -p "$DEST"

echo "[1/7] OpenCode server 2.6.7 (bionic aarch64)…"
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

echo "[2/7] Self-building CLI tools, libraries, QuickJS, ripgrep and TinyCC…"
bash "$ROOT/scripts/build-selfbuilt-userland.sh"

echo "[3/7] Building zstd loaders and compressed payloads…"
bash "$ROOT/scripts/build-zstd-loaders.sh"
echo "[3b/7] Building tar.zst extractor library…"
bash "$ROOT/scripts/build-tarzst.sh"

echo "[4/7] Building generic downloadable-toolchain loader…"
bash "$ROOT/scripts/build-tool-loader.sh"

echo "[5/7] Building standalone Python CLI launcher…"
bash "$ROOT/scripts/build-python-cli.sh"

echo "[6/7] Building LD_PRELOAD exec/path compatibility shim…"
bash "$ROOT/scripts/build-exec-shim.sh"

echo "[7/7] Building CPython 3.14.8 headers for pip source builds…"
bash "$ROOT/scripts/build-python-headers.sh"

echo "Done. Native payloads are in $DEST"
ls -lh "$DEST"
