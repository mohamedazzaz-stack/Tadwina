#!/usr/bin/env bash
# Builds a release APK signed with the project's own key (keystore.properties).
set -euo pipefail
project="$(cd "$(dirname "$0")" && pwd)"
output="${1:-$project/Tadwina-2.4.0.apk}"
[ -f "$project/keystore.properties" ] || { echo "keystore.properties is missing"; exit 1; }
"${GRADLE:-$project/gradlew}" -p "$project" :app:assembleRelease
cp "$project/app/build/outputs/apk/release/app-release.apk" "$output"
echo "Built $output"
