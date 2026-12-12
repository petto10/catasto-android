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
for name in relazione-bizzarone relazione-bizzarone-milano sopralluogo-tre-mappali; do
    adb exec-out run-as "$report_test" cat "files/evidence/$name.pdf" > "$report/$name.pdf"
    test "$(head -c 5 "$report/$name.pdf")" = '%PDF-'
done
adb exec-out run-as "$report_test" cat files/evidence/sopralluogo-tre-mappali.docx > "$report/sopralluogo-tre-mappali.docx"
unzip -tq "$report/sopralluogo-tre-mappali.docx"

adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
app_status=0
adb shell am instrument -w -r \
    -e liveRelease "${CATASTO_RUN_LIVE_RELEASE:-true}" \
    -e testRoad "${CATASTO_TEST_ROAD:-false}" \
    -e testAgea "${CATASTO_TEST_AGEA:-false}" \
    -e surveyEvidence "${CATASTO_TEST_SURVEY:-true}" \
    it.catastoitalia.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/app-instrumentation.txt" || app_status=1
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$report/app-instrumentation.txt" || app_status=1

collect_capture() {
    local name="$1" capture="$report/$1.png"
    if ! adb exec-out run-as it.catastoitalia.app cat "files/evidence/$name.png" > "$capture" ||
        [[ "$(od -An -tx1 -N8 "$capture" | tr -d ' \n')" != 89504e470d0a1a0a ]]; then
        rm -f "$capture"
        app_status=1
    fi
}

if [[ "${CATASTO_TEST_AGEA:-false}" == true ]]; then
    collect_capture A898-ortofoto-agea
fi

if [[ "${CATASTO_RUN_LIVE_RELEASE:-true}" == true ]]; then
    for code in A898 F205; do
        collect_capture "$code-mappa"
    done
fi

if [[ "${CATASTO_TEST_SURVEY:-true}" == true ]]; then
    for name in sopralluogo-conferma-foto sopralluogo-opzioni-pdf sopralluogo-verifica-gps sopralluogo-bizzarone sopralluogo-archivio-zip beta-impostazioni sopralluogo-attivo; do
        collect_capture "$name"
    done
    for name in relazione-rilievo-gps relazione-rilievo-manuale; do
        if ! adb exec-out run-as it.catastoitalia.app cat "files/evidence/$name.pdf" > "$report/$name.pdf" ||
            [[ "$(head -c 5 "$report/$name.pdf")" != '%PDF-' ]]; then
            rm -f "$report/$name.pdf"
            app_status=1
        fi
    done
    docx=relazione-rilievo-gps.docx
    if ! adb exec-out run-as it.catastoitalia.app cat "files/evidence/$docx" > "$report/$docx" ||
        ! unzip -tq "$report/$docx" > /dev/null; then
        rm -f "$report/$docx"
        app_status=1
    fi
fi

collect_capture diagnostica-chiaro
collect_capture diagnostica-scuro
bash .github/scripts/test-diagnostics-crash.sh "$report" || app_status=1
exit "$app_status"
