# Troubleshooting

Real problems encountered while building and testing OpenCode Local, with their causes and fixes.

## Sync takes minutes or gets stuck on "Syncing…"

**Causes found on a large PC setup:**

1. The PC config directory was ~280 MB / 2600 files, mostly skill visual assets (webp/gif);
   early sync versions downloaded every file sequentially.
2. `/api/config` also reported a directory containing a 271 MB `opencode` binary; sync waited on it
   at `Config files: 58 of 59`.
3. Early sync queried `/api/skill?location=<project>` for PC projects. Booting each project
   location starts its plugins and MCP servers (blender, cua-driver, embed-search, etc.), taking
   tens of seconds to minutes.

**Fix / current behaviour:**

- Prune directories `visuals`, `screenshots`, `images`, `img`, `media`, `bin`, `node_modules`,
  `.git`, `dist`, `build`, `target`, `__pycache__`, `.venv`, `venv`; prune binary/media/archive
  extensions; deny top-level secrets/cli/service/log/db entries.
- `getBytesLimited` checks `Content-Length` first and streams with a 1 MiB hard cap, cancelling as
  soon as it is exceeded.
- Skills use only the PC's default `GET /api/skill` (never arbitrary project locations).
- Directory listing runs with 6 parallel workers and downloads with 8.
- Overall sync timeout is 120 s with readable errors. On the test PC the sync completed ~57 files /
  10 skills / 6 credentials in ~10–15 s over an OpenTunnel.

**If it happens again:** check the stage shown in the phone UI. If it stalls at config files, look
for a large file on the PC under a non-pruned path/extension (the 1 MiB cap still costs a request).
If it stalls at `Applying…`, the local `POST /api/location/reload` may be slow because the synced
config starts heavy MCP servers/plugins on the phone; the local call has a 40 s timeout.

See [PC_SYNC.md](PC_SYNC.md).

## PC log shows plugin/MCP loading whenever sync runs

Calling `/api/skill?location[...]` for project directories boots those locations on the PC. Do not
do that; use only the default `GET /api/skill`.

## `/api/fs/list` 404 lines in the PC log

These were from older builds or other PC clients. The sync engine uses
`OpenCodeServer.endpoint` with `location[directory]` properly percent-encoded; verified against
real and test PCs.

## Release build cannot be inspected with `run-as`

The release package is not debuggable, so `run-as` fails. Do not enable debug data wipes or ship a
debuggable release. To inspect private files/password/config:

1. Use the separate debug package `ai.opencode.mobilecode.local.debug`
   (`:app:assembleDebug`), which can be installed alongside the release app, or temporarily set
   `isDebuggable = true` in a test release build.
2. Inspect with `run-as` / adb port forwarding.
3. Revert any temporary change and build the final non-debuggable APK.

Never publish a debuggable build.

## Debug build shows "Android app compatibility / 16 KB page size"

Only debuggable test builds showed this warning historically, listing native libraries whose LOAD
segments are 4 KB aligned. Final non-debuggable builds run normally on the 4 KB test device. If
16 KB-page devices become target hardware, rebuild native payloads with
`-Wl,-z,max-page-size=16384` (or NDK flexible page sizes); Maven `.so` files would need matching
alignment.

## `watcher backend not supported` / EACCES `/`, `/data` in the local server log

Android app UIDs cannot use inotify-style directory watchers on those paths. OpenCode logs errors
but everything else works. Because watchers are unavailable, PC sync writes config files and calls
`POST /api/location/reload`. Server logs are in
`files/local-opencode/logs/server.log`; runtime logs are under
`files/local-opencode/home/.local/share/opencode/log/opencode.log`.

## Local `libopencode_server.so` fails to start (ENOENT/EACCES/missing payload)

- Native payloads live in `android/app/src/main/jniLibs/arm64-v8a/` and are gitignored. On a fresh
  clone run `scripts/fetch-native.sh` (needs host `zstd`), or use a published release APK.
- `libopencode_server.so` is the ~61 KB zstd loader stub; its sibling
  `libopencode_server_payload.so` is the compressed server (~46.7 MB). Both must be packaged with
  `packaging.jniLibs.useLegacyPackaging = true`, `extractNativeLibs="true"`, and included in
  `keepDebugSymbols` so AGP does not strip or rename them.
- The payload is decompressed to an unlinked temporary file in `TMPDIR` and loaded with
  `android_dlopen_ext` from the open file fd (memfd is the fallback); it is never executed via
  `execve`. While running, that unlinked file needs up to ~159 MB free app temp storage. Do not
  replace the loader with a raw `.so` executed via `execve`.
