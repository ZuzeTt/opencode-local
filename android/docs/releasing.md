# Releasing OpenCode Local

OpenCode Local is released from this fork as a GitHub Release APK. It does **not** use Google Play
or GitHub Actions: all builds, signing and publishing are done locally.

## Version scheme

- `versionName` = `<upstream-base>-local.<N>`, for example `0.9.15-local.10`. The local counter
  resets when the upstream base version changes.
- `versionCode` is globally monotonic across all releases, even across the name reset
  (`0.9.11-local.25` = 25, `0.9.15-local.1` = 26, `0.9.15-local.10` = 35). Increment it for every
  release.

Pass both through the environment when building:

```sh
cd android
OC_VERSION_NAME=0.9.15-local.10 OC_VERSION_CODE=35 \
  ./gradlew :app:assembleRelease --console=plain -x lint
```

## Signing

Releases since `0.9.11-local.17` are signed with the dedicated release key and v3
proof-of-rotation lineage in the gitignored `keystore/` directory. After building, run:

```sh
cd ..
scripts/sign-release.sh
```

The script signs `android/app/build/outputs/apk/release/app-release.apk` in place (v3 only, with
`--lineage keystore/rotation.lin --rotation-min-sdk-version 33` when present) and verifies it with
`apksigner`. If `keystore/release.properties` is missing, the Gradle release APK is unsigned and
`sign-release.sh` refuses to run; there is no debug-key fallback.

Back up `keystore/` (keystore, passwords, lineage and legacy debug keystore). Losing it prevents
in-place updates of installed releases.

## Publishing and verification

1. Run `android/scripts/check.sh`.
2. Build and sign the APK; verify `apksigner verify --print-certs` and copy the result to
   `OpenCode-Local-<version>-arm64.apk` at the repository root (gitignored).
3. Compute its size and SHA-256.
4. Install on a device with `adb install -r` and confirm version/versionCode, preserved
   `firstInstallTime`/data and local server startup.
5. Update `README.md`, `README.ru.md`, `docs/CHANGELOG.md` and `docs/VERIFICATION.md`; commit.
6. Push `main`, tag `v<version>` and publish the GitHub Release with the APK attached:

   ```sh
   gh release create v<version> OpenCode-Local-<version>-arm64.apk \
     --repo ZuzeTt/opencode-local --title "OpenCode Local <version> (arm64)" \
     --notes-file <notes.md> --target main
   ```

There are no `.github/workflows` files in this fork; releases and checks are manual. Do not commit
APKs, native payloads or signing keys to git. Full details and the testing checklist are in
[docs/BUILDING.md](../../docs/BUILDING.md).
