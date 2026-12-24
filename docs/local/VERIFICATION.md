# Verification report — OpenCode Local

This is the detailed on-device verification log moved out of the README. Device: Realme GT Neo 6
(RMX3852, Android 17/API 37, arm64-v8a), adb over Wi‑Fi. Every release update used `adb install -r`
with the same package/signing key, preserving app data and sessions.

## `0.9.11-local.18` (latest published, versionCode 18)

Released 2026‑12‑24 as <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.18>
(latest published; previous published release `v0.9.11-local.17`, versionCode 17, 113,310,633
bytes, SHA-256 `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`). Root
`README.md`/`README.ru.md` updated to `.18`; `THIRD_PARTY_NOTICES.md` unchanged.

- **Build/APK:** `0.9.11-local.18` (versionCode 18, versionName `0.9.11-local.18`), Android
  13+/arm64-v8a, package `ai.opencode.mobilecode.local`. Built with
  `OC_VERSION_NAME=0.9.11-local.18 OC_VERSION_CODE=18 ./gradlew :app:assembleRelease -x lint`,
  signed with `scripts/sign-release.sh`: dedicated release key + v3 proof-of-rotation lineage
  (v3 signer cert SHA-256
  `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`). APK
  `OpenCode-Local-0.9.11-local.18-arm64.apk`: **113,318,825 bytes**, SHA-256
  `6848839015841b00e1ec75b1af09702f144ea0096928714a932001609fbfb502`.
- **In-place install verified:** on Realme GT Neo 6 (Android 17) with `adb install -r` over `.17`
  (no uninstall/clear); `versionCode=18` / `versionName=0.9.11-local.18` verified, app data and
  sessions preserved, app + local server running.
- **Confirmation gate changes:** `DANGEROUS_TOOLS` narrowed to exactly `sms_send`, `ui_tap`,
  `ui_swipe`, `ui_type` (the other 11 `.17` tools no longer prompt). Dialog has Allow once / Allow
  for this session / Deny; session allowance is in-memory per tool until process restart. Settings →
  Phone tools → "Confirm dangerous tools" (`SharedKeys.toolConfirmationEnabled`, default ON; OFF
  makes `requireApproval` a no-op), plus Android 14+ "Allow full-screen confirmations"
  (`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`, fallback app notification settings). Launch uses a
  high-priority notification (`tool_confirmations` channel, category call, ongoing, 90 s timeout,
  tag `tool_confirmation` id 4100, `setFullScreenIntent` + `contentIntent`,
  `USE_FULL_SCREEN_INTENT`); on Android 17 with screen on/unlocked the same PendingIntent is sent
  explicitly. `ToolConfirmationActivity` is `singleTop` + `onNewIntent`; FIFO queue serializes
  requests; notification cancelled on resolve/timeout. `requireApproval` fails fast with
  `ToolException` if notifications disabled/permission missing/full-screen not allowed.
- **Device verification (Realme GT Neo 6, Android 17, debug build
  `ai.opencode.mobilecode.local.debug` installed separately; release `.17` app/data untouched
  during the debug test, debug package uninstalled afterwards):** app minimized to Home; MCP
  `sms_send` call triggered while backgrounded → full dialog appeared with title
  `Разрешить android_sms_send?` and all three buttons; tapping Deny returned JSON-RPC error
  `User denied confirmation for android_sms_send`; tapping "Разрешить на эту сессию" resolved
  `approved=true` in logs. The `.18` release was then installed in place over `.17` with data
  preserved.
