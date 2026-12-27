# Building, signing and testing

This guide describes how to build OpenCode Local from source, sign release APKs with the release
key, run local checks and install updates without losing app data.

## Prerequisites

The build is developed and tested on Linux x86_64. You need:

- JDK 21 (the Gradle build uses a Java 21 toolchain; a newer JDK can run the Gradle daemon if a
  JDK 21 installation is available to Gradle).
- Android SDK with platform `37.1` (or `37.0`), build-tools `37.0.0`, and NDK r28c
  (`28.2.13676358`). Set `ANDROID_HOME` (and optionally `ANDROID_NDK_HOME`).
- Host `python3.14` on `PATH` (used by Chaquopy and by the CPython header pack).
- Zig 0.17.x, stable Rust with the `aarch64-linux-android` target, host `clang`, `cmake`, `make`,
  `perl`, `patch`, `curl`, `git` and `zstd`.
- Android platform tools (`adb`) for installing on a device.

Native payloads and APKs are gitignored. A fresh clone has no `jniLibs` and must run
`scripts/fetch-native.sh` once (or use a prebuilt release APK).

## Native payloads

`scripts/fetch-native.sh` builds and assembles everything in
`android/app/src/main/jniLibs/arm64-v8a/`:

1. **OpenCode server** — `scripts/build-opencode-android.sh` builds the headless server
   (OpenCode 2.6.7 with [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic)
   patches) for bionic arm64. It applies
   [`scripts/patches/opencode/lazy-models-catalog.patch`](../scripts/patches/opencode/lazy-models-catalog.patch)
   to split the compiled models.dev catalog per provider, load only active/configured providers,
   drop models disabled by config and avoid loading the OpenAI subscription catalog unless needed.
   The build caches Bun, sources and `node_modules`; the first run takes several minutes.
   `OPENCODE_PREBUILT=1 scripts/fetch-native.sh` uses the old prebuilt `bd-loser` binary as a
   fallback and verifies its SHA-256 (it does not include the lazy catalog patch).
2. **Self-built userland** — `scripts/build-selfbuilt-userland.sh` builds static musl PIE CLI tools
   with Zig, bionic dynamic network tools and libraries with NDK r28c (curl, wget, git, OpenSSL,
   libcurl), Rust ripgrep (`librg.so`), QuickJS-NG 0.18.0, and TinyCC 0.9.28 plus its runtime zip.
   The static set is built with `-O3`/LTO where supported; `xmalloc` and path/exec compatibility
   patches live in `scripts/patches/`.
3. **Zstd loaders** — `scripts/build-zstd-loaders.sh` produces the `libopencode_server.so` stub,
   `libopencode_server_payload.so`, `libcli_loader.so`, `libcli_payloads.so` and updates the
   userland map. Host `zstd` is required. The server stub first tries a file-backed
   `android_dlopen_ext` load from an unlinked temporary file in `TMPDIR` and trims idle
   executable/read-only file pages every 5 s; it falls back to the memfd loader if the temporary
   file or file-backed load is unavailable.
4. **Toolchain loader** — `scripts/build-tool-loader.sh` builds the tiny generic
   `libtool_loader.so` used by downloadable compiler packs.
5. **Standalone Python CLI** — `scripts/build-python-cli.sh` builds `libpython_cli.so` and copies
   the stripped NDK r28c `libc++_shared.so` into `jniLibs`.
6. **Exec/path shim** — `scripts/build-exec-shim.sh` builds `liboc_exec_shim.so`.
7. **CPython headers** — `scripts/build-python-headers.sh` downloads CPython 3.14.8 and builds
   `assets/toolchains/python-include.zip` for pip source builds.

