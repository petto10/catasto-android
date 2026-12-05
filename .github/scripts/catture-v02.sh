#!/usr/bin/env bash
set -euo pipefail

output=build/survey-captures
mkdir -p "$output"
adb shell settings put global hide_error_dialogs 1
adb shell wm dismiss-keyguard
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r -e surveyEvidence true \
    -e class it.catastoitalia.app.release.SurveyEvidenceTest \
    it.catastoitalia.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$output/verifica.txt"
grep -Eq '^OK \(1 test\)' "$output/verifica.txt"
for name in sopralluogo-bizzarone sopralluogo-conferma-foto sopralluogo-opzioni-pdf; do
    adb exec-out run-as it.catastoitalia.app cat "files/evidence/$name.png" > "$output/$name.png"
    test -s "$output/$name.png"
done