- **Tests:** new `android/app/src/test/kotlin/ai/opencode/app/local/ToolConfirmationTests.kt`
  (5 tests: exact 4 dangerous tools; requiresConfirmation true/false for old tools/benign; per-tool
  session allowance + reset; summarize relevant args/truncation/no args); 24 `PcSyncTests` remain.
  `android/scripts/check.sh` runs translations ru, `assembleDebug`, `lintDebug`,
  `:app:testDebugUnitTest --tests PcSyncTests --tests ToolConfirmationTests`. Lint suppression
  `@SuppressLint("MissingPermission")` on `postNotification` (notification checks happen in
  `confirmationBlocker`). Local `check.sh` passed (`BUILD SUCCESSFUL`); `:app:compileReleaseKotlin`
  passed. Full plain `:app:testDebugUnitTest` still has 18 legacy upstream app-test failures
  (remote-only Home assumptions), excluded from the fork gate as before.
- **CI:** `.github/workflows/ci.yml` is the fast fork gate only (push/PR `main` +
  `workflow_dispatch`; ubuntu-24.04, JDK 21, SDK platform 37.1 + build-tools 37.0.0; **no** NDK,
  Zig, Rust, host deps, `fetch-native`, lint or translations; runs `./gradlew :app:assembleDebug
  :app:testDebugUnitTest --console=plain --tests 'ai.opencode.app.sync.PcSyncTests' --tests
  'ai.opencode.app.local.ToolConfirmationTests'`). Verified locally with `jniLibs` and
  `assets/toolchains` temporarily hidden → `BUILD SUCCESSFUL`. Heavy pipeline lives in
  `.github/workflows/native-payloads.yml` (tags `v*` + `workflow_dispatch`; NDK 28.2.13676358,
  host deps incl zstd/cmake/clang, Zig 0.17.1, Rust stable + aarch64-linux-android, cache,
  `JOBS=4 scripts/fetch-native.sh`, `:app:assembleDebug -x lint`, uploads
  `native-payloads-<ref>` + debug APK artifacts). `.github/workflows/close-outside-prs.yml`
  deleted.
- **Android-only cleanup:** entire upstream `ios/` tree removed (2139 files, ~43 MB) and
  `.github/workflows/ios-release.yml` removed; issue templates + `label-issue-platform.yml`
  made Android-only; root `AGENTS.md` refreshed. Upstream `android-release.yml`,
  `relay-deploy.yml`, `label-issue-platform.yml` remain (`label-issue-platform.yml` Android-only);
  `relay/` and `packages/` remain.

- Local-only build: fresh launch opens a ready session on the local server; chat/streaming, title
  generation, `bash` and `grep` tools work in the private workspace.
- Updates were always installed with `adb install -r` (no uninstall, no clear data): the existing
  session and messages survived from `0.9.11-local` → `.2` → `.3` → `.4`.
- PC sync tested against an isolated temporary PC OpenCode server on the LAN with synthetic
  config/agents/commands/skills (including a project-local skill) and synthetic API credentials:
  - pairing via pasted `…/auth/connect/<code>` link succeeded while the local Home stayed active;
  - sync reported files/skills/credentials; synced command appeared in `/` autocomplete, synced
    skill loaded through the model's skill tool, synced credentials appeared in Settings →
    Подключения (OpenAI, OpenCode Go) and were actually picked up by the local provider catalog;
  - cold start with the PC online auto-synced a newly added PC command in parallel with local
    connect;
  - with the PC server stopped, the app reopened, showed the local sessions and replied to a new
    message (`Offline check: reply OK` → `OK`), while the sync source showed the offline error.
- Test artifacts/fake keys were removed from the phone afterwards.
- Sync against the real PC setup (global config ~280 MB / 2600 files including `m3-expressive`
  visuals and a 271 MB `~/.opencode/bin/opencode`, 44 projects, 6 stored credentials) via the
  OpenTunnel address:
  - first version hung because it tried to download the huge files and queried every project
    location (booting PC plugins/MCP servers);
  - after pruning binary/visual dirs and limiting skill discovery to the default PC location,
    sync completes in roughly 10–15 s over the tunnel with live progress (`Файлы конфигурации:
    49 из 57`, then `Навыки…`, `Подключения…`, `Применение настроек…`) and finishes with
    `Синхронизировано: файлов 57, навыков 10, подключений 6`.
