#!/usr/bin/env bash
# Merge gate: run before any merge. Stops at the first failing step.
#   scripts/check.sh          everything
#   scripts/check.sh --fast   skips :app:assembleRelease (R8 build)
# Extra checks: drop an executable *.sh into scripts/checks.d/; each runs first.
# A *.sh there that is not executable fails the run (so a missing exec bit
# cannot silently disable a check).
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

for check in scripts/checks.d/*.sh; do
    [ -e "$check" ] || continue
    if [ ! -x "$check" ]; then
        echo
        echo "FAILED: $check is not executable (chmod +x it)" >&2
        exit 1
    fi
    step "$check" "$check"
done

step "domain tests" ./gradlew :domain:test
step "app unit tests" ./gradlew :app:testDebugUnitTest
step "lint" ./gradlew :app:lintDebug
step "detekt" ./gradlew detekt
step "coverage gate" ./gradlew jacocoTestCoverageVerification
step "assembleDebug" ./gradlew :app:assembleDebug
if [ "$fast" -eq 0 ]; then
    step "assembleRelease" ./gradlew :app:assembleRelease
fi

echo
echo "All checks passed."
