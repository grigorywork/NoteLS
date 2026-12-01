#!/usr/bin/env bash
set -eu
candidate=$1
reference=$2
schema=$3
output=$4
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
capture same-emulator-load-pair python3 scripts/audit_board_performance_pair.py --baseline "$reference" --candidate "$candidate" \
    --baseline-schema "$schema" --candidate-schema "$schema" --output "$output/same-emulator-load-pair"
candidate_probe candidate-running-countdown-render audit_board_countdown_render_probe.py
candidate_probe candidate-moving-card-frames profile_board_drag.py
candidate_probe candidate-long-ink-reference profile_board_ink.py
capture remove-candidate-for-render-reference adb uninstall com.notessync.app
capture reference-running-countdown-render python3 scripts/audit_board_countdown_render_probe.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-running-countdown-render"
capture reference-moving-card-frames python3 scripts/profile_board_drag.py --apk "$reference" \
    --schema-json "$schema" --output "$output/reference-moving-card-frames"
cat "$output/probe-exit-codes.tsv"
test "$failures" -eq 0
