#!/usr/bin/env bash
# Downloads the three prebuilt arm64-v8a native payloads this fork bundles into the APK:
#   libopencode_server.so  - OpenCode 2.6.7 native Android (bionic aarch64) build
#   librg.so               - Termux ripgrep 16.0.0 (Android-compatible)
#   libpcre2-8.so          - Termux pcre2 10.50 runtime dependency of rg
# They are excluded from git because libopencode_server.so (191 MB) exceeds GitHub's 100 MB
# per-file limit. Run from the repository root or anywhere: scripts/fetch-native.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/opencode-local-native.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

mkdir -p "$DEST"

echo "[1/3] OpenCode server 2.6.7 (bionic aarch64)…"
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

echo "[2/3] ripgrep 16.0.0 (Termux aarch64)…"
curl -fsSL --retry 3 -o "$TMP/rg.deb" \
  "https://packages.termux.dev/apt/termux-main/pool/main/r/ripgrep/ripgrep_16.0.0_aarch64.deb"
mkdir -p "$TMP/rg"
(cd "$TMP/rg" && ar x ../rg.deb && tar xf data.tar.xz)
cp "$TMP/rg/data/data/com.termux/files/usr/bin/rg" "$DEST/librg.so"
chmod 755 "$DEST/librg.so"

echo "[3/3] pcre2 10.50 runtime (Termux aarch64)…"
curl -fsSL --retry 3 -o "$TMP/pcre2.deb" \
  "https://packages.termux.dev/apt/termux-main/pool/main/p/pcre2/pcre2_10.50_aarch64.deb"
mkdir -p "$TMP/pcre2"
(cd "$TMP/pcre2" && ar x ../pcre2.deb && tar xf data.tar.xz)
cp "$TMP/pcre2/data/data/com.termux/files/usr/lib/libpcre2-8.so" "$DEST/libpcre2-8.so"
chmod 644 "$DEST/libpcre2-8.so"

echo "Done. Native payloads are in $DEST"
ls -lh "$DEST"
