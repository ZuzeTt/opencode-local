# Android tools for the agent (implemented in `0.9.11-local.9`; hybrid scripting runtimes in `.10`–`.12`)

## Architecture: in-app MCP bridge

The fork ships an in-process **MCP (Model Context Protocol) server** written in Kotlin:

- `local/AndroidMcpServer.kt` — tiny HTTP server bound to `127.0.0.1:4097` (or next free loopback
  port), protected by a per-install random `Authorization: Bearer <token>` stored in
  `shared_prefs/local_android_mcp.xml`. Speaks MCP legacy Streamable HTTP (JSON-RPC 2.0 over
  `POST /mcp`: `initialize`, `notifications/initialized` → 202, `tools/list`, `tools/call`; `GET`
  returns 405), verified against OpenCode's MCP client.
- `local/AndroidTools.kt` — tool definitions (`definitions`) + handlers; `ToolOutcome(text, isError)`.
- `local/PythonRuntime.kt` + `src/main/python/opencode_python.py` — embedded CPython via Chaquopy (JNI,
  in-process) with stdout/stderr capture and a trace-based timeout; powers `python_run` / `python_info`.
- `local/CliRuntimes.kt` — CLI runtimes extracted to `nativeLibraryDir` and symlinked into
  `local-opencode/bin` (first in `PATH`): currently QuickJS-NG (`libqjs_cli.so` + `libqjs.so`, wrapper
  `qjs`). Powers `js_run` and `jq`-style `qjs -e '…'` calls from the agent's shell. `runtimes_status`
  reports both. Hybrid rationale: JNI for runtimes that need packaged native extensions (Python via
  Chaquopy); CLI executables for lightweight standalone interpreters (QuickJS), which Android's W^X
  rule allows from `nativeLibraryDir`.
- `local/AndroidNotificationListener.kt` — NotificationListenerService reference for active
  notifications.
- `local/AndroidAccessibilityService.kt` + `res/xml/accessibility_service_config.xml` — gesture /
  window-tree access for `android_ui_*`.
- `LocalServerRuntime.ensureStarted` starts `AndroidMcpServer` before spawning
  `libopencode_server.so` and passes its config document through the environment variable
  **`OPENCODE_CONFIG_CONTENT`** (OpenCode virtual config source). The injected entry is:
  ```json
  {"mcp":{"servers":{"android":{
    "type":"remote","url":"http://127.0.0.1:4097/mcp",
    "headers":{"Authorization":"Bearer <token>"},
    "oauth":false,"protocol":"legacy","codemode":false,
    "timeout":{"startup":15000,"catalog":15000,"execution":60000}
  }}}}
  ```
  Because this is a config document merged above the user's files, PC sync overwriting
  `~/.config/opencode/opencode.json` never removes the Android MCP server.
- On a cold app process start, an old orphaned local server on 4096 is killed and respawned so it
  picks up the current `OPENCODE_CONFIG_CONTENT`/token/port.
- OpenCode namespaces MCP tool names with the server name (`android`), so MCP tool `device_info`
  appears to the model as **`android_device_info`**. All tools below are listed in UI/chat with the
  `android_` prefix.
- The local server connects to the bridge on each location boot; `/api/mcp` shows `android` as
  `connected`. Existing user MCP servers from synced PC config remain alongside it.

## Tool list (MCP names; model sees `android_<name>`)

No dangerous permission needed:
- `device_info` → `android_device_info` — model/Android/SDK/ABIs, battery %/charging/temp, screen on,
  network transports, volumes, storage free/total, uptime, locale/timezone, display size/density.
- `clipboard_get` / `clipboard_set` → `android_clipboard_get` / `android_clipboard_set` — read/write
  clipboard text (Android may restrict clipboard reads when app is not foreground).
- `apps_list` → `android_apps_list` — launchable apps (package + label), filter/limit (uses `<queries>`
  MAIN/LAUNCHER visibility).
- `open_url` → `android_open_url` — ACTION_VIEW.
- `launch_app` → `android_launch_app` — launch by package name.
- `share_text` → `android_share_text` — share sheet or direct package.
- `open_settings` → `android_open_settings` — app_details, app_notifications, notification_listener,
  accessibility, wifi, bluetooth, location, sound, display, battery, storage, nfc, language, date,
  device_info, settings.
- `media_control` → `android_media_control` — play/pause/toggle/next/previous/volume_up/volume_down/
  mute/unmute/set_volume on music/ring/notification/alarm/call stream (MODIFY_AUDIO_SETTINGS).
