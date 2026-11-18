#!/usr/bin/env bash
# Post-release check: the release APK must not request network permissions.
# Runs from the repo root after :app:assembleRelease; builds nothing itself.
set -u

cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../../.." || exit 1

apk=$(find app/build/outputs/apk/release -maxdepth 1 -name '*.apk' 2>/dev/null | head -n 1)
if [ -z "$apk" ]; then
    echo "no release APK under app/build/outputs/apk/release: run ./gradlew :app:assembleRelease first" >&2
    exit 1
fi

sdk=""
if [ -f local.properties ]; then
    sdk=$(grep -E '^sdk\.dir=' local.properties | head -n 1 | cut -d= -f2-)
fi
[ -z "$sdk" ] && sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"

aapt2=""
if [ -n "$sdk" ]; then
    aapt2=$(find "$sdk/build-tools" -maxdepth 2 -name aapt2 -type f 2>/dev/null | sort -V | tail -n 1)
fi
if [ -z "$aapt2" ]; then
    echo "aapt2 not found: set sdk.dir in local.properties or ANDROID_HOME/ANDROID_SDK_ROOT (needs build-tools)" >&2
    exit 1
fi

if ! perms=$("$aapt2" dump permissions "$apk" 2>&1); then
    echo "aapt2 failed on $apk:" >&2
    echo "$perms" >&2
    exit 1
fi

found=$(echo "$perms" | grep -E 'android\.permission\.(INTERNET|ACCESS_NETWORK_STATE)')
if [ -n "$found" ]; then
    echo "$found"
    echo "release APK requests network permissions: $apk" >&2
    exit 1
fi
echo "no-network-permission: OK ($apk)"
