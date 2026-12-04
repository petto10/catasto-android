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
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r \
    -e liveRelease "${CATASTO_RUN_LIVE_RELEASE:-true}" \
    -e testRoad "${CATASTO_TEST_ROAD:-false}" \
    it.catastoitalia.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/app-instrumentation.txt"
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$report/app-instrumentation.txt"

if [[ "${CATASTO_RUN_LIVE_RELEASE:-true}" == true ]]; then
    for code in A898 F205; do
        adb exec-out run-as it.catastoitalia.app cat "files/evidence/$code-mappa.png" > "$report/$code-mappa.png"
        test -s "$report/$code-mappa.png"
    done
fi
