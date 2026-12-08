#!/usr/bin/env bash
set -euo pipefail

artifacts="${1:?Indicare la directory degli APK di prova}"
baseline_commit=8661fad209a42290c96049375f31ca84b056ad8a
umask 077
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/catasto-upgrade.XXXXXX")
baseline="$work/baseline"
cleanup() {
    if [[ -d "$baseline" ]]; then git worktree remove --force -- "$baseline" || true; fi
    rm -rf -- "$work"
}
trap cleanup EXIT

if ! git cat-file -e "$baseline_commit^{commit}" 2>/dev/null; then
    git fetch --no-tags --depth=1 origin "$baseline_commit"
fi
git worktree add --quiet --detach "$baseline" "$baseline_commit"
# Compile the fixture against the published application, without changing its source.
install -m 600 .github/scripts/fixtures/PublishedAlphaPreparationTest.kt \
    "$baseline/app/src/androidTest/java/it/catastoitalia/app/release/PublishedAlphaPreparationTest.kt"
./gradlew --no-daemon -p "$baseline" :app:assembleRelease :app:assembleDebugAndroidTest
./gradlew --no-daemon :app:assembleRelease :app:assembleDebugAndroidTest

export CATASTO_RELEASE_KEYSTORE="$work/upgrade.jks"
export CATASTO_RELEASE_KEY_ALIAS=upgrade-ci
CATASTO_RELEASE_STORE_PASSWORD=$(openssl rand -hex 24)
export CATASTO_RELEASE_STORE_PASSWORD
export CATASTO_RELEASE_KEY_PASSWORD="$CATASTO_RELEASE_STORE_PASSWORD"
keytool -genkeypair -storetype JKS -keystore "$CATASTO_RELEASE_KEYSTORE" -alias "$CATASTO_RELEASE_KEY_ALIAS" \
    -storepass:env CATASTO_RELEASE_STORE_PASSWORD -keypass:env CATASTO_RELEASE_KEY_PASSWORD \
    -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Catasto Italia CI Upgrade'
CATASTO_RELEASE_CERT_SHA256=$(keytool -exportcert -keystore "$CATASTO_RELEASE_KEYSTORE" \
    -alias "$CATASTO_RELEASE_KEY_ALIAS" -storepass:env CATASTO_RELEASE_STORE_PASSWORD | sha256sum | cut -d ' ' -f 1)
export CATASTO_RELEASE_CERT_SHA256

bash .github/scripts/sign-apk.sh "$baseline/app/build/outputs/apk/release/app-release-unsigned.apk" "$artifacts/baseline.apk"
bash .github/scripts/sign-apk.sh "$baseline/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "$artifacts/baseline-instrumentation.apk"
bash .github/scripts/sign-apk.sh app/build/outputs/apk/release/app-release-unsigned.apk "$artifacts/candidate.apk"
bash .github/scripts/sign-apk.sh app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk "$artifacts/candidate-instrumentation.apk"
