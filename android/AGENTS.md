# Android codebase notes

Rules for working on the Android app in this fork. Fork-wide invariants, build commands and release
policy live in the [root AGENTS.md](../AGENTS.md) and [docs/MAINTAINERS.md](../docs/MAINTAINERS.md).

## Scope and modules

OpenCode Local is Android-only. The UI is Kotlin + Jetpack Compose + Material 3 Expressive; the
fork adds an on-device OpenCode server, Android MCP tools, scripting runtimes, downloadable
toolchain packs and optional PC sync. Upstream parity notes remain in `android/docs/parity/` for
historical reference; the iOS app is not part of this fork.

| Module | Responsibility |
| --- | --- |
| `:app` | Application, `MainActivity`, `AppFeature`, `AppView`, connection screen, local server/service wiring. |
| `:core` | Store, dependencies, shared keys, `AppLog`, haptics, design system, motion. |
| `:server` | Server API client, transport, retry, SSE, server models. |
| `:feature:media` | Image/media viewing, in-app browser. |
| `:feature:voice` | Voice calls/audio. |
| `:feature:system` | Share, widgets, notifications. |
| `:feature:transcript` | Transcript rendering. |
| `:feature:composer` | Message composer and attachments. |
| `:feature:settings` | Settings, onboarding, phone tools, compilers, updates. |
| `:feature:session` | Session screen and pages. |
| `:feature:drawer` | Home/drawer, Catch Up. |
| `:devtools` | Android developer/diagnostics tools. |

Keep the module graph acyclic: put shared types in the lowest module that needs them (usually
`:core` or `:server`). Do not change `settings.gradle.kts` casually.

## Architecture rules

- **Store (`ai.opencode.core.store`)** is a TCA-style reducer store: immutable state data classes,
  sealed actions, `Reducer<S, A>.reduce(state, action) → Reduced(state, effect)`, effects
  (`Effect.run/send/merge/concatenate`, `.cancellable`, `.debounce`), scopes, `ifLet`, `forEach`
  and `TestStore`. Do not call `reduce` recursively; use private helpers returning `Reduced`.
  Durable state, navigation and cancellable I/O belong in reducers.
- **Plain objects** (not reducers) own per-frame motion, audio meters, scroll physics and byte
  batching; they send coarse semantic events or bounded batches to reducers.
- **Dependencies (`ai.opencode.core.dependencies`)**: services are clients with a
  `companion object Key : DependencyKey<T>` (`liveValue`, inert `testValue`), read with
  `dependency(Key)` / `by Dependency(Key)` and overridden in tests with `withDependencies {}` or
  `TestStore(...) { this[Key] = ... }`. Avoid business singletons; resolve hot-loop clients once.
  Time/IDs come from `Clock`/`DateClient`/`UuidClient`; Android `Context` from `AppContext`.
- **Shared keys (`ai.opencode.core.sharing`)**: `shared(SharedKeys.x)` exposes `Shared<T>`
  (`.value`, `.flow`, `.set`, `.update`). Mutate only from reducers and only when the value changes;
  secrets use the keychain-backed key type.
- **Server**: every request goes through `OpenCodeClient` + `NetworkRetry`. REST snapshots are
  authoritative; SSE invalidates/projects. Reuse `OpenCodeServer.endpoint()` and `authorize()` for
  local and PC HTTP calls (they percent-encode query names/values and add auth headers).
- **No side effects in composables**: clipboard, URL opening, file I/O and network go through
  actions/dependencies. Composables receive immutable values and action lambdas; list rows do not
  hold stores.
- **Local-first Home:** the on-device server is always the primary Home; PC pairing is intercepted
  and saved as a sync source only. Never change this in `AppFeature*` without updating
  [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md) and tests.
- **Background lifecycle:** `OpenCodeApplication` stops the local server and foreground service
  after a 30 s idle grace period in the background only when no session, pip job, toolchain
  install or PC sync is active. Keep the busy guards intact when adding background jobs.
- **Confirmation gate:** dangerous phone tools (`sms_send`, `ui_tap`, `ui_swipe`, `ui_type`) must
  pass through `ToolConfirmation`; do not bypass it.

## UI and logging

- Use the design tokens in `:core` (`OpenCodeRadius`, `OpenCodeShape`, `BrandPalette`,
  `OpenCodeSurfaces`, `OpenCodeIcons`) rather than raw Material colors/capsules. Keep Android-native
  behaviour: system/predictive back, sheets, IME, TalkBack semantics, ≥48 dp touch targets and font
  scaling. No glass/blur imitation, web-view app shell, React Native/Flutter/KMP UI.
- Log only through `AppLog` (`send`, `network`, `stream`, `voice`, `app`, `perf`). Log IDs, counts,
  lengths, statuses and timings — never tokens, credentials, server addresses, pairing codes,
  message text or file contents. Do not call `android.util.Log` directly.
- UI text lives in string resources, maintained in English and Russian (`values/` and
  `values-ru/`). See [docs/translating.md](docs/translating.md).

## Build, check and test

- Run `android/scripts/check.sh` (or `scripts/check.sh` from `android/`): it checks Russian
  translations, assembles, runs Android lint and the fork unit tests (`PcSyncTests`,
  `ToolConfirmationTests`). Legacy upstream onboarding/live-activity tests still assume a
  remote-only Home and are excluded from the fork gate; do not break the fork tests.
- Build with a JDK 21 toolchain, Android SDK 37 and the host tools in
  [docs/BUILDING.md](../docs/BUILDING.md). Native payloads are built by `scripts/fetch-native.sh`
  and are gitignored. There are no GitHub Actions workflows; run checks locally before committing.
- New behaviour should come with focused JVM unit tests where possible (especially sync helpers,
  path safety, credential planning and confirmation-gate logic) and be verified on a device for
  UI/permission flows. Never test destructive flows against real user data; keep `adb install -r`
  data-preservation checks in mind.
- Use `AppLog`/unit tests rather than leaving debug logging or temporary `isDebuggable = true`
  changes in release builds.
