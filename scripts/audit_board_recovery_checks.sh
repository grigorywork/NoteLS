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
capture replaced-notebook python3 scripts/audit_board_restored_selection_probe.py --apk "$apk" --schema-json "$schema" --output "$output/replaced-notebook" --mode reused-local-id
capture protected-notebook python3 scripts/audit_board_restored_selection_probe.py --apk "$apk" --schema-json "$schema" --output "$output/protected-notebook" --mode protected
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
