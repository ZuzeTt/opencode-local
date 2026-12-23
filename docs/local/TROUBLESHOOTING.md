# Troubleshooting log (symptoms → cause → fix)

This is the running list of real issues hit while building/testing this fork.

## Sync UI stuck on «Синхронизация…» for minutes

**Causes found (all three together on the real PC):**
1. PC config dir `/home/akula/.config/opencode` is ~280 MB / 2649 files; almost all is
   `skills/m3-expressive/visuals` (2571 webp/gif). The first sync downloaded every file
   sequentially over the tunnel.
2. PC `/api/config` also reports `/home/akula/.opencode` whose `bin/opencode` is a **271 MB**
   binary. We checked size only after downloading it; sync sat at `Файлы конфигурации: 58 из 59`
   downloading it (even though `.6` added progress).
3. Sync queried `/api/skill?location=<project>` for PC projects (up to 50, later 4 recent).
   Booting each PC project location loads its plugins and MCP servers (embed-search, cua-driver,
   blender, material-shape-studio, re-ghidra, mobile, …), taking tens of seconds each / minutes
   total and spawning heavy processes on the PC.

**Fix (`.5` → `.7`):**
- Prune dirs `visuals, screenshots, images, img, media, bin, node_modules, .git, dist, build,
  target, __pycache__, .venv, venv`; prune binary/media/archive extensions; deny top-level secrets/
  cli/service/log/db files.
- `getBytesLimited`: check `Content-Length` first, stream with 1 MiB hard cap / cancel stream.
- Skills: only PC default `GET /api/skill` (no arbitrary project locations).
- Parallelize dir listing (6) and file downloads (8).
- Overall 120 s timeout with readable error.
- Result on real PC: 57 files / 10 skills / 6 credentials in ~10–15 s over OpenTunnel, with
  progress `Проверка связи с ПК…` → `Файлы конфигурации: 49 из 57` → … → `Синхронизировано`.

**If it happens again:** check phone UI progress stage; if stuck at `Config inline files N/M`,
look for a huge file on PC under a non-pruned path/extension >1 MiB (getBytesLimited should cap it,
but each large file wastes a request); if stuck at `Применение настроек…`, local
`POST /api/location/reload` may be slow (e.g. synced PC config with heavy MCP servers trying to
start on phone) — it times out at 40 s local call timeout and reports error.

## PC log shows plugin/MCP loading whenever sync runs

Cause: calling `/api/skill?location[...]` for project dirs boots locations on the PC. Never do
that; see PC_SYNC.md. The default location `/api/skill` is safe because the PC service already has
it loaded.

## `/api/fs/list` 404 lines in PC log during user activity

Those entries predated our fix or come from other PC clients; verified via `opencode api get
'/api/fs/list?location%5Bdirectory%5D=...'` that the real PC server returns 200 for the config
dir. Our engine uses `OpenCodeServer.endpoint` with `location[directory]` query; works against
test and real PC once heavy files/projects were fixed.

## Release build cannot be inspected with run-as

`ai.opencode.mobilecode.local` release is not debuggable; `run-as` fails. Do not add debug data
wipes. If introspection is needed (local server password, files, config), temporarily build a
debuggable release (`isDebuggable = true` in `app/build.gradle.kts`), `adb install -r`, inspect
with `run-as`, then revert and build final non-debuggable build. Never publish debuggable final.

## Debug release shows «Совместимость приложений Android / 16 КБ страницы памяти»

Only debuggable test builds show this warning; at `.3` it listed `libopencode_server.so`, `librg.so`,
(legacy) `libpcre2-8.so` and even upstream JNI libs as unaligned to 16 KB. Since `.16` there is no
`libpcre2-8.so` and `librg.so` is self-built ripgrep without PCRE2. Debug `.3` was only for cleanup;
final non-debuggable `.4`+ builds do not show it and run on the real phone. If 16 KB devices
become target hardware, rebuild native payloads with `-Wl,-z,max-page-size=16384` / NDK flexible
page sizes; upstream Maven `.so`s would need same.

## `watcher backend not supported` / EACCES `/`, `/data` in local server log

Android apps cannot use inotify-style directory watchers on those paths; OpenCode logs errors but
everything else works. Because native watchers don't work, sync writes config files then explicitly
calls `POST /api/location/reload`. Local server log lives at
`files/local-opencode/logs/server.log`; full runtime log under
`files/local-opencode/home/.local/share/opencode/log/opencode.log`.

## Local `opencode-server.so` fails to start: ENOENT/EACCES or missing binary

- Binary lives in `android/app/src/main/jniLibs/arm64-v8a/libopencode_server.so` (gitignored).
  Fresh clone: run `scripts/fetch-native.sh`; publish Release APK instead of committing binaries.
- Must be packaged as `lib*.so` in `jniLibs` with `useLegacyPackaging = true` and
  `extractNativeLibs="true"` so it is extracted to `nativeLibraryDir` and executable. Android 10+
  refuses executing files from app data dirs.
