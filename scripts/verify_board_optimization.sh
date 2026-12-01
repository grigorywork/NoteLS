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
candidate_probe candidate-device-latency profile_board_device_latency.py
candidate_probe candidate-many-strokes-reference profile_board_many_strokes.py
capture remove-candidate adb uninstall com.notessync.app
capture reference-device-latency python3 scripts/profile_board_device_latency.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-device-latency"
capture remove-refactor adb uninstall com.notessync.app
capture previous-device-latency python3 scripts/profile_board_device_latency.py --apk "$previous" \
    --schema-json "$schema" --output "$output/previous-device-latency"
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
