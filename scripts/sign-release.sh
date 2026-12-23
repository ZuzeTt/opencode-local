#!/usr/bin/env bash
# Sign the release APK with the dedicated release key and v3 proof-of-rotation lineage.
# Usage: scripts/sign-release.sh [input.apk] [output.apk]
# Default input: android/app/build/outputs/apk/release/app-release.apk (or -unsigned.apk)
# Default output: same as input (re-signed in place).
# Secrets live in <repo>/keystore/release.properties + release.p12 + rotation.lin (gitignored).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KS_DIR="${OC_KEYSTORE_DIR:-$ROOT/keystore}"
PROPS="$KS_DIR/release.properties"
[ -f "$PROPS" ] || { echo "sign-release: missing $PROPS (see docs/local/BUILD_TEST.md)" >&2; exit 1; }
prop() { sed -n "s/^$1=//p" "$PROPS" | head -1; }
STORE_FILE="$KS_DIR/$(prop storeFile)"
LINEAGE_FILE="$KS_DIR/$(prop lineageFile)"
STORE_PASS="$(prop storePassword)"
KEY_ALIAS="$(prop keyAlias)"
KEY_PASS="$(prop keyPassword)"
[ -f "$STORE_FILE" ] || { echo "sign-release: missing keystore $STORE_FILE" >&2; exit 1; }

INPUT="${1:-$ROOT/android/app/build/outputs/apk/release/app-release.apk}"
if [ ! -f "$INPUT" ]; then
  alt="$ROOT/android/app/build/outputs/apk/release/app-release-unsigned.apk"
  if [ -f "$alt" ]; then INPUT="$alt"; else echo "sign-release: missing $INPUT" >&2; exit 1; fi
fi
OUTPUT="${2:-$INPUT}"
ANDROID_HOME="${ANDROID_HOME:-/mnt/disk_sdb3/Android-Studio/Sdk}"
APKSIGNER="$(find "$ANDROID_HOME/build-tools" -maxdepth 2 -name apksigner 2>/dev/null | sort -V | tail -1)"
[ -n "$APKSIGNER" ] || { echo "sign-release: apksigner not found in $ANDROID_HOME/build-tools" >&2; exit 1; }

TMP="$(mktemp "${TMPDIR:-/tmp}/sign-release.XXXXXX.apk")"
trap 'rm -f "$TMP"' EXIT
ARGS=(
  --ks "$STORE_FILE" --ks-type PKCS12
  --ks-pass "pass:$STORE_PASS" --ks-key-alias "$KEY_ALIAS" --key-pass "pass:$KEY_PASS"
  --v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true
  --out "$TMP"
)
if [ -f "$LINEAGE_FILE" ]; then
  ARGS+=(--lineage "$LINEAGE_FILE" --rotation-min-sdk-version 33)
fi
"$APKSIGNER" sign "${ARGS[@]}" "$INPUT"
"$APKSIGNER" verify --print-certs "$TMP" >/dev/null
mv "$TMP" "$OUTPUT"
chmod 644 "$OUTPUT"
echo "Signed $(basename "$OUTPUT") with release key${LINEAGE_FILE:+ + rotation lineage}."
