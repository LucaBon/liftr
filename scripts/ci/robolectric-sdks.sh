#!/usr/bin/env bash
# Android jars of the Robolectric tests. Robolectric downloads them from Maven Central
# inside the tests, outside Gradle, with no retry: one refused request fails every
# Robolectric test. CI fetches them before the tests instead, and caches them.
#   scripts/ci/robolectric-sdks.sh key     prints the cache key
#   scripts/ci/robolectric-sdks.sh fetch   downloads what is missing into ~/.m2
# On an unknown Robolectric version or SDK both fail: add the new line below.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."

robolectric=$(sed -nE 's/.*"org\.robolectric:robolectric:([^"]+)".*/\1/p' app/build.gradle.kts)
sdk=$(sed -nE 's/^sdk=([0-9]+)[[:space:]]*$/\1/p' app/src/test/resources/robolectric.properties)

# The pinned SDK, then the newest one that Robolectric version has, which it always loads
# too. Names come from DefaultSdkProvider; after a local run they are the directories in
# ~/.m2/repository/org/robolectric/android-all-instrumented.
case "$robolectric:$sdk" in
    4.14.1:34) versions=(14-robolectric-10818077-i7 15-robolectric-12650502-i7) ;;
    *)
        echo "No Android jars listed for Robolectric '$robolectric' with SDK '$sdk':" \
            "add them to scripts/ci/robolectric-sdks.sh" >&2
        exit 1
        ;;
esac

artifact=android-all-instrumented
path=org/robolectric/$artifact
repo="$HOME/.m2/repository"

fetch() {
    local version="$1" name="$artifact-$1" dir="$repo/$path/$1" tmp file
    if [ -f "$dir/$name.jar" ] && [ -f "$dir/$name.jar.sha512" ] &&
        [ -f "$dir/$name.pom" ] && [ -f "$dir/$name.pom.sha512" ]; then
        echo "$name: already there"
        return
    fi
    tmp=$(mktemp -d)
    for file in "$name.pom" "$name.jar"; do
        curl --fail --silent --show-error --location --retry 5 --retry-all-errors --retry-delay 10 \
            --connect-timeout 20 --max-time 300 \
            --output "$tmp/$file" "https://repo1.maven.org/maven2/$path/$version/$file" \
            --output "$tmp/$file.sha512" "https://repo1.maven.org/maven2/$path/$version/$file.sha512"
        echo "$(cut -c1-128 "$tmp/$file.sha512")  $tmp/$file" | sha512sum --check --quiet -
    done
    mkdir -p "$dir"
    mv "$tmp"/* "$dir/"
    rmdir "$tmp"
    echo "$name: downloaded"
}

case "${1:-}" in
    key) echo "robolectric-$robolectric-sdk$sdk-$(IFS=_; echo "${versions[*]}")" ;;
    fetch) for version in "${versions[@]}"; do fetch "$version"; done ;;
    *) echo "usage: scripts/ci/robolectric-sdks.sh key|fetch" >&2; exit 2 ;;
esac
