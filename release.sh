#!/usr/bin/env bash
# Builds the signed APK and publishes it as a GitHub release, where the app's updater finds it.
# The release key must be the one v1.0 was signed with, or installs over it fail.
set -euo pipefail
cd "$(dirname "$0")"

version=$(sed -n "s/^ *versionName '\(.*\)'/\1/p" app/build.gradle)
tag="v$version"
apk="app/build/outputs/apk/release/QuestDevTools-$version.apk"

if gh release view "$tag" >/dev/null 2>&1; then
    echo "$tag is already released. Raise versionCode and versionName in app/build.gradle first." >&2
    exit 1
fi

./gradlew -q clean assembleRelease
[ -f "$apk" ] || { echo "No $apk was built" >&2; exit 1; }
gh release create "$tag" "$apk" --title "Quest Dev Tools $version" --generate-notes "$@"
