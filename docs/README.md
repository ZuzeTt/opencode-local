# OpenCode Local documentation

This directory contains the documentation for the OpenCode Local fork of
[OpenCode Mobile](https://github.com/anomalyco/opencode-mobile). The app is published as
**OpenCode Local** with package id `ai.opencode.mobilecode.local`.

Start with the [project README](../README.md) if you only want to install or use the app.

## Guides and references

| Document | What it covers |
| --- | --- |
| [BUILDING.md](BUILDING.md) | Reproducible build, native payloads, signing and key rotation, local checks, in-place installs, test checklist and publishing a release. |
| [ARCHITECTURE.md](ARCHITECTURE.md) | How the server, services, loaders, app state machine, PC pairing and idle shutdown fit together. |
| [TOOLS_AND_TOOLCHAINS.md](TOOLS_AND_TOOLCHAINS.md) | The in-app Android MCP bridge, the 35 phone tools and confirmation gate, scripting runtimes, shell userland and downloadable toolchain packs. |
| [PC_SYNC.md](PC_SYNC.md) | The one-way PC → phone sync engine: endpoints, pruning rules, progress, security and limits. |
| [MAINTAINERS.md](MAINTAINERS.md) | Project status, repository layout, invariants and release rules for maintainers. |
| [TROUBLESHOOTING.md](TROUBLESHOOTING.md) | Symptom → cause → fix notes for real problems encountered while building and testing the fork. |
| [VERIFICATION.md](VERIFICATION.md) | On-device verification log for releases, with build metadata and what was tested. |
| [CHANGELOG.md](CHANGELOG.md) | Full local release history, newest first. |
| [licenses/](licenses/) | Third-party licence texts referenced by [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md). |

## Current state

- **Latest release:** `0.9.15-local.10` (versionCode 35), based on upstream `android/v0.9.15`.
- **APK:** `OpenCode-Local-0.9.15-local.10-arm64.apk`, 114,740,639 bytes, SHA-256
  `24e5768e0699d9076ab759db442c7a23e323b7ed179758d291389124e9a8a848`.
- **Server:** OpenCode 2.6.7, self-built for Android arm64; zstd-compressed payload loaded via the
  file-backed loader with idle executable-page trimming (memfd fallback), lazy per-provider model
  catalog, ~200–215 MB idle PSS on the test phone.

- **Toolchain packs:** published from
  [ZuzeTt/opencode-local-toolchains](https://github.com/ZuzeTt/opencode-local-toolchains); the
  current pack table is in the [project README](../README.md#available-toolchain-packs).
- **Builds and releases:** run locally. GitHub Actions workflows are intentionally not present in
  this fork.

## Documentation conventions

- The root README is maintained in English ([README.md](../README.md)) and Russian
  ([README.ru.md](../README.ru.md)). Other upstream translations were removed because this fork's
  UI and docs are maintained in those two languages.
- Keep release details in [CHANGELOG.md](CHANGELOG.md) and verification evidence in
  [VERIFICATION.md](VERIFICATION.md); the README should stay a concise landing page.
- Update the READMEs, changelog and verification log together whenever a release changes the
  version, APK size/hash or user-visible behaviour.
