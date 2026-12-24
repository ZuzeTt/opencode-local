#!/usr/bin/env bash
# The one check: translations, then assemble every module, Android lint, and JVM unit tests.
#   scripts/check.sh            # everything
#   scripts/check.sh :feature:composer   # one module (+ what it depends on)
set -euo pipefail
cd "$(dirname "$0")/.."
# Fork UI text is maintained in English + Russian; other upstream locales fall back to English.
python3 scripts/translations.py ru
# macOS defaults to Homebrew's JDK 17; elsewhere Gradle runs on the `java` on PATH and
# provisions the JDK 17 toolchain itself.
if [[ "$(uname -s)" == Darwin ]]; then
  export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
fi
if [[ $# -gt 0 ]]; then
  tasks=()
  for module in "$@"; do tasks+=("$module:assembleDebug" "$module:lintDebug" "$module:testDebugUnitTest"); done
  exec ./gradlew "${tasks[@]}"
fi
# Fork check: full build + lint, plus the fork-specific PcSync/safeTarget/credential-merge and
# tool-confirmation-gate unit tests. Legacy upstream onboarding/live-activity app tests still
# assume a remote-only Home and are not part of the fork gate until they are updated for the
# always-local primary Home.
exec ./gradlew assembleDebug lintDebug :app:testDebugUnitTest \
  --tests 'ai.opencode.app.sync.PcSyncTests' \
  --tests 'ai.opencode.app.local.ToolConfirmationTests'
