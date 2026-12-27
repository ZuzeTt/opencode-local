# OpenCode Local — Android app

Android application module for **OpenCode Local**, a standalone fork of
[OpenCode Mobile](https://github.com/anomalyco/opencode-mobile). It is written in Kotlin with
Jetpack Compose and Material 3 Expressive and runs the OpenCode server on the phone itself.

This directory contains the Gradle project (`:app`, `:core`, `:server`, `:feature:*`, `:devtools`).
Fork-specific behaviour — on-device server, Android MCP bridge, Python/QuickJS/TinyCC runtimes,
downloadable toolchain packs and PC sync — is documented from the [root README](../README.md) and
[docs/README.md](../docs/README.md).

## Build

Prerequisites and full instructions are in [docs/BUILDING.md](../docs/BUILDING.md): JDK 21,
Android SDK platform 37.1 / build-tools 37.0.0, NDK r28c and host build tools. Native payloads are
gitignored and must be built once with `scripts/fetch-native.sh` from the repository root.

```sh
# from android/
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=<version> OC_VERSION_CODE=<code> ./gradlew :app:assembleRelease -x lint
../scripts/sign-release.sh
```

Run the fork checks with `scripts/check.sh` from this directory (or `android/scripts/check.sh` from
the repository root).

## Package ids

- Release: `ai.opencode.mobilecode.local`
- Debug: `ai.opencode.mobilecode.local.debug` (test-only; uninstall after testing)

Both are separate from the official `ai.opencode.mobilecode` app.

## Contributor notes

Agent and contributor rules for the Android codebase are in [AGENTS.md](AGENTS.md); fork-wide
rules and release details are in [AGENTS.md](../AGENTS.md) and
[docs/MAINTAINERS.md](../docs/MAINTAINERS.md).

## License

MIT — see [LICENSE](../LICENSE).
