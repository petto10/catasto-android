#!/usr/bin/env bash
set -euo pipefail

fixtures="${1:?Indicare la directory dei pacchetti reali verificati}"
report=build/emulator-evidence
mkdir -p "$report"
trap 'adb logcat -d -t 3000 > "$report/logcat.txt" || true' EXIT

# Keep Android system ANR dialogs out of app window captures on the test device.
adb shell settings put global hide_error_dialogs 1
adb shell wm dismiss-keyguard

cadastre_test=it.catastoitalia.cadastre.test
adb install -r -t cadastre/build/outputs/apk/androidTest/debug/cadastre-debug-androidTest.apk
adb shell run-as "$cadastre_test" mkdir -p files
adb shell -T run-as "$cadastre_test" sh -c '"cat > files/A898.gpkg"' < "$fixtures/A898/catasto.gpkg"
adb shell -T run-as "$cadastre_test" sh -c '"cat > files/F205.gpkg"' < "$fixtures/F205/catasto.gpkg"
adb shell -T run-as "$cadastre_test" sh -c '"cat > files/comuni-lombardia.sqlite"' < "$fixtures/catalogo/comuni-lombardia.sqlite"

./gradlew --no-daemon :cadastre:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.bizzaronePath=A898.gpkg \
    -Pandroid.testInstrumentationRunnerArguments.milanoPath=F205.gpkg \
    -Pandroid.testInstrumentationRunnerArguments.catalogPath=comuni-lombardia.sqlite \
    -Pandroid.testInstrumentationRunnerArguments.requireFixtures=true

for module in survey photo; do
    adb install -r -t "$module/build/outputs/apk/androidTest/debug/$module-debug-androidTest.apk"
    adb shell am instrument -w -r "it.catastoitalia.$module.test/androidx.test.runner.AndroidJUnitRunner" | \
        tee "$report/$module-instrumentation.txt"
    grep -Eq '^OK \([1-9][0-9]* tests?\)' "$report/$module-instrumentation.txt"
done

report_test=it.catastoitalia.report.test
adb install -r -t report/build/outputs/apk/androidTest/debug/report-debug-androidTest.apk
adb shell run-as "$report_test" mkdir -p files
adb shell -T run-as "$report_test" sh -c '"cat > files/A898.gpkg"' < "$fixtures/A898/catasto.gpkg"
adb shell -T run-as "$report_test" sh -c '"cat > files/F205.gpkg"' < "$fixtures/F205/catasto.gpkg"
adb shell am instrument -w -r -e bizzaronePath A898.gpkg -e milanoPath F205.gpkg -e requireFixtures true \
    "$report_test/androidx.test.runner.AndroidJUnitRunner" | tee "$report/report-instrumentation.txt"
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$report/report-instrumentation.txt"
for name in relazione-bizzarone relazione-bizzarone-milano; do
    adb exec-out run-as "$report_test" cat "files/evidence/$name.pdf" > "$report/$name.pdf"
    test "$(head -c 5 "$report/$name.pdf")" = '%PDF-'
done

adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r \
    -e liveRelease "${CATASTO_RUN_LIVE_RELEASE:-true}" \
    -e testRoad "${CATASTO_TEST_ROAD:-false}" \
    -e testAgea "${CATASTO_TEST_AGEA:-false}" \
    -e surveyEvidence "${CATASTO_TEST_SURVEY:-true}" \
    it.catastoitalia.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/app-instrumentation.txt"
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$report/app-instrumentation.txt"

if [[ "${CATASTO_TEST_AGEA:-false}" == true ]]; then
    adb exec-out run-as it.catastoitalia.app cat files/evidence/A898-ortofoto-agea.png > "$report/A898-ortofoto-agea.png"
    test -s "$report/A898-ortofoto-agea.png"
fi

if [[ "${CATASTO_RUN_LIVE_RELEASE:-true}" == true ]]; then
    for code in A898 F205; do
        adb exec-out run-as it.catastoitalia.app cat "files/evidence/$code-mappa.png" > "$report/$code-mappa.png"
        test -s "$report/$code-mappa.png"
    done
fi

if [[ "${CATASTO_TEST_SURVEY:-true}" == true ]]; then
    for name in sopralluogo-conferma-foto sopralluogo-opzioni-pdf sopralluogo-bizzarone; do
        adb exec-out run-as it.catastoitalia.app cat "files/evidence/$name.png" > "$report/$name.png"
        test -s "$report/$name.png"
    done
fi

for theme in chiaro scuro; do
    name="diagnostica-$theme"
    adb exec-out run-as it.catastoitalia.app cat "files/evidence/$name.png" > "$report/$name.png"
    test -s "$report/$name.png"
done
bash .github/scripts/test-diagnostics-crash.sh "$report"
