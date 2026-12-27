#!/usr/bin/env bash
# Self-build the bundled OpenCode server for Android arm64 (bionic) from upstream source.
#
# What this does:
#   1. clones upstream opencode v2.6.7 and applies bd-loser/opencode-bionic's config delta + patches
#      (APT/termux port, bionic runtime);
#   2. installs the host Bun toolchain (1.4.5) and the bionic Bun standalone runtime (1.4.5-patched);
#   3. installs npm deps with all optional platforms, and swaps in the bionic bun-pty .so and
#      opencode-pty daemon;
#   4. patches packages/cli/script/build.ts to use the bionic runtime as the compile executable and
#      to stub the TUI native library (the phone app only runs `opencode serve`; this removes ~34 MB
#      of libopentui from the binary);
#   5. builds headless (no Rune Web UI archive), without the embedded ripgrep (the APK provides its
#      own bionic rg).
#
# Result: ~159 MB bionic aarch64 ELF vs the previous ~199 MB prebuilt binary (~27 MB smaller APK).
# Usage: scripts/build-opencode-android.sh [output_path]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${1:-$ROOT/android/app/src/main/jniLibs/arm64-v8a/libopencode_server.so}"
CACHE="${OPENCODE_SELF_BUILD_CACHE:-$HOME/.cache/opencode-local-selfbuild}"
VERSION="2.6.7"
BUN_VERSION="1.4.5"
BUN_TERMUX_VERSION="1.4.5-patched"
BIONIC_REPO="${OPENCODE_BIONIC_REPO:-https://github.com/bd-loser/opencode-bionic.git}"
mkdir -p "$CACHE/bin" "$CACHE/build"

# 1. Host Bun (x64 linux) for running the build scripts.
BUN="$CACHE/bin/bun-linux-x64/bun"
if [ ! -x "$BUN" ]; then
  echo "[opencode] downloading host bun $BUN_VERSION…"
  curl -fsSL -o "$CACHE/bin/bun.zip" \
    "https://github.com/oven-sh/bun/releases/download/bun-v${BUN_VERSION}/bun-linux-x64.zip"
  rm -rf "$CACHE/bin/bun-linux-x64"
  (cd "$CACHE/bin" && unzip -oq bun.zip)
fi

# 2. Bionic Bun standalone runtime (the ELF we append the compiled bundle to).
BUN_TERMUX="$CACHE/bin/bun-termux/bun"
if [ ! -f "$BUN_TERMUX" ]; then
  echo "[opencode] downloading bun-termux $BUN_TERMUX_VERSION runtime…"
  mkdir -p "$CACHE/bin/bun-termux-deb"
  curl -fsSL -o "$CACHE/bin/bun-termux.deb" \
    "https://github.com/bd-loser/bun-termux/releases/download/v${BUN_TERMUX_VERSION}/bun_${BUN_TERMUX_VERSION}_aarch64.deb"
  (cd "$CACHE/bin/bun-termux-deb" && ar x ../bun-termux.deb && tar xf data.tar.zst)
  cp "$CACHE/bin/bun-termux-deb/data/data/com.termux/files/usr/lib/bun-termux/bun" "$BUN_TERMUX"
  chmod 755 "$BUN_TERMUX"
fi

# 3. opcode-bionic patches + versions.json.
BIONIC="$CACHE/bionic"
if [ ! -d "$BIONIC/.git" ]; then
  git clone --depth 1 "$BIONIC_REPO" "$BIONIC"
fi

# 4. Prepared build tree (persistent: node_modules is ~2.4 GB and bun install takes a few minutes).
TREE="$CACHE/build/opencode"
if [ ! -f "$TREE/.selfbuild-prepared" ]; then
  echo "[opencode] preparing build tree…"
  rm -rf "$TREE"
  git clone --depth 1 -b "v$VERSION" https://github.com/anomalyco/opencode.git "$TREE"
  (cd "$TREE" && "$BUN" "$BIONIC/termux/ci/versions.ts" apply --target . \
    && git add -A && git -c user.name=build -c user.email=b@b commit -qm "bionic config" \
    && for p in "$BIONIC"/termux/patches/*.patch; do patch -p1 --forward -i "$p"; done \
    && rm -f packages/cli/script/build.ts.orig)

  # Build.ts tweaks: explicit bionic runtime executable + stub TUI native packages (host build would
  # otherwise embed both linux-host and android libopentui, and the phone never opens the TUI).
  python3 - "$TREE/packages/cli/script/build.ts" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
if "OPENCODE_COMPILE_RUNTIME" not in s:
    s = s.replace(
        "  const executablePath = await compileExecutable(item)",
        "  const executablePath = process.env.OPENCODE_COMPILE_RUNTIME\n"
        "    ? path.resolve(process.env.OPENCODE_COMPILE_RUNTIME)\n"
        "    : await compileExecutable(item)",
        1,
    )
if "stub-opentui-native" not in s:
    plugin = '''const stubOpenTuiNativePlugin: BunPlugin = {
  name: "stub-opentui-native",
  setup(build) {
    build.onResolve({ filter: /^@opentui\\/core-(android-arm64|linux-[^/]+|darwin-[^/]+|win32-[^/]+)$/ }, (args) => ({
      path: args.path,
      namespace: "opentui-native-stub",
    }))
    build.onLoad({ filter: /.*/, namespace: "opentui-native-stub" }, () => ({
      contents: "export default ''",
      loader: "js",
    }))
  },
}