- `vibrate` → `android_vibrate` — vibration one-shot (VIBRATE).
- `tts_speak` / `tts_stop` → `android_tts_speak` / `android_tts_stop` — Android TextToSpeech.
- `permissions_status` → `android_permissions_status` — granted runtime perms + listener/accessibility
  state.
- `python_run` → `android_python_run` — run Python 3.14 code in the embedded CPython (JNI); args
  `code`, optional `timeout_ms` (1–120 s); returns JSON `{ok, stdout, stderr, duration_ms, error?}`;
  cwd is the OpenCode workspace, fresh globals each call, output clipped at 64 KB.
- `python_info` → `android_python_info` — embedded Python version/paths/packaged distributions.
- `js_run` → `android_js_run` — run JS via the QuickJS-NG CLI executable (`qjs -e code`); returns JSON
  `{ok, exit_code, stdout, stderr, duration_ms, error?}`; cwd is the workspace.
- `runtimes_status` → `android_runtimes_status` — reports Python JNI + QuickJS CLI + TinyCC availability/version/path.
- `python_pip` → `android_python_pip` — run pip in the embedded Python runtime; `install ...` auto-targets
  `workspace/.pydeps` (added to `sys.path` for subsequent `python_run` calls). `install` adds
  `--only-binary=:all:` by default, so source distributions are never built (pip's build-isolation
  subprocess crashes on Android with `Unable to find class
  com/android/internal/os/ApplicationSharedMemory`). Prebuilt wheels work: pure-Python and
  Android/bionic wheels (verified numpy 2.6.0rc1 cp314 android_arm64_v8a installs and imports). If
  no compatible wheel exists, pip fails fast with a `hint` suggesting build-time bundling.
- `c_run` → `android_c_run` — compile and run C source with TinyCC (`tcc -run`, in memory) on arm64
  bionic with bundled ndk-sysroot headers + `libc`/`libm`/`libdl`; returns JSON with exit_code,
  stdout, stderr, duration.
- **GNU CLI userland (`.12`)**: `bash` 5.3.20, GNU coreutils 9.12 (multicall; 101 applets), sed 4.10,
  gawk 5.4.2 (`awk`), findutils, tar 1.35, xz 5.8.5, zstd 1.6.0, diffutils 3.12, jq, git 2.98.0
  (with `git-remote-http`/https helper), curl, wget, grep 3.12, gzip, bzip2 — 135 command names
  symlinked into `local-opencode/bin` first in `PATH`. Executables are `libcli_*.so` and their
  shared libraries `libul_*.so` in `jniLibs/arm64-v8a` (generated by `scripts/build-userland.py`
  from Termux bionic debs fetched by `scripts/fetch-userland.py`). `Userland.kt` creates command and
  SONAME symlinks, extracts `cert.pem`, configures `WGETRC`, sets `GIT_EXEC_PATH`/`GIT_TEMPLATE_DIR`/
  `GIT_PAGER=cat` and CA env vars, and points `SHELL` at bundled bash.
- **TinyCC CLI runtime**: `tcc` 0.9.28 in `PATH` (symlink to `libtcc_wrap.so`); use `tcc -run file.c`
  to compile+run in memory, `tcc -c file.c` for object files, `tcc -o prog file.c` to link. Linked
  binaries written under app storage cannot be exec'd directly (Android W^X); use `tcc -run` or
  `android_c_run` to run C.
- **Python packaging**: `pip` 26.3.1 + `setuptools` 84.2.1 are embedded via Chaquopy pip; a small
  `ensurepip` shim exposes `version()`/`bootstrap()` (no bundled wheels to install).

Permission-gated:
- `notify` → `android_notify` — local notification (POST_NOTIFICATIONS on Android 13+).
- `notifications_list` → `android_notifications_list` — active notifications via Notification access
  (user enables Settings → Notifications → Device & app notifications → OpenCode Local).
- `torch` → `android_torch` — camera flashlight (CAMERA runtime permission).
- `contacts_search` → `android_contacts_search` — READ_CONTACTS.
- `sms_list` / `sms_send` → `android_sms_list` / `android_sms_send` — READ_SMS / SEND_SMS.
- `calendar_events` → `android_calendar_events` — READ_CALENDAR.
- `location` → `android_location` — ACCESS_FINE_LOCATION or ACCESS_COARSE_LOCATION (last known /
  single update up to 8 s).
- `ui_dump` / `ui_tap` / `ui_swipe` / `ui_type` → `android_ui_*` — requires user to enable
  **Settings → Accessibility → OpenCode Local** (accessibility service). They read the active window
  tree (text/desc/id/clickable/editable/bounds), dispatch tap/swipe gestures and set text on the
  focused editable node.

