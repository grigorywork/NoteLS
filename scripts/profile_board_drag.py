"""Measure Android frame timing while moving cards with synthetic finger and mouse input."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
from statistics import median, quantiles
import time
from uuid import NAMESPACE_URL, uuid5

from drawing_input_probe import DrawingInput
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


COLUMNS = ('Без колонки', board.ACTIVE, board.SIGNING)


def identifier(name):
    return str(uuid5(NAMESPACE_URL, 'https://notels.test/board-drag/' + name))


def seed(schema, output):
    path = output / 'fixture-db'
    database, remote, destination = running.copy_database(path)
    try:
        expected = json.loads(schema.read_text())['database']
        assert database.execute('PRAGMA user_version').fetchone() == (expected['version'],)
        assert database.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (expected['identityHash'],)
        owner = running.insert(database, 'notebooks', {'syncId': identifier('owner'), 'name': board.WORK})
        task = '00000000-0000-0000-0000-000000000001'
        running.insert(database, 'notes', {'syncId': task, 'notebookId': owner, 'title': board.TASK, 'isTask': 1,
                                          'isPinned': 1, 'updatedAt': 1_800_000_000_000})
        replica = identifier('replica')
        columns = {}
        placements = {}
        background_column = identifier('background')
        columns[background_column] = {'id': background_column, 'name': 'Фон', 'position': 3,
                                      'revision': {'counter': 3, 'replicaId': replica}, 'deleted': False}
        for index, name in enumerate(COLUMNS):
            column_id = identifier(name) if index else None
            if column_id:
                columns[column_id] = {'id': column_id, 'name': name, 'position': index,
                                      'revision': {'counter': index, 'replicaId': replica}, 'deleted': False}
            for number in range(60):
                note = identifier(f'{index}-{number}')
                running.insert(database, 'notes', {'syncId': note, 'notebookId': owner, 'title': f'Card {index}-{number:02d}',
                                                  'isTask': 1, 'updatedAt': number + 20})
                # Persist four neighbours in each destination, including the unassigned lane.
                # A normal append must be visible there when the test returns.
                position = number if number < 4 else (index * 100 + number)
                placement_column = column_id if number < 4 else background_column
                placements[note] = {'noteId': note, 'columnId': placement_column, 'position': position,
                                    'revision': {'counter': 3 + number, 'replicaId': replica}, 'deleted': False}
        running.insert(database, 'object_boards', {'notebookId': owner, 'payload': json.dumps({
            'version': 1, 'board': {'columns': columns, 'placements': placements}
        }, ensure_ascii=False)})
        replace_database(database, destination, remote)
    finally:
        shutil.rmtree(path)


def duration_samples(raw):
    inside = False
    keys = None
    durations = []
    for line in raw.splitlines():
        if line.strip() == '---PROFILEDATA---':
            inside = not inside
            keys = None
            continue
        if not inside:
            continue
        parts = line.strip().rstrip(',').split(',')
        if parts[0] == 'Flags':
            keys = {key: index for index, key in enumerate(parts)}
            assert {'IntendedVsync', 'FrameCompleted'} <= keys.keys(), parts
        elif keys and parts[0] == '0':
            start = int(parts[keys['IntendedVsync']])
            end = int(parts[keys['FrameCompleted']])
            if 0 < start <= end < 2**63 - 1:
                durations.append((end - start) / 1e6)
    return durations


def run(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    input_helper = DrawingInput()
    input_helper.prepare()
    ui.tree = input_helper.tree
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    for setting in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
        ui.adb('shell', 'settings', 'put', 'global', setting, '1.0')
        assert float(ui.adb('shell', 'settings', 'get', 'global', setting).strip()) == 1.0
    board.set_screen(1500, 1050, 160)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    seed(schema, output)
    board.start_notes()
    board.enter_board()
    root = board.verify_placement(board.TASK, COLUMNS[0])
    ui.snapshot('before-drag-frames', expected_package=ui.PACKAGE, required_text=board.TASK)
    measurements = []
    for index, (destination, tool) in enumerate(((COLUMNS[1], 'finger'), (COLUMNS[2], 'mouse'), (COLUMNS[0], 'finger'))):
        start_x, start_y = board.center(root, board.TASK)
        target_x, _ = board.center(root, destination)
        time.sleep(.25)  # Existing finite card-placement animation is settled before resetting graphics counters.
        ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE, 'reset')
        event = input_helper.drag(tool, (start_x, start_y, target_x, start_y), hold=700 if tool == 'finger' else 0)
        raw = ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE, 'framestats')
        (output / f'{index}-{tool}-framestats.txt').write_text(raw)
        try:
            root = board.verify_placement(board.TASK, destination)
        except AssertionError:
            ui.snapshot(f'{index}-{tool}-failed-placement', expected_package=ui.PACKAGE)
            raise
        durations = duration_samples(raw)
        assert len(durations) >= 4, durations
        measurements.append({'destination': destination, 'event': event, 'frames': len(durations),
                             'median_ms': round(median(durations), 3),
                             'p95_ms': round(quantiles(durations, n=20, method='inclusive')[18], 3)})
    ui.snapshot('after-drag-frames', expected_package=ui.PACKAGE, required_text=board.TASK)
    result = {'status': 'success', 'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'fixture_card_count': 181, 'viewport_px': [1500, 1050], 'density_dpi': 160,
              'measurement': 'Android intended vsync to frame completed', 'physical_device': False,
              'moves': measurements}
    (output / 'drag-frames-result.json').write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n')
    print(json.dumps(result, ensure_ascii=False))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
