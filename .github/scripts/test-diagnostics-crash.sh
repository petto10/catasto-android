#!/usr/bin/env bash
set -euo pipefail

reports=${1:?Indicare la directory degli artefatti}
package=it.catastoitalia.app
activity="$package/.MainActivity"
mkdir -p "$reports"

app_pid() {
    adb shell pidof "$package" | tr -d '\r' || true
}

last_java_crash() {
    adb shell run-as "$package" cat no_backup/diagnostics/events.txt 2>/dev/null \
        | tr -d '\r' | awk -F '\t' '$2 == "JAVA_CRASH" { line=$0 } END { if (line) print line }' || true
}

wait_for_pid() {
    local pid
    for _ in {1..15}; do
        pid=$(app_pid)
        if [[ -n "$pid" ]]; then
            printf '%s\n' "$pid"
            return 0
        fi
        sleep 1
    done
    return 1
}

{
    printf '%s\n' 'Prova controllata di arresto Java con adb shell am crash.'
    previous=$(last_java_crash)
    adb shell am start -W -n "$activity"
    before=$(wait_for_pid)
    adb shell am crash "$package"
    after_crash=
    for _ in {1..20}; do
        after_crash=$(last_java_crash)
        if [[ -n "$after_crash" && "$after_crash" != "$previous" && "$(app_pid)" != "$before" ]]; then
            break
        fi
        sleep 1
    done
    if [[ -z "$after_crash" || "$after_crash" == "$previous" || "$(app_pid)" == "$before" ]]; then
        printf '%s\n' 'Arresto Java o registrazione in memoria persistente non rilevati.' >&2
        exit 1
    fi
    printf '%s\n' 'Evento JAVA_CRASH scritto prima del termine del processo.'
    adb shell am start -W -n "$activity"
    restarted=$(wait_for_pid)
    if [[ "$restarted" == "$before" || "$(last_java_crash)" != "$after_crash" ]]; then
        printf '%s\n' 'Riavvio o conservazione dell’evento non verificati.' >&2
        exit 1
    fi
    printf '%s\n' 'Nuovo processo avviato. Evento conservato.'
} | tee "$reports/diagnostica-crash.txt"