- `librg.so` needed for `grep`/`glob`; since `.16` it is self-built ripgrep 16.0.0 **without PCRE2**
  (`NEEDED` only `libdl`/`libc`), so legacy `libpcre2-8.so` is no longer needed or shipped. Env
  `OPENCODE_RIPGREP_PATH` points to `librg.so` and `LD_LIBRARY_PATH` to nativeLibraryDir.
- Network tools (curl/wget/git) need bundled `libul_libssl.so`/`libul_libcrypto.so` (OpenSSL 4.1.1)
  and `libul_libcurl.so` (libcurl 8.24.0) on `LD_LIBRARY_PATH`; CLI tools are self-built. Verify
  with `scripts/fetch-native.sh` if any `libcli_*`/`libul_*` is missing.

## Self-built userland issues (`.16`)

- **`grep`/`sed` say `memory exhausted` on a regexp:** fixed in `.16` builds by patching gnulib
  `xmalloc.c` in static musl tools so zero-sized `reallocarray` calls request one byte (musl
  returns `NULL` for `reallocarray(NULL, 0, size)`, unlike glibc). Run `scripts/fetch-native.sh`
  to rebuild; if using an old `.16` APK from before the fix, rebuild/reinstall it.
- **Android 17 W^X / SELinux blocks executing app-storage binaries:** `tcc -run` and
  `android_c_run` work in memory; `tcc -c` and shared objects work; linked executables (`tcc -o`)
  and memfd binaries fail with `Permission denied` / `Errno 13`. The zstd loader remains blocked
  and is not shipped. Don't try `chmod +x` or app-storage paths.
- **TCC runtime stale after update:** `.16` changed TCC to self-built bionic dynamic + new runtime
  zip; `TccRuntime.MARKER = .ready-v2` forces re-extraction over the old `filesDir/toolchains/tcc`
  runtime. If `tcc` fails with missing headers/CRT/`libtcc1.a`, clear the app's extracted toolchain
  dir on test build (not app data) or check `.ready-v2` marker was written.
- **Git segfaulted on Android:** bionic `getpwuid` returns `pw_gecos == NULL`; git dereferenced it.
  Fixed in `.16` by building git 2.98.0 with `NO_GECOS_IN_PWENT`. Also build-time shell paths use
  `SHELL_PATH=/system/bin/sh` / `SHELL=/bin/bash` via `git-build-shell.patch` (legacy Termux
  `/data/data/com.termux/.../sh` strings no longer exist).
- **Musl static network tools fail DNS:** statically linked musl `curl`/`wget`/`git` cannot resolve
  Android DNS (no `/etc/resolv.conf` / netd resolver path). Therefore network tools/libs are built
  with NDK r28c **bionic dynamic**, while local-only CLI tools stay static musl PIE via Zig.
- **Self-build prerequisites:** Zig 0.17.x, NDK r28c, Rust stable with `aarch64-linux-android`,
  clang, cmake, make, perl, patch, curl, git. Run `scripts/fetch-native.sh` (calls
  `scripts/build-opencode-android.sh` + `scripts/build-selfbuilt-userland.sh`). Patches live in
  `scripts/patches/{gzip-head,wget-openssl4,wget-tmpdir,git-build-shell}.patch`; template manifest
  `scripts/userland-map.txt`. Legacy `fetch-userland.py`/`build-userland.py` are gone.
- **Release status:** `.16` is published as `v0.9.11-local.16` (latest published release). Do not
  publish future releases without an explicit user request.

## `adb install -r` loses data / asks uninstall

Cause: different package id or signing key. Keep `applicationId = ai.opencode.mobilecode.local`
(without `.debug`) and `signingConfig = signingConfigs.getByName("debug")` from the same
`~/.android/debug.keystore`. Never uninstall/clear to "fix" install mismatch; if signature differs,
stop and investigate.

## `gh repo create ... --push` failed with `index-pack failed` / missing object

Cause: original clone was `--depth 1 --filter=blob:none` sparse; GitHub refused shallow objects.
Fix: create orphan branch `main` with current tree and push that; repo history is one commit.
Remember to keep `origin` untouched and push with `git push github main`.

## npm/npx/node missing on phone

Only `libopencode_server.so` (Bun runtime), bundled self-built CLI userland/libs (`libcli_*.so` /
`libul_*.so` / `libqjs_cli.so` / `libtcc_cli.so` in `nativeLibraryDir`, symlinked into
`local-opencode/bin`) and Android system `sh`/toybox are executable. PC config synced from real
machine may reference PC plugins/MCP stdio commands with absolute paths
or `npx`/`bun x`; they may fail to load on the phone server after `location/reload` (harmless for
chat/tools that don't depend on them). A real tool extension for phone APIs should use a Kotlin
HTTP/MCP bridge inside the APK, not external Node packages.

## Sync succeeded but model sends «Invalid credential»

Cause: synced credential is a placeholder/fake or PC key revoked. We saw this only with synthetic
test credentials; real credentials worked. Settings → Подключения shows accounts; remove/replace
bad account or pick a free model. Never leave test credentials in the phone app after testing.
