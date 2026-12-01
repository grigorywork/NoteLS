#!/usr/bin/env bash
set -eu
apk=$1
schema=$2
output=$3
failures=0

capture() {
    local name=$1
    shift
    local status=0
    "$@" || status=$?
    printf '%s\t%s\n' "$name" "$status" >> "$output/probe-exit-codes.tsv"
    if ((status != 0)); then
        failures=$((failures + 1))
    fi
}

mkdir -p "$output"
: > "$output/probe-exit-codes.tsv"
capture search-and-analytics python3 scripts/audit_board_search_probe.py --apk "$apk" --schema-json "$schema" --output "$output/search-and-analytics"
capture real-countdown-expiry python3 scripts/audit_board_countdown_expiry_probe.py --apk "$apk" --schema-json "$schema" --output "$output/real-countdown-expiry"
capture board-comparison-noise python3 scripts/audit_board_performance_pair.py --baseline "$apk" --candidate "$apk" --baseline-schema "$schema" --candidate-schema "$schema" --output "$output/board-comparison-noise"
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