Missing runtime permissions return a readable tool error with instructions (Settings → Apps →
OpenCode Local → Permissions, or `adb shell pm grant ai.opencode.mobilecode.local <permission>`), not
a crash. Notification listener / accessibility need manual system-settings toggles; the agent can
open those screens via `android_open_settings`.

Manifest additions: `MODIFY_AUDIO_SETTINGS`, `CAMERA`, `READ_CONTACTS`, `READ_SMS`, `SEND_SMS`,
`READ_CALENDAR`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`; `<queries>` for launcher apps and
`TTS_SERVICE`; services `AndroidNotificationListener` and `AndroidAccessibilityService` (protected by
`BIND_*` permissions).

## Verified self-built server and zstd loader limit (`.15`, Realme GT Neo 6)

- APK `132,922,008` bytes installed in place (data preserved); app opens, chat works,
  `android_runtimes_status` called from the model returned “SELF BUILD OK” and confirmed Python
  (Chaquopy) is available.
- Zstd loader experiment: `memfd_create` + `subprocess.run(['/proc/self/fd/<fd>'])` from
  `python_run` inside the app → `PermissionError: [Errno 13] Permission denied` (Android W^X /
  SELinux blocks executing anonymous memfd binaries for targetSdk 37). Executing from
  `filesDir` is also denied (`./t: Permission denied`, seen with TinyCC link output). Therefore
  zstd-compressed executable payloads cannot be launched on this setup without root/policy
  changes; the APK continues to ship uncompressed native libs and only self-build reduced size.

## Verified image attachments as files (`.14`, Realme GT Neo 6)

- Local server env now includes `OPENCODE_FLAGS=media_blob` (LocalServerRuntime).
- Attached a 64×64 solid red PNG via composer + → Photos; asked the model for the color and saved
  file path. Reply: “solid red square” and
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/dadb95afa5cfdde0baa1172761b80f242c9807734b4a5eeda3fa92e4b6e68552`
  — confirming the image is stored in the blob store and named as a file path in the model context.
- Note: the blob file is read-only and has no extension; the prompt tells the model to copy it to a
  path with the extension before editing. Old already-sent inline images remain inline.

## Verified runtime fixes on phone (`.13`, Realme GT Neo 6)

Installed in place with `adb install -r` (data/sessions preserved; `0.9.11-local.13`; APK
159,988,888 bytes):
- Local git push/clone/commit all worked after patching Termux `/bin/sh` path to `/system/bin/sh` and
  adding git-upload-pack/receive-pack symlinks (pull test only lacked upstream tracking; transport
  itself works).
- `tar -C tt -czf tt/tgz a; tar -C tt -xzf tt/tgz; cat tt/a` → `hello` (compressor shell works).
- From `python_run`: subprocess `bash`, `git`, `tcc` found via PATH; env flags LD_LIBRARY_PATH,
  GIT_EXEC_PATH, SSL_CERT_FILE, OPENCODE_TCC_BIN all `True`.
- `dns.resolver.resolve('example.com','A')` → 8.6.112.7 (Android DNS auto-config).
- `freeze_time('2020-01-01').start()` → instant, `datetime.now().year` → 2020 (`_MONOTONIC` clock +
  user-code-only line tracing).
- PyJWT RS256 remains unavailable: no `cryptography` cp314 Android wheel (HS256 works).

## Verified CLI userland and pip fix on phone (`.12`, Realme GT Neo 6)

- Installed in place with `adb install -r` (data/sessions preserved; `0.9.11-local.12`; APK
  159,985,640 bytes).
- Shell: `bash --version` → 5.3.20; `ls --version` → GNU coreutils 9.12; `sed` 4.10; `awk` → GNU
  Awk 5.4.2; `tar` 1.35; `xz` 5.8.5; `zstd` 1.6.0; `diff` 3.12; `grep` 3.12; `jq` runs; `git
  --version` → 2.98.0; `git init`/`add`/`commit`/`log` worked; `curl -s -o /dev/null -w
  HTTP=%{http_code} https://example.com` → HTTP=200; `wget -qO- https://example.com` returned the
  Example Domain HTML; `printf hello | gzip | gzip -d` → hello.
