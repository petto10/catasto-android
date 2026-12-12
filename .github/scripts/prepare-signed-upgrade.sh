#!/usr/bin/env bash
set -euo pipefail

artifacts="${1:?Indicare la directory degli APK di prova}"
baseline_tag=v0.3.0-beta.1
baseline_commit=a4ce559151885d56931369f4af090329dbd96c66
umask 077
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/catasto-upgrade.XXXXXX")
baseline="$work/baseline"
cleanup() {
    if [[ -d "$baseline" ]]; then git worktree remove --force -- "$baseline" || true; fi
    rm -rf -- "$work"
}
trap cleanup EXIT

if ! git rev-parse --verify --quiet "refs/tags/$baseline_tag^{commit}" >/dev/null; then
    git fetch --depth=1 origin "refs/tags/$baseline_tag:refs/tags/$baseline_tag"
fi
[[ "$(git rev-parse "refs/tags/$baseline_tag^{commit}")" == "$baseline_commit" ]]
git worktree add --quiet --detach "$baseline" "$baseline_commit"
# Compile the fixture against the published application, without changing its source.
install -m 600 .github/scripts/fixtures/PublishedBetaPreparationTest.kt \
    "$baseline/app/src/androidTest/java/it/catastoitalia/app/release/PublishedBetaPreparationTest.kt"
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

# Exercise the old updater with the installed candidate’s real metadata and production notes format.
aapt="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Android SDK assente}}/build-tools/36.0.0/aapt"
package=$("$aapt" dump badging "$artifacts/candidate.apk" | awk '/^package: /')
version_code=$(sed -n "s/.* versionCode='\([0-9][0-9]*\)'.*/\1/p" <<< "$package")
version_name=$(sed -n "s/.* versionName='\([^']*\)'.*/\1/p" <<< "$package")
[[ "$package" == "package: name='it.catastoitalia.app' "* ]]
[[ "$version_name" =~ ^[[:digit:]]+\.[[:digit:]]+\.[[:digit:]]+(-((alpha|beta)[.]?[[:digit:]]+))?$ ]]
tag="v$version_name"
bash .github/scripts/release-notes.sh "$tag" "$version_code" "$work/notes.md"
prerelease=false
if [[ "$tag" == *-* ]]; then prerelease=true; fi
jq -n --arg tag "$tag" --argjson pre "$prerelease" --rawfile notes "$work/notes.md" \
    --argjson bytes "$(stat -c '%s' "$artifacts/candidate.apk")" \
    --arg sha256 "sha256:$(sha256sum "$artifacts/candidate.apk" | cut -d ' ' -f1)" \
    '{tag_name:$tag,draft:false,prerelease:$pre,body:$notes,assets:[
      {name:("Catasto-Italia-"+$tag+".apk"),state:"uploaded",size:$bytes,digest:$sha256},
      {name:"SHA256SUMS.txt",state:"uploaded"}]}' > "$artifacts/candidate-release.json"
