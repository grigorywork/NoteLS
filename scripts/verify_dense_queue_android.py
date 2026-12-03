"""Check a previously stalled reorder, undo, and the persisted result in the signed APK."""

import argparse
from contextlib import closing
import hashlib
import json
from pathlib import Path
import tempfile

from corrective_release_binding import require_schema
from drawing_input_probe import DrawingInput
from release_notebook_board_probe import menu_from_card, set_screen, start_notes
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database
from release_workspace_probe import OBJECT, TASKS, open_object_index, order, seed


RANK_PREFIX = '1' + '0' * 254


def board_and_notes(connection, object_id):
    raw, = connection.execute('SELECT boardPayload FROM notebook_objects WHERE id=?', (object_id,)).fetchone()
    identities = dict(connection.execute('SELECT title,syncId FROM notes WHERE title IN (?,?,?)', TASKS))
    return json.loads(raw), [identities[name] for name in TASKS]


def normalized(row):
    return {'deleted': False, 'queueRank': None, **row}


def run(apk, schema, output, adjacent):
    output = output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api in (28, 35)
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    set_screen(540, 1000, 200)
    start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    with tempfile.TemporaryDirectory(prefix='notels-queue-verify-') as directory:
        root = Path(directory)
        object_id, _, queue_id = seed(schema, root / 'seed', extra_objects=0)
        connection, remote, target = running.copy_database(root / 'tight')
        require_schema(connection, 23)
        document, ids = board_and_notes(connection, object_id)
        if adjacent:
            moving, left, right = sorted(ids)
            connection.executemany('UPDATE notes SET title=? WHERE syncId=?', zip(TASKS, (left, right, moving)))
            document, ids = board_and_notes(connection, object_id)
        first, second, third = ids
        placements = document['board']['placements']
        if adjacent:
            placements[first].update(position=10, queueRank='z'*256)
            placements[second].update(position=11, queueRank='k')
            placements[third].update(position=2048)
        else:
            placements[first].update(position=0, queueRank=RANK_PREFIX+'1')
            placements[second].update(position=0, queueRank=RANK_PREFIX+'3')
        original = {identity: normalized(row) for identity, row in placements.items()}
        connection.execute('UPDATE notebook_objects SET boardPayload=? WHERE id=?',
                           (json.dumps(document, ensure_ascii=False), object_id))
        replace_database(connection, target, remote)

        open_object_index()
        ui.tap_when_ready(OBJECT)
        order(TASKS)
        ui.snapshot('before', expected_package=ui.PACKAGE, required_text=TASKS[2])

        def move_up(capture=None):
            menu_from_card(TASKS[2])
            ui.tap_when_ready('На позицию выше')
            order([TASKS[0], TASKS[2], TASKS[1]])
            if capture:
                ui.snapshot(capture, expected_package=ui.PACKAGE, required_text='Порядок очереди изменён')

        move_up('moved')
        ui.tap_when_ready('Отменить')
        order(TASKS)
        ui.snapshot('undo', expected_package=ui.PACKAGE, required_text=TASKS[2])
        move_up()
        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        with closing(running.copy_database(root / 'reopened')[0]) as saved:
            require_schema(saved, 23)
            assert saved.execute('PRAGMA quick_check').fetchone() == ('ok',)
            after, _ = board_and_notes(saved, object_id)
        positions = {identity: normalized(row) for identity, row in after['board']['placements'].items()}
        assert positions[first] == original[first] and positions[second] == original[second]
        assert positions[third]['position'] == (11 if adjacent else 0) and positions[third]['columnId'] == queue_id
        if adjacent:
            assert '' < positions[third]['queueRank'] < 'k'
        else:
            assert positions[third]['queueRank'] == RANK_PREFIX+'2'
        assert positions[third]['revision'] != original[third]['revision']
        open_object_index()
        ui.tap_when_ready(OBJECT)
        order([TASKS[0], TASKS[2], TASKS[1]])
        ui.snapshot('reopened', expected_package=ui.PACKAGE, required_text=TASKS[2])
    report = {'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'adjacent': adjacent,
              'moved': True, 'undo': True, 'persisted_reopened': True, 'unchanged_neighbors': True,
              'rank_length': len(positions[third]['queueRank'])}
    (output / 'dense-queue-result.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--adjacent', action='store_true')
    args = parser.parse_args()
    try:
        run(args.apk, args.schema, args.output, args.adjacent)
    finally:
        ui.adb('shell', 'wm', 'size', 'reset')
        ui.adb('shell', 'wm', 'density', 'reset')
