#!/usr/bin/env bash
set -euo pipefail

input="${1:?Indicare l’APK da firmare}"
output="${2:?Indicare l’APK firmato}"
: "${CATASTO_RELEASE_KEYSTORE:?Keystore assente}"
: "${CATASTO_RELEASE_KEY_ALIAS:?Alias di firma assente}"
: "${CATASTO_RELEASE_STORE_PASSWORD:?Password del keystore assente}"
: "${CATASTO_RELEASE_KEY_PASSWORD:?Password della chiave assente}"
: "${CATASTO_RELEASE_CERT_SHA256:?Impronta del certificato assente}"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Android SDK assente}}"
tools="$sdk/build-tools/36.0.0"
expected="${CATASTO_RELEASE_CERT_SHA256,,}"
if [[ ! "$expected" =~ ^[0-9a-f]{64}$ ]]; then
    echo 'L’impronta del certificato deve contenere 64 caratteri esadecimali.' >&2
    exit 1
fi

umask 077
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/catasto-apk.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
"$tools/zipalign" -f -P 16 4 "$input" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$CATASTO_RELEASE_KEYSTORE" --ks-key-alias "$CATASTO_RELEASE_KEY_ALIAS" \
    --ks-pass env:CATASTO_RELEASE_STORE_PASSWORD --key-pass env:CATASTO_RELEASE_KEY_PASSWORD \
    --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
"$tools/zipalign" -c -P 16 4 "$work/signed.apk"
certificates=$("$tools/apksigner" verify --verbose --print-certs "$work/signed.apk")
actual=$(awk -F ': ' '/^Signer #[0-9]+ certificate SHA-256 digest:/ { print tolower($2) }' <<< "$certificates")
if [[ "$actual" != "$expected" ]]; then
    echo 'La firma dell’APK non corrisponde al certificato previsto.' >&2
    exit 1
fi

mkdir -p "$(dirname "$output")"
mv -- "$work/signed.apk" "$output"
printf 'Certificato SHA-256 %s\n' "$actual"
