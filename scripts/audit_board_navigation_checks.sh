#!/usr/bin/env bash
set -eu
apk=$1
schema=$2
output=$3
failures=0

capture() {
    local name=$1
    local probe=$2
    shift 2
    local folder="$output/$name"
    mkdir -p "$folder"
    local status=0
    python3 "scripts/$probe" --apk "$apk" --schema-json "$schema" --output "$folder" "$@" || status=$?
    printf '%s\t%s\n' "$name" "$status" >> "$output/probe-exit-codes.tsv"
    if ((status != 0)); then
        failures=$((failures + 1))
    fi
}

mkdir -p "$output"
: > "$output/probe-exit-codes.tsv"
# Each probe reinitializes application data. The emulator and checked APK stay the same.
capture compare-wide audit_board_compare_scroll_probe.py --screen wide
capture compare-phone audit_board_compare_scroll_probe.py --screen phone
capture board-search audit_board_search_probe.py
capture board-selection-recreated audit_board_restored_selection_probe.py
capture warm-calendar-draft audit_widget_calendar_draft_probe.py
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