- Android tools (`.9`): installed in place preserving data; in chat the free model invoked
  `android_device_info` (reply: phone RMX3852/realme, Android 17, battery 89%) and
  `android_permissions_status` (listed granted POST_NOTIFICATIONS/CAMERA, missing contacts/SMS/
  calendar/location, listener/accessibility not yet enabled). Permission-gated tools return
  guidance until the user grants/enables them.
- Scripting runtimes (`.10`): installed in place preserving data; model called
  `android_python_run` (CPython 3.14.8 printed 42), `android_js_run` (QuickJS printed 42),
  `android_runtimes_status` (Python JNI + qjs 0.18.0 in PATH) and ran shell
  `qjs -e 'print(21+21)'` → 42.
- Python packaging & TinyCC (`.11`): installed in place preserving data; verified `pip 26.3.1`,
  `setuptools 84.2.1`, `ensurepip 26.3.1`; `android_python_pip install six` → `.pydeps`, then
  `android_python_run` imported `six 1.17.0`; `android_python_pip --version` printed the pip
  version; `android_c_run` printed `C=42`; shell `tcc -run t.c` printed `T=42`; `tcc -o t t.c`
  compiled successfully while `./t` was blocked by Android W^X (use `tcc -run`/`android_c_run`).
- GNU userland + pip fix (`.12`): installed in place preserving data; bash 5.3.20, coreutils 9.12,
  sed 4.10, gawk 5.4.2, tar 1.35, xz 5.8.5, zstd 1.6.0, diff 3.12, grep 3.12, git 2.98.0
  init/add/commit/log, curl https → HTTP 200, wget example.com, gzip round-trip; `pip install
  numpy` → 2.6.0rc1 android_arm64_v8a in `.pydeps`, imported and computed 15.
- Runtime fixes (`.13`): installed in place preserving data; local git push/clone/push worked;
  tar -czf/-xzf round-trip worked; from `python_run` subprocess calls to bash/git/tcc succeeded and
  env vars (LD_LIBRARY_PATH, GIT_EXEC_PATH, SSL_CERT_FILE, OPENCODE_TCC_BIN) were present;
  `dns.resolver.resolve('example.com','A')` returned 8.6.112.7; `freeze_time('2020-01-01')`
  completed instantly with `datetime.now().year == 2020`.
- Attached images as files (`.14`): attached a red 64×64 PNG through the composer; the model answered
  “solid red square” and reported the saved read-only blob path
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/<hash>`.
- Self-built server (`.15`): installed in place preserving data; app starts, chat + MCP bridge work
  (`android_runtimes_status` reply “SELF BUILD OK; Python … Chaquopy”). APK 132,922,008 bytes
  (~127 MiB). Custom zstd loader test: `memfd_create` + exec from the app UID fails with
  `PermissionError: [Errno 13] Permission denied: '/proc/self/fd/…'` (Android W^X/SELinux), so it
  was not integrated.
- All remaining binaries self-built (`.16`): installed in place with data preserved (existing
  session survived). `android_c_run` printed `C=42`; shell `tcc` compiled a linked executable and a
  shared object (and `tcc -run` worked); `qjs -e 'print(42)'` → 42; bash/sed/awk/tar/xz/zstd/diff/
  grep/jq versions printed; gzip/bzip2/xz/zstd round-trips and diff worked; curl HTTPS → HTTP 200,
  wget fetched example.com; git local init/commit/push/clone/log worked, and `git ls-remote` over
  HTTPS returned the GitHub HEAD; LTO `grep -E`/`sed s///` and `bash` extracted from the APK were
  checked on the phone. APK 128,688,189 bytes, SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; published as
  `v0.9.11-local.16` (previous published release).
