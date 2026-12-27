#!/usr/bin/env bash
# Build, sign, verify and publish an OpenCode Local release from a local checkout.
#
# Usage:
#   scripts/release-local.sh <version> <versionCode> [options]
#
# Options:
#   --notes-file FILE   Use these GitHub release notes (otherwise a short default is generated)
#   --apk FILE          Publish an already built and signed APK (skips checks/build/sign)
#   --skip-checks       Skip android/scripts/check.sh (not recommended)
#   --no-push           Build/sign/verify only; do not tag, push or create a GitHub release
#   --draft             Create the GitHub release as a draft
#   --remote NAME       Git remote to push main/tag to (default: fork)
#   --repo OWNER/NAME   GitHub repository for gh (default: ZuzeTt/opencode-local)
#
# Prerequisites: ANDROID_HOME (or android/local.properties sdk.dir), JDK 21+ on JAVA_HOME,
# release keystore in keystore/, git, gh authenticated for the target repository.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ "$#" -lt 2 ]; then
  sed -n '2,17p' "$0"
  exit 2
fi
VERSION="$1"; CODE="$2"; shift 2
NOTES=""; APK=""; SKIP_CHECKS=0; NO_PUSH=0; DRAFT=0; REMOTE="fork"; REPO="ZuzeTt/opencode-local"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --notes-file) NOTES="${2:?missing notes file}"; shift 2 ;;
    --apk) APK="${2:?missing apk file}"; shift 2 ;;
    --skip-checks) SKIP_CHECKS=1; shift ;;
    --no-push) NO_PUSH=1; shift ;;
    --draft) DRAFT=1; shift ;;
    --remote) REMOTE="${2:?missing remote}"; shift 2 ;;
    --repo) REPO="${2:?missing repo}"; shift 2 ;;
    -h|--help) sed -n '2,17p' "$0"; exit 0 ;;
    *) echo "release-local: unknown argument: $1" >&2; exit 2 ;;
  esac
done

if ! [[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+-local\.[0-9]+$ ]]; then
  echo "release-local: unexpected version name '$VERSION' (expected e.g. 0.9.15-local.11)" >&2
  exit 2
fi
if ! [[ "$CODE" =~ ^[0-9]+$ ]]; then
  echo "release-local: versionCode must be an integer" >&2
  exit 2
fi
if [ -n "$NOTES" ] && [ ! -f "$NOTES" ]; then
  echo "release-local: notes file not found: $NOTES" >&2
  exit 2
fi
if [ -z "${ANDROID_HOME:-}" ] && [ -f android/local.properties ]; then
  ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' android/local.properties | head -1)"
  export ANDROID_HOME
fi
if [ -z "${ANDROID_HOME:-}" ]; then
  echo "release-local: ANDROID_HOME is not set and android/local.properties has no sdk.dir" >&2
  exit 2
fi

APK_NAME="OpenCode-Local-${VERSION}-arm64.apk"
TAG="v${VERSION}"
if ! [ "$NO_PUSH" = 1 ]; then
  if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
    echo "release-local: git tag $TAG already exists" >&2
    exit 2
  fi
  if git ls-remote --exit-code --tags "$REMOTE" "refs/tags/$TAG" >/dev/null 2>&1; then
    echo "release-local: tag $TAG already exists on $REMOTE" >&2
    exit 2
  fi
fi
if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo "release-local: warning: working tree has uncommitted tracked changes; they will be included in the build but not in the tag." >&2
fi

if [ -n "$APK" ]; then
  if [ ! -f "$APK" ]; then
    echo "release-local: apk file not found: $APK" >&2
    exit 2
  fi
  echo "==> using prebuilt APK: $APK"
else
  echo "==> checks"
  if [ "$SKIP_CHECKS" = 1 ]; then
    echo "    skipped (--skip-checks)"
  else
    android/scripts/check.sh
  fi

  echo "==> release build $VERSION ($CODE)"
  (
    cd android
    OC_VERSION_NAME="$VERSION" OC_VERSION_CODE="$CODE" \
      ./gradlew :app:assembleRelease --console=plain -x lint
  )
  scripts/sign-release.sh
  cp android/app/build/outputs/apk/release/app-release.apk "$APK_NAME"
fi

AAPT2=""
if [ -d "$ANDROID_HOME/build-tools" ]; then
  AAPT2="$(find "$ANDROID_HOME/build-tools" -maxdepth 2 -name aapt2 2>/dev/null | sort -V | tail -1)"
fi
if [ -n "$AAPT2" ]; then
  BADGING="$("$AAPT2" dump badging "$APK_NAME")"
  grep -q "package: name='ai.opencode.mobilecode.local' versionCode='$CODE' versionName='$VERSION'" <<<"$BADGING"
fi
SIZE="$(stat -c '%s' "$APK_NAME")"
SHA="$(sha256sum "$APK_NAME" | awk '{print $1}')"
echo "==> APK: $APK_NAME"
echo "    size: $SIZE bytes"
echo "    sha256: $SHA"

if [ "$NO_PUSH" = 1 ]; then
  echo "==> --no-push: skipping tag, push and GitHub release"
  exit 0
fi

DEFAULT_NOTES=""
if [ -z "$NOTES" ]; then
  DEFAULT_NOTES="$(mktemp "${TMPDIR:-/tmp}/release-notes.XXXXXX")"
  trap 'rm -f "$DEFAULT_NOTES"' EXIT
  cat >"$DEFAULT_NOTES" <<EOF
## OpenCode Local $VERSION (arm64)

Release $VERSION (versionCode $CODE).

- File: \`$APK_NAME\`
- Size: **$SIZE bytes**
- SHA-256: \`$SHA\`
- Package: \`ai.opencode.mobilecode.local\`
EOF
  NOTES="$DEFAULT_NOTES"
fi

echo "==> tag and push"
git tag "$TAG"
git push "$REMOTE" main
git push "$REMOTE" "$TAG"

echo "==> GitHub release"
GH_ARGS=(release create "$TAG" "$APK_NAME" --repo "$REPO" --title "OpenCode Local $VERSION (arm64)" --notes-file "$NOTES" --target main)
if [ "$DRAFT" = 1 ]; then GH_ARGS+=(--draft); fi
gh "${GH_ARGS[@]}"
gh release view "$TAG" --repo "$REPO" --json url,isDraft,isPrerelease,assets \
  --jq '{url,isDraft,isPrerelease,assets:[.assets[]|{name,size,digest}]}'
