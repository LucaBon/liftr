#!/usr/bin/env bash
# Merge gate: run before any merge. Stops at the first failing step.
#   scripts/check.sh          everything
#   scripts/check.sh --fast   skips :app:assembleRelease (R8 build)
# Extra checks: drop an executable *.sh into scripts/checks.d/; each runs first.
# A *.sh there that is not executable fails the run (so a missing exec bit
# cannot silently disable a check). The exec bits of both directories are checked
# up front, before any build, also under --fast.
# Post-release checks: every executable scripts/checks.d/post-release/*.sh runs
# right after :app:assembleRelease (from the repo root, no arguments), so a check
# can inspect the release APK. Same rule for a non-executable *.sh. Skipped, with
# a notice, under --fast.
# The two unit-test steps run with --rerun: Gradle must execute the tests, not
# restore their results (see CLAUDE.md). The test counts printed at the end come
# from the XML reports of that same run: a marker is touched before the tests and
# the count step fails if a counted report is older than it, by file mtime or by
# its <testsuite timestamp> (a report restored from the build cache has a new mtime
# but keeps the old timestamp). That means the tests did not execute in this run;
# `./gradlew :domain:cleanTest :app:cleanTestDebugUnitTest` empties the reports.
# The app unit tests run once: a second run was considered and dropped (1.9).
set -u

# Resolve through symlinks so the script works when linked from elsewhere.
script_dir="$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")" && pwd)"
cd "$script_dir/.." || exit 1

fast=0
if [ "$#" -gt 1 ]; then
    echo "usage: scripts/check.sh [--fast]" >&2
    exit 2
fi
case "${1:-}" in
    "") ;;
    --fast) fast=1 ;;
    *) echo "usage: scripts/check.sh [--fast]" >&2; exit 2 ;;
esac

marker="$(mktemp "${TMPDIR:-/tmp}/liftr-check-marker.XXXXXX")" || exit 1
trap 'rm -f "$marker"' EXIT

step() {
    local name="$1"
    shift
    echo
    echo "==> $name"
    if ! "$@"; then
        echo
        echo "FAILED: $name" >&2
        exit 1
    fi
}

hygiene_no_omc_in_sources() {
    local found
    found=$(find app/src domain/src -name '.omc' 2>/dev/null)
    if [ -n "$found" ]; then
        echo "$found"
        echo "a .omc directory must not live under app/src or domain/src"
        return 1
    fi
}

hygiene_domain_is_pure() {
    local found
    found=$(grep -rnE '^import (android|androidx)\.' domain/src/main 2>/dev/null)
    if [ -n "$found" ]; then
        echo "$found"
        echo "domain/src/main must not import android or androidx"
        return 1
    fi
}

hygiene_room_schema_tracked() {
    local db version schema
    db=$(find app/src/main -name LiftDatabase.kt | head -n 1)
    if [ -z "$db" ]; then
        echo "LiftDatabase.kt not found"
        return 1
    fi
    # `const val VERSION = N` (current form), else the old `version = N` literal.
    version=$(grep -oE 'const val VERSION *= *[0-9]+' "$db" | head -n 1 | grep -oE '[0-9]+$')
    if [ -z "$version" ]; then
        version=$(grep -oE '(^|[^A-Za-z.])version *= *[0-9]+' "$db" | head -n 1 | grep -oE '[0-9]+$')
    fi
    if [ -z "$version" ]; then
        echo "could not read the Room version from $db"
        return 1
    fi
    schema="app/schemas/com.liftr.data.local.database.LiftDatabase/$version.json"
    if [ ! -f "$schema" ]; then
        echo "Room schema $schema is missing (database version $version)"
        return 1
    fi
    if ! git ls-files --error-unmatch "$schema" >/dev/null 2>&1; then
        echo "Room schema $schema is not tracked by git"
        return 1
    fi
}

step "hygiene: no .omc under src" hygiene_no_omc_in_sources
step "hygiene: domain has no android imports" hygiene_domain_is_pure
step "hygiene: current Room schema is tracked" hygiene_room_schema_tracked

# Fails if a *.sh in a checks directory is not executable (it would be skipped).
check_exec_bits() {
    local check bad=0
    for check in "$@"; do
        [ -e "$check" ] || continue
        if [ ! -x "$check" ]; then
            echo "$check is not executable (chmod +x it)"
            bad=1
        fi
    done
    return "$bad"
}

run_checks_in() {
    local check
    for check in "$1"/*.sh; do
        [ -e "$check" ] || continue
        step "$check" "$check"
    done
}

step "check exec bits" check_exec_bits scripts/checks.d/*.sh scripts/checks.d/post-release/*.sh

# Sums tests, skipped and failures+errors from the XML reports of the run above;
# fails on a report older than the marker.
print_test_counts() {
    python3 - "$marker" <<'PY'
import datetime, glob, os, sys
import xml.etree.ElementTree as ET
marker_mtime = os.stat(sys.argv[1]).st_mtime_ns
marker_sec = marker_mtime // 1_000_000_000  # whole seconds, UTC epoch
bad = False
stale = []
for name, pattern in (
    ("domain", "domain/build/test-results/test/*.xml"),
    ("app", "app/build/test-results/testDebugUnitTest/*.xml"),
):
    tests = skipped = failed = 0
    for path in glob.glob(pattern):
        root = ET.parse(path).getroot()
        if os.stat(path).st_mtime_ns < marker_mtime:
            stale.append(path)
        else:
            # <testsuite timestamp> is ISO, UTC, whole seconds.
            try:
                ts = datetime.datetime.fromisoformat(root.get("timestamp")).replace(
                    tzinfo=datetime.timezone.utc).timestamp()
            except (TypeError, ValueError):
                stale.append(path)
            else:
                if int(ts) < marker_sec:
                    stale.append(path)
        tests += int(root.get("tests"))
        skipped += int(root.get("skipped"))
        failed += int(root.get("failures")) + int(root.get("errors"))
    print(f"{name}: {tests} tests, {skipped} skipped, {failed} failed")
    if tests == 0 or failed:
        bad = True
if stale:
    print(f"{len(stale)} stale report(s), older than this run or without a valid timestamp "
          f"(first: {stale[0]}). The test tasks did not execute in this run (up to date or "
          "restored from the cache). Run: ./gradlew :domain:cleanTest :app:cleanTestDebugUnitTest")
    bad = True
sys.exit(1 if bad else 0)
PY
}

run_checks_in scripts/checks.d

step "domain tests" ./gradlew :domain:test --rerun
step "app unit tests" ./gradlew :app:testDebugUnitTest --rerun
step "lint" ./gradlew :app:lintDebug
step "detekt" ./gradlew detekt
step "coverage gate" ./gradlew jacocoTestCoverageVerification
step "assembleDebug" ./gradlew :app:assembleDebug
if [ "$fast" -eq 0 ]; then
    step "assembleRelease" ./gradlew :app:assembleRelease
    run_checks_in scripts/checks.d/post-release
else
    echo
    echo "==> post-release checks skipped (--fast)"
fi

echo
echo "==> test counts (from the XML reports of this run)"
print_test_counts || { echo "FAILED: test counts" >&2; exit 1; }

echo
echo "All checks passed."
