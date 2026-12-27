# Maintainer notes

This document is the short operational guide for maintaining OpenCode Local. Detailed reference
material lives in the other documents linked from the [documentation index](README.md).

## Project status

- **Release line:** `0.9.15-local.14` (versionCode 39), based on upstream `android/v0.9.15`.
- **Repository:** <https://github.com/ZuzeTt/opencode-local>, default branch `main`.
- **Packages:** release `ai.opencode.mobilecode.local`, debug `ai.opencode.mobilecode.local.debug`
  (test-only; remove after testing). The official `ai.opencode.mobilecode` app is a separate app
  and must not be modified.
- **Toolchain packs:** separate repository
  <https://github.com/ZuzeTt/opencode-local-toolchains>, releases `packs-v1` (legacy zip) and `packs-v2` (`.tar.zst`), manifests `manifest.json` / `manifest-v2.json` on `main`.
- **CI:** no GitHub Actions workflows by decision. Run `android/scripts/check.sh` locally before
  committing; build native payloads and release APKs locally.

## Repository map

| Path | Purpose |
| --- | --- |
| `android/` | Android application (Kotlin, Jetpack Compose, Gradle, embedded Chaquopy Python). |
| `scripts/` | Host-side build scripts for native payloads, loaders, Python headers and APK signing. |
| `docs/` | Fork documentation, verification log, changelog and licences. |
| `packages/`, `relay/`, `upstream/` | Upstream/shared project material retained from the original repository. |
| `keystore/` | Gitignored release signing material — back it up securely. |
| `android/app/src/main/jniLibs/` | Gitignored, generated native payloads (`scripts/fetch-native.sh`). |

## Golden rules

1. **Never change the package id.** Release builds use `ai.opencode.mobilecode.local`; debug builds
   append `.debug`. They must install separately from the official app.
2. **The on-device server is always the primary Home.** A paired PC is only a secondary sync
   source. Pairing a PC while the local Home is active must never switch the active server away
   from the phone.
3. **Preserve phone data.** Update only with `adb install -r` using the same package and release
   signing key. Never uninstall, clear app data or `pm clear` unless explicitly requested.
4. **Never lose the release key.** Releases from `0.9.11-local.17` onward are signed with
   `keystore/release.p12` plus the v3 rotation lineage in `keystore/rotation.lin` and
   `keystore/release.properties` (all gitignored). Losing them prevents in-place updates of
   installed builds. There is no debug-key fallback for releases.
5. **Do not commit large binaries.** Native payloads, APKs, toolchain archives and `keystore/` are
   gitignored. Publish APKs as GitHub Release assets; never push files over GitHub's 100 MB limit.
6. **Respect Android W^X.** Do not make the app execute code from its private storage or directly
   `execve` downloaded toolchain binaries. Bundled payloads use the in-memory loaders; optional
   packs use `libtool_loader.so` and `oc-run` / cargo runners for compiled binaries.
7. **Keep the confirmation gate.** Exactly four MCP tools require confirmation by default:
   `sms_send`, `ui_tap`, `ui_swipe`, `ui_type`. Do not bypass the gate or add dangerous tools to
   `ToolConfirmation.DANGEROUS_TOOLS` without a review and tests.
8. **Keep PC sync fast and safe.** Never query `/api/skill?location=...` for arbitrary PC projects
   (it boots their plugins/MCP servers), never download files over 1 MiB, preserve the pruning rules
   and parallel I/O. Details are in [PC_SYNC.md](PC_SYNC.md).
9. **Maintain UI text in English and Russian.** Add matching entries to `values/strings.xml` and
   `values-ru/strings.xml`; `check.sh` runs `scripts/translations.py ru`. Other locales fall back to
   English.
10. **Documentation stays current.** Update the root READMEs, `docs/CHANGELOG.md` and
    `docs/VERIFICATION.md` when cutting a release, and keep third-party notices in
    `THIRD_PARTY_NOTICES.md` current when bundled components change.

## Release checklist

1. Run the local checks: `android/scripts/check.sh`. Legacy upstream onboarding/live-activity tests
   are excluded from the fork gate; do not silently expand the gate without fixing them.
2. Build native payloads if needed: `scripts/fetch-native.sh`.
3. Choose the version. `local.N` resets when the upstream base version changes, while Android
   `versionCode` stays globally monotonic (see [BUILDING.md](BUILDING.md#versions)).
4. Build and sign the release:
   ```sh
   cd android
   OC_VERSION_NAME=<version> OC_VERSION_CODE=<code> ./gradlew :app:assembleRelease -x lint
   cd .. && scripts/sign-release.sh
   ```
5. Verify the signed APK with `apksigner verify --print-certs`, compute its SHA-256 and copy it to
   `OpenCode-Local-<version>-arm64.apk`.
6. Install in place on a test phone with `adb install -r` and confirm version/versionCode,
   `firstInstallTime` preservation, local chat and background idle shutdown/restart.
7. Update `README.md`, `README.ru.md`, `docs/CHANGELOG.md` and `docs/VERIFICATION.md`.
8. Commit, push `main`, create the tag `v<version>` and publish the GitHub Release with the APK
   asset. Do not publish a release unless it is intended.

For a normal local release, `scripts/release-local.sh <version> <versionCode>` automates steps 1,
4, 5 and 8 (run once with `--no-push` to obtain the size/hash, update the docs, then publish the
same APK with `--apk`). Do not publish a release unless it is intended.

## Adding features

- New Android MCP tools: follow "Adding a new tool" in
  [TOOLS_AND_TOOLCHAINS.md](TOOLS_AND_TOOLCHAINS.md).
- New native binaries or loaders: update `scripts/fetch-native.sh`, packaging rules and
  `THIRD_PARTY_NOTICES.md`; keep the `keepDebugSymbols` list in `android/app/build.gradle.kts` in
  sync.
- New toolchain packs: build/package them in the toolchains repository, upload the zip to
  `packs-v1` (zip) and `packs-v2` (tar.zst), update `manifest.json` / `manifest-v2.json` (version, size, SHA-256, format, commands, `requires`) and test
  install/update/remove through both the Settings UI and the MCP tools.
- New sync sources or fields: keep secrets out of logs and UI, add unit tests in `PcSyncTests`, and
  update [PC_SYNC.md](PC_SYNC.md).