- `librg.so` is the self-built ripgrep 16.0.0 without PCRE2 (only `libdl`/`libc` dependencies);
  `OPENCODE_RIPGREP_PATH` points to it and `LD_LIBRARY_PATH` includes `nativeLibraryDir`.
- Network CLI tools need the bundled `libul_libssl.so`, `libul_libcrypto.so` and `libul_libcurl.so`
  on `LD_LIBRARY_PATH`. Re-run `scripts/fetch-native.sh` if any `libcli_*`/`libul_*` file is
  missing.

## Zstd loader / payload errors

- **`bad payload magic` / `bad container magic` / missing container:** the server loader expects
  `libopencode_server_payload.so` (`OCZSTD1` footer) next to `libopencode_server.so`; the CLI loader
  expects `libcli_payloads.so` (`OCZCLI1` footer) next to `libcli_loader.so`. Check that AGP did
  not strip/rename them, clean-build, and rerun `scripts/fetch-native.sh`. Do not mix old raw
  static `libcli_*.so` files with the updated `userland-map.txt`.
- **`zstd decompress failed: … (expected …)`:** container corrupted or built against a mismatched
  footer/raw size. Rebuild with `scripts/fetch-native.sh` (host `zstd` required).
- **`no such payload in container` / `bad index bounds`:** missing command alias, stale
  `userland-map.txt` or truncated container. Re-run `scripts/build-zstd-loaders.sh` /
  `scripts/fetch-native.sh`; debug with `OC_PAYLOAD=<name>` and
  `OC_PAYLOAD_CONTAINER=<path>`.
- **`file-backed server load failed ... falling back to memfd`:** the temp file could not be
  created/written or SELinux refused file-backed `dlopen`; the loader automatically falls back to
  memfd (works, but uses more PSS). Check free space in `TMPDIR` and the SELinux log.
- **`dlopen memfd failed` / `loaded image base not found` / `server main not found`:** the server
  loader could not load or parse the decompressed payload. Rebuild the loader/payload and check
  `adb logcat` plus `files/local-opencode/logs/server.log`.

## Self-built userland and W^X issues

- **Android 17 W^X/SELinux blocks executing app-storage or memfd binaries** (`Permission denied`,
  `Errno 13`). `tcc -run` / `android_c_run` work in memory; `tcc -c` and shared objects work, but
  linked executables (`tcc -o`) and direct execution of app-storage binaries do not. Use
  `tcc -run`, `android_c_run`, or `oc-run ./binary` for compiled binaries from toolchain packs.
  Do not try `chmod +x` or app-storage `execve` paths.
- **`grep`/`sed` say `memory exhausted` on a regexp:** older builds lacked the gnulib `xmalloc.c`
  fix for zero-sized `reallocarray` calls on musl. Rebuild with `scripts/fetch-native.sh` or use a
  current APK.
- **TCC runtime stale after update:** `.16` changed TCC to self-built bionic dynamic plus a new
  runtime zip; marker `.ready-v3` re-extracts it on existing installs. If TCC reports missing
  headers/CRT/`libtcc1.a`, ensure the marker was written or remove the extracted
  `filesDir/toolchains/tcc` directory on a test build (not app data).
- **Git segfaults on Android:** bionic `getpwuid` returns `pw_gecos == NULL`; git must be built
  with `NO_GECOS_IN_PWENT`. The build also patches shell paths to `/system/bin/sh` and `/bin/bash`.
- **Static musl network tools fail DNS:** statically linked musl curl/wget/git cannot use Android
  DNS (no `/etc/resolv.conf`/netd resolver path). Network tools are built as NDK bionic dynamic
  binaries; local-only tools remain static musl PIE.
- **Toolchain builds need `/proc/self/exe`/`argv[0]` identity:** `libtool_loader.so` intercepts
  `readlink`/`readlinkat` for `/proc/self/exe`, sets `argv[0]` to the wrapper path and exports
  `OC_PROGRAM_NAME`/`OC_PROGRAM_PATH`. If Perl `$^X` or configure checks see the loader path,
  rebuild the loader/pack; see the toolchain [README](../README.md) and [CHANGELOG.md](CHANGELOG.md).
- **Pip source build fails finding compiler/headers:** install/update the Clang pack, ensure the
  APK includes `libc++_shared.so` and `python-include.zip`, and check that `CC`/`CXX`/`CFLAGS`/
  `LDSHARED` are exported by `ToolEnvironment`. Verify with a small sdist such as `markupsafe` or
  `ujson`; long builds return a `python_pip` job id — poll `python_pip_status`.
