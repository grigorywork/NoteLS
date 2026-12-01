#!/usr/bin/env bash
set -eu
candidate=$1
reference=$2
ink_reference=$3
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
candidate_probe compare-wide audit_board_compare_scroll_probe.py --screen wide --read-only
candidate_probe compare-phone audit_board_compare_scroll_probe.py --screen phone --read-only
candidate_probe unchanged-owner audit_board_restored_selection_probe.py
candidate_probe reused-owner audit_board_restored_selection_probe.py --mode reused-local-id
candidate_probe protected-owner audit_board_restored_selection_probe.py --mode protected
candidate_probe same-board-after-analytics audit_board_analytics_restore_probe.py
candidate_probe search-and-notebook-assignment audit_board_search_probe.py
candidate_probe replaced-widget-note audit_widget_restored_id_probe.py
candidate_probe warm-calendar-widget audit_widget_calendar_draft_probe.py
candidate_probe compared-board-deadline audit_board_compare_deadline_probe.py
candidate_probe moved-task-countdown audit_board_countdown_expiry_probe.py
candidate_probe candidate-running-countdown-render audit_board_countdown_render_probe.py
candidate_probe candidate-moving-card-frames profile_board_drag.py
candidate_probe candidate-edge-drag profile_board_edge_drag.py
candidate_probe candidate-long-ink profile_board_ink.py
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
    capture "reset-$setting" adb shell settings put global "$setting" 0
done
capture same-emulator-load-pair python3 scripts/audit_board_performance_pair.py --baseline "$reference" --candidate "$candidate" \
    --baseline-schema "$schema" --candidate-schema "$schema" --reverse --output "$output/same-emulator-load-pair"
capture reference-running-countdown-render python3 scripts/audit_board_countdown_render_probe.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-running-countdown-render"
capture reference-moving-card-frames python3 scripts/profile_board_drag.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-moving-card-frames"
capture remove-refactor-for-ink-reference adb uninstall com.notessync.app
capture last-preview-reference python3 scripts/profile_board_ink.py --apk "$ink_reference" \
    --schema-json "$schema" --output "$output/last-preview-reference"
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
