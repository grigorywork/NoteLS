#!/usr/bin/env bash
set -eu
candidate=$1
reference=$2
previous=$3
schema=$4
output=$5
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

candidate_probe() {
    local name=$1
    local probe=$2
    shift 2
    capture "$name" python3 "scripts/$probe" --apk "$candidate" --schema-json "$schema" --output "$output/$name" "$@"
}

mkdir -p "$output"
: > "$output/probe-exit-codes.tsv"
candidate_probe candidate-completion-clocks profile_board_completion_clocks.py
candidate_probe candidate-edge-drag profile_board_edge_drag.py --round-trip
candidate_probe candidate-many-strokes profile_board_many_strokes.py
candidate_probe candidate-device-latency profile_board_device_latency.py --trials 5
capture remove-candidate adb uninstall com.notessync.app
capture reference-device-latency python3 scripts/profile_board_device_latency.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-device-latency" --trials 5
capture remove-refactor adb uninstall com.notessync.app
capture previous-many-strokes python3 scripts/profile_board_many_strokes.py --apk "$previous" \
    --schema-json "$schema" --output "$output/previous-many-strokes"
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