'''
    s = s.replace('const dir = path.resolve(import.meta.dirname, "..")', plugin + 'const dir = path.resolve(import.meta.dirname, "..")', 1)
    s = s.replace("    plugins: [\n      appAssetsPlugin,", "    plugins: [\n      stubOpenTuiNativePlugin,\n      appAssetsPlugin,", 1)
open(p, "w").write(s)
PY

  (cd "$TREE" && "$BUN" install --os="*" --cpu="*" --libc="*")

  # Bionic bun-pty native addon (replaces the glibc/musl prebuilts).
  BUN_PTY_DIR="$(find "$TREE/node_modules" -type d -path '*bun-pty/rust-pty/target/release' | head -1)"
  curl -fsSL -o "$BUN_PTY_DIR/librust_pty_arm64.so" \
    "https://github.com/bd-loser/bun-termux/releases/download/bun-pty-v0.4.11/librust_pty_arm64_bionic.so"

  # Bionic persistent PTY daemon, placed where @opencode/pty resolves its linux-arm64-gnu wheel.
  PTY_DAEMON="$CACHE/bin/opencode-pty-android-aarch64"
  curl -fsSL -o "$PTY_DAEMON" \
    "https://github.com/bd-loser/bun-termux/releases/download/opencode-pty-v0.6.1/opencode-pty-android-aarch64" \
    || curl -fsSL -o "$PTY_DAEMON" \
    "https://github.com/bd-loser/bun-termux/releases/download/opencode-pty-v0.2.0/opencode-pty-android-aarch64"
  chmod 755 "$PTY_DAEMON"
  for pkg in \
    "$TREE/node_modules/.bun/@opencode+pty@0.6.1/node_modules/@opencode/pty-linux-arm64-gnu" \
    "$TREE/node_modules/@opencode/pty-linux-arm64-gnu" \
    "$TREE/node_modules/@opencode-ai/pty-linux-arm64-gnu"; do
    mkdir -p "$pkg/bin"
    cp "$PTY_DAEMON" "$pkg/bin/opencode-pty"
    name="@opencode/pty-linux-arm64-gnu"
    case "$pkg" in *@opencode-ai/*) name="@opencode-ai/pty-linux-arm64-gnu";; esac
    printf '{"name":"%s","version":"0.6.1","os":["linux"],"cpu":["arm64"],"exports":{"./package.json":"./package.json","./bin/opencode-pty":"./bin/opencode-pty"},"files":["bin"]}\n' "$name" > "$pkg/package.json"
  done
  touch "$TREE/.selfbuild-prepared"
fi

# 4b. Apply OpenCode Local's mobile memory patches (idempotent on prepared trees).
# The lazy models.dev catalog patch keeps the compiled catalog split per provider and only
# decodes snapshots for providers that are active/connected, avoiding ~50–65 MB of idle heap.
PATCH_DIR="$ROOT/scripts/patches/opencode"
if [ -f "$PATCH_DIR/lazy-models-catalog.patch" ] && ! grep -q "ProviderCatalog" "$TREE/packages/core/src/provider.ts"; then
  echo "[opencode] applying lazy models catalog patch…"
  (cd "$TREE" && patch -p1 --forward < "$PATCH_DIR/lazy-models-catalog.patch")
fi

# 5. Build headless bionic arm64 server.
echo "[opencode] building (headless, no embedded ripgrep, no TUI native)…"
(
  cd "$TREE/packages/cli"
  TERMUX_VERSION=1 \
  OPENCODE_TARGET=linux-arm64 \
  OPENCODE_CHANNEL="stable" \
  OPENCODE_VERSION="$VERSION" \
  OPENCODE_COMPILE_RUNTIME="$BUN_TERMUX" \
    "$BUN" run script/build.ts --skip-install --skip-web-ui --skip-ripgrep
)
BUILT="$TREE/packages/cli/dist/cli-linux-arm64/bin/opencode"
test -f "$BUILT"
mkdir -p "$(dirname "$OUT")"
cp "$BUILT" "$OUT"
chmod 755 "$OUT"
echo "[opencode] built: $(ls -lh "$OUT" | awk '{print $5}') $OUT"
file "$OUT"
