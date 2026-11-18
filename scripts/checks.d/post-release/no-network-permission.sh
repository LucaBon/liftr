#!/usr/bin/env bash
# Post-release check: no release APK may request network permissions.
# Runs from the repo root after :app:assembleRelease; builds nothing itself.
# Checks every *.apk in the release output directory (AGP leaves other variants'
# files behind, so looking at just one could pass on a stale file).
set -u

cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../../.." || exit 1

apk_dir=app/build/outputs/apk/release
mapfile -t apks < <(find "$apk_dir" -maxdepth 1 -name '*.apk' 2>/dev/null | sort)
if [ "${#apks[@]}" -eq 0 ]; then
    echo "no release APK under $apk_dir: run ./gradlew :app:assembleRelease first" >&2
    exit 1
fi

# sdk.dir from local.properties (only that line), then the usual env variables.
candidates=()
if [ -f local.properties ]; then
    candidates+=("$(grep -E '^sdk\.dir=' local.properties | head -n 1 | cut -d= -f2- | tr -d '\r')")
fi
candidates+=("${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}")

aapt2=""
for sdk in "${candidates[@]}"; do
    [ -n "$sdk" ] && [ -d "$sdk/build-tools" ] || continue
    aapt2=$(find "$sdk/build-tools" -maxdepth 2 -name aapt2 -type f 2>/dev/null | sort -V | tail -n 1)
    [ -n "$aapt2" ] && break
done
if [ -z "$aapt2" ]; then
    echo "aapt2 not found: set sdk.dir in local.properties or ANDROID_HOME/ANDROID_SDK_ROOT (needs build-tools)" >&2
    exit 1
fi

status=0
for apk in "${apks[@]}"; do
    if ! perms=$("$aapt2" dump permissions "$apk" 2>&1); then
        echo "aapt2 failed on $apk:" >&2
        echo "$perms" >&2
        status=1
        continue
    fi
    if ! echo "$perms" | grep -q '^package: com\.liftr'; then
        echo "aapt2 gave no 'package: com.liftr' line for $apk, cannot trust the result:" >&2
        echo "$perms" >&2
        status=1
        continue
    fi
    found=$(echo "$perms" | grep -E "android\.permission\.(INTERNET|ACCESS_NETWORK_STATE)'")
    if [ -n "$found" ]; then
        echo "$found"
        echo "FAIL: $apk requests network permissions" >&2
        status=1
    else
        echo "checked $apk: no network permission"
    fi
done

[ "$status" -eq 0 ] && echo "no-network-permission: OK (${#apks[@]} APK(s))"
exit "$status"