- **Pure-Go programs fail DNS:** install `go-tools` 1.3 or newer; it patches the pure-Go resolver
  to read `OPENCODE_DNS_SERVERS`/`OPENCODE_DNS_SEARCH`.

## Confirmation dialog does not show, times out, or Deny returns an error

- Only four tools require confirmation: `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`. If another
  tool prompts, check that `ToolConfirmation.DANGEROUS_TOOLS` is unchanged.
- With Settings → Phone tools → **Confirm dangerous tools** ON, calls block while
  `ToolConfirmationActivity` shows **Allow once / Allow for this session / Deny**. Session
  allowance is in memory per tool until process restart; OFF makes the gate a no-op.
- Launch uses a high-priority notification (`tool_confirmations` channel, `setFullScreenIntent` +
  `USE_FULL_SCREEN_INTENT`); on Android 17 with the screen on and unlocked the PendingIntent is
  sent explicitly. Requests are FIFO-queued and `ToolConfirmationActivity` is `singleTop` with
  `onNewIntent`.
- If notifications are disabled, `POST_NOTIFICATIONS` is missing, or Android 14+ full-screen
  intent is not allowed, the call fails fast with a `ToolException`. Enable notifications and use
  Settings → Phone tools → **Allow full-screen confirmations** if shown.
- Deny returns `User denied confirmation for android_<name>`; no answer for 90 s returns
  `Confirmation timed out for android_<name> (no response from user)`. Neither persists an allow.
- Check that MCP `tools/list` descriptions include the confirmation suffix for the four tools. Do
  not bypass the gate in tests.

## Release signing fails or `adb install -r` reports a signature mismatch

- Signing needs `keystore/release.properties`, `keystore/release.p12` and (for rotation)
  `keystore/rotation.lin`. If `release.properties` is absent, Gradle produces an **unsigned**
  release APK; it never falls back to the debug keystore.
- Run `scripts/sign-release.sh` after `:app:assembleRelease`. It signs in place with v3 only
  (`--v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true`, plus
  `--lineage … --rotation-min-sdk-version 33`) and verifies with `apksigner verify --print-certs`.
  Release cert SHA-256:
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`.
- **Back up `keystore/`.** Losing the key, passwords or lineage prevents in-place updates of
  installed `.17+` builds (Android rejects signature changes; reinstalling loses data). Never
  publish a debug-signed build.
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE` or a signature mismatch means a different key or missing
  rotation lineage. Check `apksigner verify --print-certs`; do not fix it by uninstalling.

## `adb install -r` asks to uninstall or loses data

Different package id or signing key. The release package is `ai.opencode.mobilecode.local`
(debug: `.local.debug`). `.1`–`.16` used the old debug key; `.17` introduced the release key with a
v3 rotation lineage so `.16` → `.17` upgraded in place. Since then every release must use the same
release key. Never uninstall or clear app data to "fix" a signature mismatch.

## Local checks fail

There are no GitHub Actions workflows. Run `android/scripts/check.sh` locally. It executes
`python3 scripts/translations.py ru`, then `assembleDebug`, `lintDebug` and the fork unit tests
(`PcSyncTests` and `ToolConfirmationTests`).

- Legacy upstream onboarding/live-activity app tests (about 18) still fail in a full
  `:app:testDebugUnitTest` because they assume a remote-only Home; they are excluded from the fork
  gate. A failing fork test is a real regression.
- Lint fixes in the fork include `required=false` `<uses-feature>` entries for camera/telephony and
  `@SuppressLint("MissingPermission")` where the runtime permission check lives elsewhere.
- `ToolConfirmationTests` expect exactly the four dangerous tools, correct
  `requiresConfirmation` behaviour, session allowance/reset and argument summary truncation.

## Node.js / npm / npx are missing on the phone

Only the bundled runtime stack (OpenCode server, self-built userland/tools, Python/QuickJS/TinyCC
and installed toolchain packs) is executable. A PC config may reference PC plugins or MCP stdio
commands using `npx`/`bun x` or absolute PC paths; they may fail to load on the phone after
`location/reload`, which is harmless for chat/tools that do not depend on them. Use a native
Android MCP/tool implementation rather than external Node packages.

## Sync succeeds but the model reports "Invalid credential"

A synced credential is a placeholder/fake or a revoked PC key. Real credentials work; check
Settings → Connections and replace or remove bad accounts, or select a free model. Do not leave
test credentials on the phone.

## `gh repo create ... --push` fails with `index-pack failed`

The original upstream clone was shallow/filtered; GitHub rejected the missing objects. The fork
uses an orphan `main` branch with its own history (README credits upstream). Keep upstream remotes
out of pushes and push the fork branch explicitly.
