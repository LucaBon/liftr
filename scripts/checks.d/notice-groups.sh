#!/usr/bin/env bash
# Fails when NOTICE and the release runtime classpath disagree: a Maven group that is
# resolved but not named in NOTICE, or named in NOTICE but no longer resolved.
# Groups only (no versions): see the header of NOTICE. Runs from the repo root, no arguments.
set -u

cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../.." || exit 1

if [ ! -f NOTICE ]; then
    echo "notice-groups: NOTICE not found, the check cannot run" >&2
    exit 1
fi

deps=$(./gradlew :app:dependencies --configuration releaseRuntimeClasspath -q 2>&1)
status=$?
if [ "$status" -ne 0 ] || ! printf '%s\n' "$deps" | grep -q -- '---'; then
    echo "notice-groups: could not read the release runtime classpath (gradle exit $status)" >&2
    printf '%s\n' "$deps" | tail -20 >&2
    exit 1
fi

# Dependency lines look like "|    +--- group:artifact:version"; BOM-managed ones have no
# version ("+--- group:artifact -> 1.6.1 (*)"); project modules ("project :domain") have no group.
resolved=$(printf '%s\n' "$deps" \
    | sed -nE 's/^[| +\\-]*([A-Za-z0-9_.-]+):[A-Za-z0-9_.-]+([ :].*)?$/\1/p' | sort -u)
# NOTICE entries look like "  group:artifact, artifact" (two spaces, a dotted group, a colon).
listed=$(sed -nE 's/^  ([A-Za-z][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+)+):[A-Za-z].*/\1/p' NOTICE | sort -u)

if [ -z "$resolved" ] || [ -z "$listed" ]; then
    echo "notice-groups: found no groups (resolved: '$resolved', listed: '$listed')" >&2
    exit 1
fi

missing=$(comm -23 <(printf '%s\n' "$resolved") <(printf '%s\n' "$listed"))
stale=$(comm -13 <(printf '%s\n' "$resolved") <(printf '%s\n' "$listed"))

fail=0
if [ -n "$missing" ]; then
    echo "notice-groups: on the release classpath but missing from NOTICE:" >&2
    printf '  %s\n' $missing >&2
    fail=1
fi
if [ -n "$stale" ]; then
    echo "notice-groups: in NOTICE but not on the release classpath:" >&2
    printf '  %s\n' $stale >&2
    fail=1
fi
[ "$fail" -eq 0 ] || exit 1
echo "notice-groups: NOTICE matches the $(printf '%s\n' "$resolved" | wc -l) groups of the release classpath"
