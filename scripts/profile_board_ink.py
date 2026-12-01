"""Exercise and measure a long vector stroke inside the actual Android board card editor."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
from statistics import median, quantiles
import time
from uuid import uuid4

from audit_board_wide_drawing_probe import open_card, paper, read_drawing
import drawing_input_probe as drawing_input
import live_hierarchy_probe as live
from profile_board_drag import duration_samples
import release_notebook_board_probe as board
import release_note_drawing_probe as drawing
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


class LongInkInput(drawing_input.DrawingInput):
    def prepare(self):
        substitutions = {
            'for (int index=0;index<=10;index++) {': '''
        int steps = Integer.parseInt(arguments.getString("steps"));
        if (steps < 50 || steps > 2300) throw new IllegalArgumentException("Invalid step count");
        for (int index=0;index<=steps;index++) {''',
            'coords.x=x1+(x2-x1)*index/10f; coords.y=y1+(y2-y1)*index/10f;': '''
            double phase = index * 0.075;
            coords.x = (float)(x1+(x2-x1)*(0.5+0.44*Math.cos(phase)));
            coords.y = (float)(y1+(y2-y1)*(0.5+0.44*Math.sin(phase*1.6)));''',
            'index==10 ?': 'index==steps ?',
            'mouse && index < 10': 'mouse && index < steps',
            'if(index<10)SystemClock.sleep(index == 0 ? 16 + hold : 16);':
                'if(index<steps)SystemClock.sleep(index == 0 ? 16 + hold : 5);',
        }
        original = drawing_input.JAVA
        source = original
        for current, updated in substitutions.items():
            assert source.count(current) == 1, current
            source = source.replace(current, updated)
        try:
            drawing_input.JAVA = source
            super().prepare()
        finally:
            drawing_input.JAVA = original

    def ink(self, bounds, steps, ending):
        assert self.prepared and steps in range(50, 2301) and ending in ('up', 'cancel')
        nonce = uuid4().hex
        args = ['-e', 'nonce', nonce, '-e', 'operation', 'stroke', '-e', 'tool', 'stylus',
                '-e', 'ending', ending, '-e', 'steps', steps]
        for field, value in zip(('x1', 'y1', 'x2', 'y2'), bounds, strict=True):
            args.extend(('-e', field, value))
        returned = ui.adb('shell', 'am', 'instrument', '-w', *args, live.PACKAGE + '/.ProbeInstrumentation')
        for marker in ('INSTRUMENTATION_CODE: -1', 'status=success', 'nonce=' + nonce, 'tool=stylus', 'ending=' + ending):
            assert marker in returned, returned
        return {'nonce': nonce, 'input': 'synthetic Android stylus', 'moves_requested': steps - 1, 'ending': ending}


def seed(schema, output):
    source = output / 'fixture-db'
    database, remote, destination = running.copy_database(source)
    try:
        expected = json.loads(schema.read_text())['database']
        assert database.execute('PRAGMA user_version').fetchone() == (expected['version'],)
        assert database.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (expected['identityHash'],)
        owner_id = running.insert(database, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        identity = board.new_id()
        note_id = running.insert(database, 'notes', {'syncId': identity, 'notebookId': owner_id,
                                 'title': board.NOTE, 'content': board.BODY})
        running.insert(database, 'notes', {'syncId': board.new_id(), 'notebookId': owner_id, 'title': board.TASK, 'isTask': 1})
        replace_database(database, destination, remote)
        return note_id, identity, owner_id
    finally:
        shutil.rmtree(source)


def report_frames(output):
    raw = ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE, 'framestats')
    (output / 'ink-framestats.txt').write_text(raw)
    timings = duration_samples(raw)
    assert len(timings) >= 30, timings
    return {'samples_from_android_frame_history': len(timings), 'median_ms': round(median(timings), 3),
            'p95_ms': round(quantiles(timings, n=20, method='inclusive')[18], 3)}


def run(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    helper = LongInkInput()
    helper.prepare()
    ui.tree = helper.tree
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(1100, 1300, 200)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    row_identity = seed(schema, output)
    open_card()
    ui.tap_when_ready('Дополнительные инструменты')
    ui.tap_when_ready('Добавить рисунок')
    ui.tap_when_ready('Цвет чернил')
    ui.tap_when_ready('Синие чернила')
    ui.tap_when_ready('Толщина линии')
    ui.tap_when_ready('Толстая линия')
    ui.tap_when_ready('Рисовать')
    pad = paper()
    ui.snapshot('board-paper-before-long-ink', expected_package=ui.PACKAGE, required_text=board.NOTE)
    ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE, 'reset')
    event = helper.ink(pad, 640, 'up')
    time.sleep(.2)
    frames = report_frames(output)
    paper()
    ui.snapshot('board-paper-after-long-ink', expected_package=ui.PACKAGE, required_text=board.NOTE)
    cancelled = helper.ink(pad, 180, 'cancel')
    row = read_drawing(*row_identity)
    vectors = drawing.vectors(row, 1)
    points = vectors['strokes'][0]['points']
    assert 180 <= len(points) <= 641, len(points)
    assert (vectors['strokes'][0]['color'], vectors['strokes'][0]['width']) == (0xff2457c5, 120)
    assert all(0 <= point['x'] <= 10_000 and 0 <= point['y'] <= 7_500 for point in points)
    assert max(p['x'] for p in points) - min(p['x'] for p in points) >= 2_500
    assert max(p['y'] for p in points) - min(p['y'] for p in points) >= 1_000
    open_card()
    paper()
    ui.snapshot('board-paper-after-reopen', expected_package=ui.PACKAGE, required_text=board.NOTE)
    assert read_drawing(*row_identity) == row
    geometry = [[p['x'], p['y']] for p in points]
    result = {'status': 'success', 'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'viewport_px': [1100, 1300], 'density_dpi': 200, 'physical_device': False,
              'accepted_vector_points': len(points), 'cancelled_stroke_stored': False, 'geometry': geometry,
              'frames': frames, 'event': event, 'cancelled_event': cancelled}
    (output / 'ink-profile-result.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps({key: value for key, value in result.items() if key != 'geometry'}))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