- Custom zstd loader, release signing, confirmation gate, tests/CI (`.17`):
  - **Build/APK:** `0.9.11-local.17` (versionCode 17), Android 13+/arm64; APK
    `OpenCode-Local-0.9.11-local.17-arm64.apk` **113,310,633 bytes**, SHA-256
    `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b`; savings vs `.16`
    −15,377,556 bytes (−11.95% from 128,688,189). LTO remains from `.16` for static musl tools
    except QuickJS.
  - **Release signing rotation:** dedicated PKCS12 release key `keystore/release.p12` (cert
    SHA-256 `54da7a7b9583e70bd0af4077265c1c54d9cec77f49dd4eae275c1703c9f8f6a9`) with v3
    proof-of-rotation lineage from the previous debug cert (SHA-256
    `523216b34119a43b5f6bb2d85889d26158f65a35ed4a86ec80ab05aa82d5e45e`); `scripts/sign-release.sh`
    signs Gradle's `app-release.apk` with only v3 (`--rotation-min-sdk-version 33`). Verified
    `adb install -r` over debug-signed `.16` succeeded and preserved app data/sessions.
  - **zstd loader verified in the release app on the phone:** server payload compressed
    `zstd -22 --ultra` into `libopencode_server_payload.so` (46,504,634-byte container; raw
    158,992,648 bytes); `libopencode_server.so` ~59 KB stub decompresses into a `memfd` and loads
    with `android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD)`, calling `main` resolved via entry GOT
    directly (no `execve`). Static musl CLI payloads (18 payloads, 129 aliases) compressed into
    `libcli_payloads.so` (3,519,851-byte container); `libcli_loader.so` maps ELF segments in
    anonymous memory and starts musl `_start` with crafted auxv; `userland-map.txt` points static
    commands to `libcli_loader.so`. Verified: server running, `grep -E`, `sed s///`, `qjs`,
    `git --version`, `tar --version` all work through the zstd loader.
  - **Confirmation gate verified (`.17` as shipped; superseded by `.18`):**
    15 dangerous tools blocked on the two-button Allow once / Deny dialog (e.g.
    `Разрешить android_vibrate?`); tapping Deny returned
    `User denied confirmation for android_vibrate` without executing the action; 90 s timeout
    returns `Confirmation timed out for android_<name>` (code path). Tool descriptions from MCP
    note the confirmation requirement; English/Russian dialog strings added.
  - **Tests/CI (`.17` as shipped; CI rewritten in `.18`):** `PcSyncTests` 24 tests (path
    traversal/symlink escape/denied paths/skill dir/credential merge branches + activation);
    `android/scripts/check.sh` ran `translations.py ru`, `assembleDebug`, `lintDebug`,
    `:app:testDebugUnitTest --tests 'ai.opencode.app.sync.PcSyncTests'`; legacy upstream
    onboarding/live-activity tests (18) excluded. Local run passed (`BUILD SUCCESSFUL`). `.17`
    `.github/workflows/ci.yml` built native payloads itself (NDK 28.2.13676358, Zig 0.17.1, Rust,
    `JOBS=4 scripts/fetch-native.sh`) then ran `check.sh`; in `.18` those moved to
    `native-payloads.yml` and `ci.yml` became the fast gate. Lint fixes
    (camera/telephony uses-feature required=false, missing-permission suppression on location) are
    in place.
  - **Docs/licensing:** `THIRD_PARTY_NOTICES.md` + `docs/local/licenses/` added (GPL-2.0/GPL-3.0/
    LGPL-2.1/Apache-2.0/MIT/BSD/0BSD/bzip2/curl/jq/PCRE2/zlib/Unlicense, source URLs, build
    scripts/patches, written offer, TinyCC LGPL notice, Maven note); README trimmed to `README.md`
    (English) + `README.ru.md` (Russian) with other translations removed; detailed verification
    moved to this file.
- The final build (`.18`, non-debuggable, release-key-signed with rotation lineage) is installed
  in place over `.17` alongside the untouched official app (`ai.opencode.mobilecode`, 0.9.15);
  all app data and sessions were preserved across every in-place update.
