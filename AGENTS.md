# OpenCode Local fork — agent notes (READ FIRST)

This repository is the **OpenCode Local** fork: a standalone Android app (`ai.opencode.mobilecode.local`)
with an on-device OpenCode 2.6.7 server plus background PC → phone sync. Read the fork docs before
changing code:

- [`docs/local/README.md`](docs/local/README.md) — index, current state, golden rules
- [`docs/local/ARCHITECTURE.md`](docs/local/ARCHITECTURE.md) — local server, service, state machine, files
- [`docs/local/PC_SYNC.md`](docs/local/PC_SYNC.md) — sync engine, endpoints, pruning, progress, limits
- [`docs/local/BUILD_TEST.md`](docs/local/BUILD_TEST.md) — build commands, install in place, test checklist, GitHub
- [`docs/local/TROUBLESHOOTING.md`](docs/local/TROUBLESHOOTING.md) — issues already solved
- [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md) — agent tools & MCP bridge plan
- [`docs/local/CHANGELOG.md`](docs/local/CHANGELOG.md) — releases `.1`…`.18`

Fork-specific rules (override upstream where they conflict):

1. **Never change package id** `ai.opencode.mobilecode.local`; keep it separate from the official
   `ai.opencode.mobilecode`. Releases are signed with the dedicated release key in gitignored
   `keystore/` plus a v3 rotation lineage from the old debug key (`scripts/sign-release.sh`); back
   up `keystore/` — losing it breaks in-place updates.
2. **Local server is always primary.** A paired PC is only a secondary sync source; pairing over a
   local Home must not switch `savedServer`/Home away from the phone.
3. **Preserve phone data when testing:** update only with `adb install -r` (same signature). Never
   uninstall, `pm clear`, or wipe app data unless the user explicitly asks.
4. **Native libs & APKs are gitignored** (`android/app/src/main/jniLibs/`, `OpenCode-Local-*.apk`):
   fetch natives with `scripts/fetch-native.sh`; publish APKs via GitHub Releases, never commit
   files >100 MB.
5. **Keep PC sync fast:** do not query `/api/skill?location=...` for arbitrary PC projects
   (boots their plugins/MCP servers); prune binary/media dirs (`visuals`, `bin`, …); never download
   files >1 MB (use `getBytesLimited`), keep parallel I/O and progress/timeout.
6. Build with JDK 21+ / Android SDK 37; `build-logic` uses `jvmToolchain(21)`. Root README exists
   only in English and Russian: `README.md` + `README.ru.md`. The iOS app and workflow were removed
   in `.18`; this fork is Android-only.
7. GitHub: push to remote `github` branch `main` (`ZuzeTt/opencode-local`); releases
   `v0.9.11-local.N` carry the APK asset.
8. **Confirmation gate:** dangerous `android_*` tools (`sms_send`, `ui_tap`, `ui_swipe`, `ui_type`)
   require the in-app Allow once / Allow for this session / Deny dialog unless disabled in Settings
   or allowed for the session; never bypass it.
