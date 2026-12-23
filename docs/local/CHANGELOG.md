# Changelog — local fork

Versions are stamped with `OC_VERSION_NAME=0.9.11-local.N OC_VERSION_CODE=N`; Android package
`ai.opencode.mobilecode.local` (debug: `.local.debug`), signed with local debug keystore so
`adb install -r` preserves data. Upstream base: `anomalyco/opencode-mobile` `dev` (2026‑12‑23),
OpenCode server 2.6.7 bionic arm64.

## `0.9.11-local.7` (current, versionCode 7)

- Fixed slow/hanging PC sync on real configurations:
  - prune `bin/` (avoided 271 MB `~/.opencode/bin/opencode`), binary/media dirs (`visuals/` etc.)
    and binary extensions, 1 MiB per-file cap;
  - `getBytesLimited` in `PcSync` checks Content-Length and aborts stream over cap;
  - removed scanning of arbitrary PC project locations via `/api/skill?location=...` (was booting
    PC plugins/MCP servers for 44 projects); only default PC `/api/skill` is read;
  - concurrent directory listing (Semaphore 6) and file downloads (Semaphore 8);
  - overall 120 s sync timeout with localized error; 150 ms progress ticker.
- Verified on real PC via OpenTunnel: 57 config files, 10 skills, 6 credentials in ~10–15 s;
  progress observed `Проверка связи с ПК…` → `Файлы конфигурации: 49 из 57` → … →
  `Синхронизировано: файлов 57, навыков 10, подключений 6`; local sessions/data preserved.
- README translated to ru/es/de/fr/zh-CN/ja with language switcher, pushed to GitHub
  `ZuzeTt/opencode-local`; release `v0.9.11-local.7` has APK asset.
- Added maintainer docs in `docs/local/` and fork rules in root `AGENTS.md` (this change).

## `0.9.11-local.6` (versionCode 6)

- Added live sync progress to `PcSync`/`AppSyncSheet`: stages Connecting, ConfigFiles, Skills,
  Credentials, Applying with current/total; strings English+Russian.
- Parallel directory listing/download; removed arbitrary project-location skill scan.
- Removed timeout wrapper's blocking issue via `runInterruptible`/`runBlocking`.
- Found remaining hang at `Файлы конфигурации: 58 из 59`: was downloading 271 MB binary from
  `~/.opencode/bin/opencode` before size check; fixed in `.7`.

## `0.9.11-local.5` (versionCode 5)

- Performance pruning for sync (directories visuals/screenshots/images/...; binary extensions;
  1 MiB per-file cap; total bytes cap; project scan reduced to default + 4 recent concurrently).
- Overall timeout + localized `sync_error_timeout`; still sequential file download.
- Installed in place; data preserved. Still felt slow on real PC due project location boot and
  large file handling.

## `0.9.11-local.4` (versionCode 4)

- Final non-debuggable release after cleanup testing; still initial sync implementation (copied
  all config files up to 64 MB / 3000 files sequentially, queried up to 50 PC projects).
- Tested synthetic PC sync and cleaned fake test data; published first GitHub repo/release
  (`OpenCode-Local-0.9.11-local.4-arm64.apk`, sha `f3ddfff9…`), then superseded.

## `0.9.11-local.3` (versionCode 3, temporary debuggable)

- Temporarily `isDebuggable = true` release only to use `run-as` for inspecting/cleaning local
  test artifacts and reading local server password during tests. Never shipped as final.
- Reverted before `.4`.

## `0.9.11-local.2` (versionCode 2)

- Added PC → phone background sync feature:
  - `PcSync` engine (configs, skills, `/api/credential` providers, local `/api/location/reload`);
  - `AppFeaturePcSync`, sync UI `AppSyncSheet`, Settings → Синхронизация с ПК, drawer/settings
    delegate plumbing;
  - Resonance pairing re-enabled only for explicit pairing while local Home active; successful
    health probe of non-loopback PC while local Home active goes to `finishPcSyncPairing` (saves
    PC as secondary source, keeps local server active, opens sync sheet, starts sync);
  - auto-sync on app launch (`Action.Task` merges local start + `PcSyncRequested`) and on foreground
    return; manual «Синхронизировать» / «Забыть»; offline error status.
- Verified local data preserved across `.2` update and existing session continued working.

## `0.9.11-local` (versionCode 1)

- Initial standalone fork:
  - bundled OpenCode 2.6.7 bionic aarch64 server as `jniLibs/arm64-v8a/libopencode_server.so`
    (from `bd-loser/opencode-bionic` v2.6.7), plus Termux `librg.so`/`libpcre2-8.so` for search;
  - `LocalServerRuntime` spawns server on 127.0.0.1 with private HOME/XDG/workspace, random Basic
    password, `OPENCODE_PASSWORD`, env for ripgrep; health polling;
  - `LocalServerService` foreground service (`specialUse`) + notification;
  - `AppFeature` `Action.Task` auto-starts/connects local server; onboarding hidden; new session
    opened on first run; boot/error screen; local retry;
  - package id `ai.opencode.mobilecode.local`, label `OpenCode Local`, teal icon, release signed
    with debug keystore;
  - build-logic `jvmToolchain(21)`.
- Verified on Realme GT Neo 6: fresh launch, chat pong/OK streaming, title generation, `bash` and
  `grep` tools, separate install next to official OpenCode 0.9.15.
