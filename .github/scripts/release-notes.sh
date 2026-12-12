#!/usr/bin/env bash
set -euo pipefail

version="${1:?Indicare la versione da pubblicare}"
version_code="${2:?Indicare il versionCode dell’APK}"
notes="${3:?Indicare il file delle note di pubblicazione}"

[[ "$version_code" =~ ^[1-9][0-9]*$ ]]
awk -v heading="## $version" '$0 == heading { section=1; next } section && /^## / { exit } section' CHANGELOG.md > "$notes"
grep -q '[^[:space:]]' "$notes"
printf '\n<!-- catasto-version-code: %s -->\n' "$version_code" >> "$notes"
