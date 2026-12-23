# Agent tools in OpenCode Local — current and how to add more

## Already available inside the phone app

On-device OpenCode 2.6.7 server gives the agent:

- `bash` — runs Android `/system/bin/sh` (toybox commands: ls, cat, grep, sed, find, etc.) inside
  the app sandbox / private workspace. Verified on phone (`echo local-ok > note.txt`, `cat`).
- File tools (`read`, `write`, `edit`, `apply_patch`-style) on the private workspace.
- `grep` / `glob` using bundled Android ripgrep (`librg.so` + `libpcre2-8.so`); verified.
- Web search/fetch via OpenCode providers (configured by PC config/API keys or free defaults).
- Skills (`.config/opencode/skills/...`), agents/commands, subagents, MCP client.
- Terminal/shell tools are limited by Android sandbox: no root, no Termux, no `npx`/`python` by
  default.

Workspace: `files/local-opencode/workspace` (private app storage). Shared phone storage is not
currently exposed to the agent.

## Ways to add custom tools

### 1. OpenCode plugin/tool files (JS/TS) — quickest for logic/HTTP
OpenCode supports plugins/tools in config (`.config/opencode/tool/*.ts|js` or plugin directories).
The bundled server has a Bun/JS host (bionic build includes TS/script plugin support; verify per
binary build). Files are just copied by PC sync under config dir. Good for: HTTP integrations,
file/data utilities, calling a local Android bridge. Limited: JS inside Bun cannot call Android
Java APIs directly (no JNI bridge to app process), only files/network/processes allowed in app
sandbox.

### 2. Local MCP server in Kotlin inside the app (recommended for Android tools)
Add an in-app loopback MCP endpoint (Streamable HTTP/SSE) in the app process, bound to
`127.0.0.1:<port>`, protected by a random per-install bearer token. Generate/merge into the local
OpenCode config (`~/.config/opencode/opencode.json` under local HOME) an `mcp` entry pointing to
it. OpenCode server already speaks MCP (its `/api/mcp` and config support remote/streamable HTTP
MCP servers). This avoids needing Node or native binaries for tools and keeps tool code in Kotlin
with access to Android APIs and permissions.

Rough implementation sketch:
- Add `local/AndroidMcpServer.kt` using a tiny HTTP server (Ktor/OkHttp/NanoHTTPD or raw
  `ServerSocket`) exposing `POST /mcp` JSON-RPC (`initialize`, `tools/list`, `tools/call`), SSE if
  required by OpenCode's remote MCP client. Bind loopback only, random token in app prefs.
- Register in `LocalServerRuntime` startup: after server ready, write/merge config
  `mcp.android-local = { type: "remote", url: "http://127.0.0.1:<port>/mcp", headers: { Authorization: "Bearer ..." } }`
  (check current OpenCode v2 remote MCP config shape in docs/API before coding).
- Or expose plain HTTP endpoints and wrap them with 1–2 simple JS tool files; MCP is cleaner for
  dynamic tool schemas and permissions.

Candidate tools (each needs Android permission + UI consent where applicable):
- clipboard read/write; notifications list/post; battery/network/device info; volume/media control;
- open URL / launch app / share Intent / add calendar event; read contacts/SMS (runtime perms);
- workspace/shared files via SAF/MediaStore; take photo (CameraX), screenshot/record
  (MediaProjection, foreground service with explicit user confirmation);
- UI automation via AccessibilityService (tap/swipe/type/read screen) — powerful but needs user to
  enable accessibility service in system settings;
- location (foreground/background permission), sensors, torch, vibration;
- call/answer via Telecom (hard, permissions), KDE Connect integration? (no public API; skip).

Android constraints: `MediaProjection` and Accessibility require explicit user action; background
execution subject to Doze/foreground service; scoped storage for shared files; no root; SELinux
blocks executing downloaded binaries (use jniLibs `lib*.so` or Kotlin/JS).

### 3. Native arm64 binaries as `lib*.so`
If a CLI tool has an Android/bionic arm64 build (like Termux ripgrep), bundle as
`jniLibs/arm64-v8a/lib<name>.so`, set executable bit at runtime (packaged libs are executable), add
its directory to `PATH` / reference absolute path via tool wrapper. Size matters: APK >135 MB
already due to opencode server.

### 4. PC-side tools via MCP
MCP servers configured in PC `opencode.json` get copied by sync as text; remote HTTP/SSE MCP
servers work from phone directly (network permitting). Local stdio MCP servers with `npx`/Python
won't run on phone unless ported/bundled.

## Current status

No Android-specific MCP bridge has been implemented yet. The next feature step agreed in chat:
implement a Kotlin MCP/HTTP bridge in the fork for phone tools, starting with a small set (e.g.
clipboard, notifications, open URL/app, device info, files) plus permission handling.
