#!/usr/bin/env bash
set -euo pipefail

launcher_id=${1:?desktop entry identifier}
binary=${2:?installed NoteLS launcher}
evidence=${3:?evidence directory}
runtime=${XDG_RUNTIME_DIR:?temporary runtime directory}

mkdir -p "$evidence" "$XDG_DATA_HOME" "$runtime/board"
openbox >"$evidence/window-manager.log" 2>&1 &
window_manager=$!
trap 'kill "$window_manager" 2>/dev/null || true' EXIT
timeout 20s bash -c 'until xprop -root _NET_SUPPORTING_WM_CHECK | grep -q "window id #"; do sleep .15; done'

launch() {
    gtk-launch "$launcher_id" >"$evidence/launcher.log" 2>&1
    local window
    window=$(timeout 30s xdotool search --sync --onlyvisible --name '^NoteLS$' | head -n 1)
    test -n "$window"
    xdotool windowactivate --sync "$window"
    printf '%s\n' "$window"
}

close_window() {
    local window=$1
    xdotool windowactivate --sync "$window" key alt+F4
    timeout 20s bash -c 'while xdotool getwindowname "$1" >/dev/null 2>&1; do sleep .15; done' bash "$window"
}

read_note() {
    local file="$XDG_DATA_HOME/NoteLS/library.sqlite3"
    test -f "$file" || return 1
    sqlite3 -batch -readonly "$file" "
        SELECT id || '|' || json_extract(payload, '$.title') || '|' || json_extract(payload, '$.content')
        FROM library_rows
        WHERE kind=1 AND json_extract(payload, '$.title')='Fedora note from installed NoteLS'
            AND json_extract(payload, '$.content')='Created through the Fedora launcher';
    "
}

window=$(launch)
magick import -window "$window" "$evidence/installed-home.png"
geometry=$(xdotool getwindowgeometry --shell "$window")
width=$(sed -n 's/^WIDTH=//p' <<< "$geometry")
height=$(sed -n 's/^HEIGHT=//p' <<< "$geometry")
[[ "$width" =~ ^[0-9]+$ && "$height" =~ ^[0-9]+$ ]]
xdotool mousemove --window "$window" "$((width - 44))" "$((height - 44))" click 1
sleep .7
xdotool type --clearmodifiers 'Fedora note from installed NoteLS'
xdotool key Tab
xdotool type --clearmodifiers 'Created through the Fedora launcher'
magick import -window "$window" "$evidence/installed-editor.png"
xdotool key ctrl+s
saved=
for attempt in {1..80}; do
    saved=$(read_note || true)
    [[ -z "$saved" ]] || break
    sleep .15
done
[[ "$saved" == *'|Fedora note from installed NoteLS|Created through the Fedora launcher' ]]
close_window "$window"

window=$(launch)
[[ "$(read_note)" == "$saved" ]]
magick import -window "$window" "$evidence/installed-reopened.png"
close_window "$window"

NOTELS_SMOKE_PATH="$runtime/board" NOTELS_SMOKE_VIEW=board timeout 45s "$binary" --smoke
test "$(cat "$runtime/board/window-ready.txt")" = 'NoteLS Linux ready'
cp "$runtime/board/window.png" "$evidence/installed-board.png"

python3 - "$evidence" <<'PY'
import json, platform, sys
from pathlib import Path

evidence = Path(sys.argv[1])
result = {
    "os": platform.freedesktop_os_release()["PRETTY_NAME"],
    "architecture": platform.machine(),
    "installed_rpm": True,
    "normal_desktop_entry": True,
    "note_created_and_reopened": True,
    "board_displayed": True,
    "screenshots": sorted(file.name for file in evidence.glob("*.png")),
}
(evidence / "result.json").write_text(json.dumps(result, indent=2) + "\n")
print(json.dumps(result))
PY
