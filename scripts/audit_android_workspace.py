"""Audit live workspace navigation, queue gestures and Room persistence on an emulator."""

import argparse
from contextlib import closing
import hashlib
import itertools
import json
from pathlib import Path
import random
import tempfile

from corrective_release_binding import require_schema
from drawing_input_probe import DrawingInput
from release_notebook_board_probe import menu_from_card, set_screen, start_notes
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_workspace_probe import (
    OBJECT, TASKS, matching_control, open_object_index, order, seed,
)
from timed_cases import measure


def tap_node(node):
    x0, y0, x1, y1 = ui.bounds(node)
    ui.adb('shell', 'input', 'tap', (x0 + x1) // 2, (y0 + y1) // 2)


def exact_rows(connection, object_id):
    payload, = connection.execute('SELECT boardPayload FROM notebook_objects WHERE id = ?', (object_id,)).fetchone()
    return json.loads(payload)['board']['placements']


def scenario(output, schema, seed_number, kind, capture):
    randomizer = random.Random(seed_number)
    viewport = randomizer.choice([(400, 1000), (540, 1000), (748, 1050), (945, 1080)])
    count = randomizer.choice([25, 73, 127, 249])
    set_screen(*viewport, 200)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    with tempfile.TemporaryDirectory(prefix='notels-audit-workspace-') as path:
        folder = Path(path)
        object_id, members, queue = seed(schema, folder / 'input', extra_objects=count)
        open_object_index()
        if kind == 'queue_and_undo':
            ui.tap_when_ready(OBJECT)
            order(TASKS)
            menu_from_card(TASKS[2])
            ui.tap_when_ready('В начало очереди')
            order([TASKS[2], TASKS[0], TASKS[1]])
            if capture:
                ui.snapshot(f'{kind}-{seed_number}-moved', expected_package=ui.PACKAGE, required_text=TASKS[2])
            rollback = seed_number % 2 == 0
            if rollback:
                ui.tap_when_ready('Отменить')
                order(TASKS)
            ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
            with closing(running.copy_database(folder / 'persisted')[0]) as connection:
                assert connection.execute('PRAGMA quick_check').fetchone() == ('ok',)
                require_schema(connection, 23)
                placements = exact_rows(connection, object_id)
                notes = dict(connection.execute('SELECT syncId, title FROM notes WHERE title IN (?, ?, ?)', TASKS))
                assert set(placements) == members == set(notes)
                assert all(values['columnId'] == queue for values in placements.values())
                ordered = [notes[identity] for identity in sorted(placements, key=lambda identity:
                    (placements[identity]['position'], placements[identity].get('queueRank', ''), identity))]
                assert ordered == (TASKS if rollback else [TASKS[2], TASKS[0], TASKS[1]])
        else:
            ui.tap_when_ready('Все задачи блокнота')
            expected = f'Warehouse {count} task 12'
            root = ui.wait_for_control(expected)
            tap_node(matching_control(root, expected, 'Переместить в объект'))
            ui.tap_when_ready('Поиск объектов')
            target = randomizer.randint(1, count - 1)
            title = f'Warehouse {target:02d}'
            ui.adb('shell', 'input', 'text', f'warehouse%s{target:02d}')
            ui.wait_for_control(title)
            if capture:
                ui.snapshot(f'{kind}-{seed_number}-search', expected_package=ui.PACKAGE, required_text=title)
            ui.tap_when_ready(title)
            ui.wait_for_control(expected)
            ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
            with closing(running.copy_database(folder / 'persisted')[0]) as connection:
                assert connection.execute('PRAGMA quick_check').fetchone() == ('ok',)
                require_schema(connection, 23)
                actual = connection.execute(
                    'SELECT o.name FROM notes n JOIN notebook_object_assignments a '
                    'ON a.noteSyncId=n.syncId AND a.notebookId=n.notebookId JOIN notebook_objects o '
                    'ON o.id=a.objectId AND o.notebookId=a.notebookId WHERE n.title=?', (expected,)
                ).fetchall()
                assert actual == [(title,)], f'expected moved task in {title}, got {actual}'
                assert connection.execute('SELECT count(*) FROM notes').fetchone() == (12 * count + len(TASKS),)
    return f'passed_{count}_extra_objects'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', required=True, type=Path)
    parser.add_argument('--apk-sha256', required=True)
    parser.add_argument('--source', required=True)
    parser.add_argument('--schema', required=True, type=Path)
    parser.add_argument('--seconds', required=True, type=int)
    parser.add_argument('--seed-base', type=int, default=20261202)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(exist_ok=True, parents=True)
    ui.OUT = output
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert digest == args.apk_sha256
    ui.root_device()
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api in (28, 35) and args.seconds > 0
    ui.adb('install', '-r', args.apk)
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    start = args.seed_base + api * 1000
    cases = ('queue_and_undo', 'assignment_search')

    def work():
        for index, seed_number in enumerate(itertools.count(start)):
            for kind in cases:
                yield (kind, seed_number, lambda: scenario(output, args.schema, seed_number, kind, capture=index % 10 == 0))
    try:
        active = measure(work(), args.seconds * 1_000_000_000, output / 'intervals.jsonl', args.source,
                         f'Android API {api} · native workspace · APK {digest}')
    finally:
        ui.adb('shell', 'wm', 'size', 'reset')
        ui.adb('shell', 'wm', 'density', 'reset')
    result = {'api': api, 'apk_sha256': digest, 'source': args.source, 'target_s': args.seconds,
              'active_ns': active, 'first_seed': start, 'checks': cases}
    (output / 'result.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps(result))


if __name__ == '__main__':
    main()
