#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Reiyula
# SPDX-License-Identifier: LicenseRef-MITNC-1.0
# See LICENSES/LicenseRef-MITNC-1.0.txt for the full terms.

# Verify the artifact that will be handed to testers, not just Gradle's exit code.
set -euo pipefail

die() {
  printf 'APK verification failed: %s\n' "$*" >&2
  exit 1
}

[[ $# -eq 1 ]] || die "usage: bash tools/verify-debug-apk.sh <debug.apk>"
apk=$1
[[ -s "$apk" && -f "$apk" ]] || die "missing or empty APK: $apk"
apk="$(cd "$(dirname -- "$apk")" && pwd)/$(basename -- "$apk")"

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
[[ -n "$sdk" ]] || die "set ANDROID_HOME to the Android SDK"
build_tools="$sdk/build-tools/${VIGIL_BUILD_TOOLS_VERSION:-36.0.0}"
for tool in aapt2 apksigner; do
  [[ -x "$build_tools/$tool" ]] || die "missing $tool in $build_tools"
done

"$build_tools/apksigner" verify --min-sdk-version 28 "$apk" || die "invalid APK signature"
badge=$("$build_tools/aapt2" dump badging "$apk") || die "cannot read the APK manifest"

require_line() {
  grep -Eq "$1" <<<"$badge" || die "$2"
}

require_line "^package: name='dev\.vigil\.komari'( |$)" "unexpected application ID"
# Different versions of aapt2 have called this minSdkVersion or sdkVersion.
require_line "^(minSdkVersion|sdkVersion):'28'$" "APK must still support Android 9 (API 28)"
require_line "^application-debuggable$" "expected a debug build, not a release build"
require_line "^launchable-activity: name='dev\.vigil\.komari\.MainActivity'( |$)" "missing Vigil launcher activity"

printf 'Verified: signed debug APK, Vigil launcher, minSdk 28\n'