Toolchain packs are built and published from the separate
[opencode-local-toolchains](https://github.com/ZuzeTt/opencode-local-toolchains) repository. See its
README for the pack build scripts.

## Build commands

```sh
# From the repository root
scripts/fetch-native.sh

cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.15-local.14 OC_VERSION_CODE=39 \
  ./gradlew :app:assembleRelease --console=plain -x lint
```

The release build is R8-minified. `OC_VERSION_NAME` and `OC_VERSION_CODE` are read from the
environment by `app/build.gradle.kts`; if unset, Gradle falls back to a development version/code.
For release signing, `keystore/release.properties` must exist (see below). When it is missing, the
Gradle release APK is left **unsigned**; the build never falls back to the debug keystore.

For a quick Kotlin compile check:

```sh
./gradlew :app:compileDebugKotlin --console=plain -x lint
```

## Versions

Version names follow `<upstream-version>-local.<N>`, for example `0.9.15-local.14`. The local
counter resets when the upstream base version changes. Android `versionCode` is globally
monotonic across all releases regardless of the name reset:

| Version | versionCode |
| --- | --- |
| `0.9.11-local.25` | 25 |
| `0.9.15-local.1` | 26 |
| `0.9.15-local.9` | 34 |
| `0.9.15-local.10` | 35 |
| `0.9.15-local.11` | 36 |
| `0.9.15-local.12` | 37 |
| `0.9.15-local.13` | 38 |
| `0.9.15-local.14` | 39 |

Always increment `versionCode` for a new release; Android rejects an update with a lower or equal
code. The upstream base and release history are in [CHANGELOG.md](CHANGELOG.md).

## Release signing

Since `0.9.11-local.17`, release builds use a dedicated release key. Older `.1`–`.16` builds were
signed with the old debug key.

All signing material lives in the gitignored `keystore/` directory at the repository root:

- `release.p12` — PKCS12 release key (`keyAlias=opencode-local-release`), certificate SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`.
- `rotation.lin` — v3 proof-of-rotation lineage from the previous debug certificate SHA-256
  `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`.
- `release.properties` — properties read by `scripts/sign-release.sh`:
  `storeFile`, `storePassword`, `keyAlias`, `keyPassword`, `lineageFile`.
- `debug-legacy.keystore` — old debug keystore kept for verifying the lineage.

**Back up `keystore/` securely.** Losing the release key, passwords or lineage prevents future
APKs from updating installed builds in place; Android would require uninstall and data loss.

After `assembleRelease`, sign the APK:

```sh
scripts/sign-release.sh
```

The script signs `android/app/build/outputs/apk/release/app-release.apk` in place with v3 signing
only (`--v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true`), adds
`--lineage keystore/rotation.lin --rotation-min-sdk-version 33` when the lineage file exists, and
verifies the result with `apksigner verify --print-certs`. It reads `ANDROID_HOME` to locate
`apksigner`.

Copy the signed APK to the repository root as `OpenCode-Local-<version>-arm64.apk` (gitignored) and
record its size and SHA-256 for the release notes and READMEs.

## Local checks

There are no GitHub Actions workflows in this fork. Run checks locally:

```sh
android/scripts/check.sh
```

The script runs from `android/` and performs:

1. `python3 scripts/translations.py ru` — checks the English/Russian UI strings.
2. `./gradlew assembleDebug lintDebug`.
3. `:app:testDebugUnitTest` for the fork tests:
   - `ai.opencode.app.sync.PcSyncTests` (path safety, pruning, credential planning);
   - `ai.opencode.app.local.ToolConfirmationTests` (dangerous-tool set, session allowance,
     argument summaries).

Legacy upstream onboarding/live-activity app tests still assume a remote-only Home and are
excluded from the fork gate until updated. A full `:app:testDebugUnitTest` may therefore report
those known failures; the fork tests above must pass.

## Install and update on a device

Use **only** `adb install -r` with the release APK and the same signing key:

```sh
adb -s <device> install -r OpenCode-Local-<version>-arm64.apk
adb -s <device> shell dumpsys package ai.opencode.mobilecode.local \
  | grep -E 'versionName|versionCode|firstInstallTime'
```

Launch it with:

```sh
adb -s <device> shell am start -n ai.opencode.mobilecode.local/ai.opencode.app.MainActivity
```

Never uninstall, clear app data or use `pm clear` unless explicitly requested: private storage holds
sessions, the local database, saved PC sources and synced configuration. Updating with a different
signing key or missing rotation lineage fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; do not
"fix" that by uninstalling — investigate the key and lineage instead.

Useful checks:

```sh
# Foreground service is running
adb shell dumpsys activity services ai.opencode.mobilecode.local | grep isForeground
# Local server process (child of the app process)
adb shell ps -A | grep libopencode_server
```

## Testing checklist

Run the relevant subset for every release; at minimum verify data preservation and local chat.

1. **Local-only start:** launch with no PC reachable. The local Home/session should load, a message
   to a bundled/free model should stream a reply, and shell tools should work in the private
   workspace.
2. **In-place update:** before installing, confirm an existing session/message is present. After
   `adb install -r` and launch, verify the same session history is visible and
   `firstInstallTime`/server data are preserved.
3. **Background idle shutdown:** leave the app idle and press Home. With no active session/pip/
   toolchain/PC-sync job, the server process and foreground notification should disappear within
   roughly 40–50 s. Reopen the app; the server should restart on the same saved port and reconnect.
4. **Active-job guard:** start a long session or background pip job, then background the app; the
   server must stay alive until the job/session ends.
5. **PC sync pairing:** pair a PC with `opencode pair --remote` (or local pairing). Local Home must
   stay active, the sync sheet should open and finish with file/skill/credential counts.
6. **Offline after sync:** stop the PC server and reopen the app; existing sessions and local chat
   must still work, while the PC source shows an offline error.
7. **Confirmation gate:** verify `sms_send`/`ui_*` show Allow once / Allow for this session / Deny
   when enabled in Settings → Phone tools, and that the other tools run without prompting.
8. **Runtimes:** `python_run`, CLI `python --version`, `python_pip` (including a source build with
   the Clang pack installed), `python_pip_status`, `js_run`, `c_run`, and the shell userland
   (bash, grep, sed, git, curl) should work.
9. **Toolchain packs:** install/update/remove a pack from Settings → Phone tools → Compilers and
   via MCP (`toolchains_list`/`install`/`remove`), including automatic dependency installation.
   Verify a compiled binary runs through `oc-run` or `cargo run`.
10. **Cleanup:** remove any temporary debug package (`ai.opencode.mobilecode.local.debug`), test
    credentials, adb forwards and temporary files; leave the release app installed.

## Publishing a release

For a normal local release, use the release script, which runs `android/scripts/check.sh`, builds
and signs the release, checks the APK badging/size/SHA-256, tags the current commit, pushes `main`
and the tag to `fork`, and creates the GitHub release with `gh`:

```sh
scripts/release-local.sh 0.9.15-local.14 39 --notes-file /path/to/notes.md
```

Useful options: `--no-push` (build/sign/verify only), `--apk FILE` (publish an already built and
signed APK without rebuilding), `--draft`, `--remote`, `--repo`, `--skip-checks`. The script only
publishes a clean-looking tree, so update the READMEs/changelog/verification with the final size
and hash before the publish step (run once with `--no-push`, then publish with `--apk`).

Manual steps remain:

1. Commit the release changes and update `README.md`, `README.ru.md`, `docs/CHANGELOG.md` and
   `docs/VERIFICATION.md`.
2. Push `main` and create the tag `v<version>` pointing to the release commit.
3. Create the GitHub Release with the APK attached:
   ```sh
   gh release create v<version> OpenCode-Local-<version>-arm64.apk \
     --repo ZuzeTt/opencode-local --title "OpenCode Local <version> (arm64)" \
     --notes-file <notes.md> --target main
   ```
4. Verify the release page, asset size and digest:
   ```sh
   gh release view v<version> --repo ZuzeTt/opencode-local \
     --json url,isDraft,isPrerelease,assets
   ```

Never commit `android/app/src/main/jniLibs/`, `OpenCode-Local-*.apk`, `android/local.properties`
or `keystore/`. Do not derive a release from a debuggable build.

## Debug builds

`:app:assembleDebug` builds the separate debug package `ai.opencode.mobilecode.local.debug`
(label `OpenCode Local Dev`). It can be installed alongside the release app and is useful for
testing permission gates or inspecting `run-as` data, but:

- debug builds may show Android's "16 KB page size" compatibility warning on some devices;
- never ship a debuggable build as a release;
- remove the debug package after testing;
- the debug package has its own data directory and does not replace release app data.

To inspect a non-debuggable release, either use the debug package or temporarily make a release
variant debuggable, inspect it, then revert that change before building the final APK.
