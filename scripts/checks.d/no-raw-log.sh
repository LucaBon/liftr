#!/usr/bin/env bash
# Fails if app/src/main uses android.util.Log directly (import or fully qualified call)
# outside VideoMetadataProbe.kt. Use Timber or the injected domain Logger instead.
# Runs from the repo root with no arguments.
set -u

cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../.." || exit 1

hits=$(grep -rnE 'import android\.util\.Log\b|android\.util\.Log\.' app/src/main \
    --include='*.kt' --include='*.java' \
    | grep -v '/VideoMetadataProbe\.kt:' || true)

if [ -n "$hits" ]; then
    echo "raw android.util.Log use found (use Timber or the injected Logger):" >&2
    echo "$hits" >&2
    exit 1
fi
echo "no raw android.util.Log use outside VideoMetadataProbe"
