#!/usr/bin/env bash
# Fails if app/src/main uses android.util.Log directly (import, wildcard import or fully
# qualified call) outside VideoMetadataProbe.kt. Use Timber or the injected Logger instead.
# Runs from the repo root with no arguments.
set -u

cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../.." || exit 1

if [ ! -d app/src/main ]; then
    echo "no-raw-log: app/src/main not found, the check cannot run" >&2
    exit 1
fi

found=$(grep -rnE 'import android\.util\.(Log\b|\*)|android\.util\.Log\.' app/src/main \
    --include='*.kt' --include='*.java')
# grep exits 1 for "no match" (fine) and 2 for a real error (not fine).
status=$?
if [ "$status" -gt 1 ]; then
    echo "no-raw-log: grep failed (exit $status)" >&2
    exit 1
fi
hits=$(printf '%s\n' "$found" | grep -v '/VideoMetadataProbe\.kt:' | grep -v '^$')

if [ -n "$hits" ]; then
    echo "raw android.util.Log use found (use Timber or the injected Logger):" >&2
    echo "$hits" >&2
    exit 1
fi
echo "no raw android.util.Log use outside VideoMetadataProbe"
