#!/usr/bin/env bash
set -euo pipefail

artifacts="${1:?Indicare la directory degli APK firmati di prova}"
report=build/upgrade-evidence
mkdir -p "$report"
trap 'adb logcat -d -t 3000 > "$report/logcat.txt" || true' EXIT
adb shell settings put global hide_error_dialogs 1
adb shell wm dismiss-keyguard
adb install "$artifacts/baseline.apk"
adb install -t "$artifacts/baseline-instrumentation.apk"
runner=it.catastoitalia.app.test/androidx.test.runner.AndroidJUnitRunner
check=it.catastoitalia.app.release.SignedUpgradeTest
adb shell am instrument -w -r -e class it.catastoitalia.app.release.PublishedBetaPreparationTest \
    -e upgradePhase prepare -e candidateRelease "$(base64 -w0 "$artifacts/candidate-release.json")" "$runner" | tee "$report/baseline.txt"
grep -Eq '^OK \(1 test\)' "$report/baseline.txt"

adb shell svc wifi disable
adb shell svc data disable
adb shell cmd connectivity airplane-mode enable
adb install -r "$artifacts/candidate.apk"
adb install -r -t "$artifacts/candidate-instrumentation.apk"
adb shell am instrument -w -r -e class "$check" -e upgradePhase verify "$runner" | tee "$report/update.txt"
grep -Eq '^OK \(1 test\)' "$report/update.txt"

adb shell am force-stop it.catastoitalia.app
adb shell am instrument -w -r -e class "$check" -e upgradePhase restart "$runner" | tee "$report/restart.txt"
grep -Eq '^OK \(1 test\)' "$report/restart.txt"
