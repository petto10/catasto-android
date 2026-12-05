#!/usr/bin/env bash
set -euo pipefail

artifacts="${1:?Indicare la directory degli APK firmati di prova}"
report=build/upgrade-evidence
mkdir -p "$report"
trap 'adb logcat -d -t 3000 > "$report/logcat.txt" || true' EXIT
adb shell settings put global hide_error_dialogs 1
adb shell wm dismiss-keyguard
adb install "$artifacts/baseline.apk"
adb install -t "$artifacts/instrumentation.apk"
runner=it.catastoitalia.app.test/androidx.test.runner.AndroidJUnitRunner
probe='it.catastoitalia.app.release.MapStyleInvalidationTest#replacingStyleInvalidatesPreviousStyle'
adb shell am instrument -w -r -e class "$probe" -e staleStyleBaseline true "$runner" | tee "$report/stile-v020.txt"
grep -Eq '^OK \(1 test\)' "$report/stile-v020.txt"
adb logcat -d -s 'CatastoStyleProbe:I' '*:S' > "$report/invalidazione-maplibre.txt"
grep -Fq 'MapLibre rejected a reference to the invalidated style' "$report/invalidazione-maplibre.txt"
check=it.catastoitalia.app.release.SignedUpgradeTest
adb shell am instrument -w -r -e class "$check" -e upgradePhase prepare "$runner" | tee "$report/baseline.txt"
grep -Eq '^OK \(1 test\)' "$report/baseline.txt"

adb shell svc wifi disable
adb shell svc data disable
adb shell cmd connectivity airplane-mode enable
adb install -r "$artifacts/candidate.apk"
adb shell am instrument -w -r -e class "$check" -e upgradePhase verify "$runner" | tee "$report/update.txt"
grep -Eq '^OK \(1 test\)' "$report/update.txt"
