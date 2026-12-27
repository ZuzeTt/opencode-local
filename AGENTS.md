# OpenCode Local — contributor notes

This repository is the **OpenCode Local** Android fork of
[OpenCode Mobile](https://github.com/anomalyco/opencode-mobile). It runs an on-device OpenCode
server, exposes Android tools to the agent, and supports optional one-way PC → phone sync.

Read these before changing code or releasing:

- [docs/README.md](docs/README.md) — documentation index and current release
- [docs/MAINTAINERS.md](docs/MAINTAINERS.md) — invariants, release checklist, what lives where
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — server lifecycle, services, loaders, state machine
- [docs/BUILDING.md](docs/BUILDING.md) — build, signing, checks and device testing
- [docs/TOOLS_AND_TOOLCHAINS.md](docs/TOOLS_AND_TOOLCHAINS.md) — MCP bridge, runtimes and packs
- [docs/PC_SYNC.md](docs/PC_SYNC.md) — sync engine, pruning and limits
- [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) — known problems and fixes
- [docs/CHANGELOG.md](docs/CHANGELOG.md) and [docs/VERIFICATION.md](docs/VERIFICATION.md) — history

## Fork-specific rules

1. **Package id:** release `ai.opencode.mobilecode.local`, debug `ai.opencode.mobilecode.local.debug`.
   Never change it; it must install separately from the official `ai.opencode.mobilecode` app.
2. **Local server is always the primary Home.** A paired PC is only a secondary sync source.
   Pairing a PC must never switch the active server away from the phone.
3. **Preserve phone data:** update only with `adb install -r` using the same release signing key.
   Never uninstall, clear app data or `pm clear` unless explicitly requested.
4. **Release signing:** `keystore/` is gitignored and holds `release.p12`, `rotation.lin`,
   `release.properties` and the legacy debug keystore. Back it up; there is no debug-key fallback
   for releases. `scripts/sign-release.sh` signs with v3 + rotation lineage.
5. **Large files stay out of git:** `android/app/src/main/jniLibs/`, APKs, toolchain archives and
   `keystore/` are gitignored. Build natives with `scripts/fetch-native.sh`; publish APKs as GitHub
   Release assets.
6. **Respect Android W^X:** do not execute app-private or memfd code via `execve` or add direct
   exec of downloaded toolchain binaries. Use the in-memory loaders, `oc-run` and `oc-runner`.
7. **Confirmation gate:** exactly `sms_send`, `ui_tap`, `ui_swipe` and `ui_type` require
   confirmation by default. Do not bypass the gate; update `ToolConfirmation.DANGEROUS_TOOLS` and
   tests deliberately for any new dangerous tool.
8. **Keep PC sync fast:** never query `/api/skill?location=...` for arbitrary PC projects, never
   download files over 1 MiB, keep pruning and parallel I/O. See [docs/PC_SYNC.md](docs/PC_SYNC.md).
9. **UI languages:** English and Russian only. Update both `values/strings.xml` and
   `values-ru/strings.xml`; `android/scripts/check.sh` runs `scripts/translations.py ru`.
10. **Build and checks:** JDK 21 toolchain, Android SDK 37, NDK r28c and the host tools listed in
    [docs/BUILDING.md](docs/BUILDING.md). There are no GitHub Actions workflows; run
    `android/scripts/check.sh` locally before committing.
11. **Docs:** keep the root READMEs, `docs/CHANGELOG.md` and `docs/VERIFICATION.md` in sync with
    releases. Put details in the relevant guide instead of growing the landing README.