- `android_python_pip install numpy` with the new `--only-binary=:all:` default succeeded:
  numpy 2.6.0rc1 (cp314, android_arm64_v8a) into `.pydeps`; `python_run` imported it and computed
  `np.arange(6).reshape(2, 3).sum()` → 15. This replaces the previous failure where pip fell back to
  `numpy-2.5.5.tar.gz`, tried build isolation via `/system/bin/app_process64`, and died with
  “Unable to find class com/android/internal/os/ApplicationSharedMemory”.

## Verified scripting runtimes on phone (`.11`, Realme GT Neo 6)

Installed in place with `adb install -r` (data/sessions preserved, version `0.9.11-local.11`, APK
140 MB / 146,181,712 bytes):
- `android_python_run`: `importlib.metadata.version('pip')` → 26.3.1, `setuptools` → 84.2.1,
  `ensurepip.version()` → 26.3.1.
- `android_python_pip --version` → stdout `pip 26.3.1 from .../chaquopy/AssetFinder/requirements/pip
  (python 3.14)`; `android_python_pip install six` → installed to `.pydeps`; `python_run` imported
  `six 1.17.0` from `workspace/.pydeps/six.py`.
- `android_c_run` with `#include <stdio.h> … printf("C=%d\n", 40+2)` → stdout `C=42`, exit 0.
- Shell with model: `tcc -run t.c` → `T=42`; `tcc -o t t.c` linked without compiler errors, but
  `./t` → `/system/bin/sh: ./t: Permission denied` (Android W^X; expected).
- Earlier `.10` checks (Python 3.14.8 + QuickJS 0.18.0 + qjs in PATH) still pass.

## Verified scripting runtimes on phone (`.10`, Realme GT Neo 6)

Installed in place with `adb install -r` (data/sessions preserved, version `0.9.11-local.10`, APK
133 MB):
- Chat prompt calling `android_python_run` with `import sys; print(sys.version); print(6*7)` and
  `android_js_run` with `print(21+21)` → model reported Python 3.14.8 / 42 and JS / 42; UI shows
  “Использовано: Android python run, Android js run”.
- Prompt calling `android_runtimes_status` + shell `qjs -e 'print(21+21)'` → status showed
  “Python — CPython через Chaquopy (in-process JNI)” and “qjs — доступен: версия 0.18.0, в PATH”;
  shell output 42 (CLI runtime truly executed through the PATH symlink).
- `.10` details: Chaquopy 17.2.0, Python 3.14.8; QuickJS-NG 0.18.0 from Termux bionic deb;
  `abiFilters = arm64-v8a` dropped ~15 MB of unused ABI jingle libs while Python+QuickJS added
  ~13.5 MB compressed, net APK 135 → 133 MB.

## Verified on phone (`.9`, Realme GT Neo 6)

Installed in place with `adb install -r` (data/sessions preserved, package 0.9.11-local.9):
- Chat prompt “Call the android_device_info tool…” → OpenCode invoked `Android device info`, reply:
  “Модель телефона: RMX3852 (realme), Android 17, заряд батареи: 89%.”
- Chat prompt “Call android_permissions_status…” → invoked tool and listed granted
  POST_NOTIFICATIONS/CAMERA, missing READ_CONTACTS/READ_SMS/SEND_SMS/READ_CALENDAR/location, and
  accessibility/notification-listener disabled — confirming tool discovery and JSON results.
- Other permission-gated tools were not exercised against user's private data; code paths compile
  and return permission/open-settings guidance.

## Not implemented (deliberately / future)

- KDE Connect integration — excluded by user request ("кроме kde").
- Screen capture / MediaProjection recording (needs per-session consent Activity + mediaProjection
  FGS type) — not yet.
- Camera photo/audio recording, shared-storage file manager (scoped storage/SAF), telephony calls,
  Bluetooth/NFC toggles, app force-stop/uninstall — not yet.
- Runtime permission UI inside the app: currently use system app settings or adb `pm grant`.
- If visuals needed, add per-tool progress/struct content; current results are text/JSON MCP content.

## Adding a new tool

1. Add a `ToolDefinition("<name>", "<desc>", schema { … }) { context, args -> … }` entry in
   `AndroidTools.definitions` (MCP name **without** `android_`; namespace adds it).
2. Implement handler in `AndroidTools`; return a string (JSON/text) or throw `ToolException`.
3. Add manifest permission/service/query if needed; handle runtime permission via
   `requirePermission(context, Manifest.permission.X, "X")`.
4. Tools are discovered dynamically via MCP `tools/list`; no config changes needed. Rebuild release,
   `adb install -r`, and test via a chat prompt (free model tool calling works).
5. Update `docs/local/TOOLS_EXTENSIONS.md`, `CHANGELOG.md`, README translations/current build & SHA.
