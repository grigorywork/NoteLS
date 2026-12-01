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
candidate_probe compare-wide audit_board_compare_scroll_probe.py --screen wide --read-only --aligned-last
candidate_probe compare-phone audit_board_compare_scroll_probe.py --screen phone --read-only --aligned-last
candidate_probe candidate-edge-drag profile_board_edge_drag.py
candidate_probe candidate-moving-card-frames profile_board_drag.py
candidate_probe candidate-calendar-copy profile_board_calendar_copy.py
candidate_probe moved-task-countdown audit_board_countdown_expiry_probe.py
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
    capture "reset-$setting" adb shell settings put global "$setting" 0
done
candidate_probe candidate-device-latency profile_board_device_latency.py
capture remove-candidate adb uninstall com.notessync.app
capture reference-device-latency python3 scripts/profile_board_device_latency.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-device-latency"
capture reference-moving-card-frames python3 scripts/profile_board_drag.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-moving-card-frames"
capture remove-refactor adb uninstall com.notessync.app
capture previous-calendar-copy-stale python3 scripts/profile_board_calendar_copy.py --apk "$previous" \
    --schema-json "$schema" --expect-stale --output "$output/previous-calendar-copy-stale"
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
