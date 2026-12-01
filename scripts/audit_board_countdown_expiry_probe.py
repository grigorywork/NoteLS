"""Observe a real countdown expire after the same task is moved to another column."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
from time import sleep

from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


def current_ms():
    return int(ui.adb('shell', 'date', '+%s').strip()) * 1_000


def task_has_labels(root, *labels):
    path = ui.match_path(root, board.TASK)
    if not path:
        return False
    for ancestor in reversed(path):
        if all(ui.match_path(ancestor, label) for label in labels):
            return True
    return False


def run(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    sdk = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(1500, 1050, 160)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    database = output / 'fixture-db'
    connection, remote, destination = running.copy_database(database)
    profile = json.loads(schema.read_text())['database']
    owner_identity = board.new_id()
    task_identity = board.new_id()
    destination_identity = board.new_id()
    starts = current_ms()
    expires = starts + 55_000
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        owner = running.insert(connection, 'notebooks', {'syncId': owner_identity, 'name': board.WORK})
        running.insert(connection, 'notes', {'syncId': task_identity, 'title': board.TASK, 'notebookId': owner,
            'isTask': 1, 'taskTimerStartedAt': starts, 'taskCountdownMillis': 55_000, 'taskCountdownEndAt': expires})
        payload = {'version': 1, 'board': {'columns': {destination_identity: {'id': destination_identity,
                   'name': board.ACTIVE, 'position': 0, 'revision': {'counter': 1, 'replicaId': board.new_id()}, 'deleted': False}},
                   'placements': {}}}
        running.insert(connection, 'object_boards', {'notebookId': owner, 'payload': json.dumps(payload, ensure_ascii=False)})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(database)

    board.start_notes()
    board.enter_board()
    ui.wait_for_root(ui.PACKAGE, lambda root: task_has_labels(root, 'Таймер идёт', 'Секундомер работает'),
                     description='both clocks remain running in the original task')
    board.menu_from_card(board.TASK)
    ui.tap_when_ready('Перенести в…')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Перенести в…') and ui.match_path(root, board.ACTIVE),
                     description='actual move targets')
    ui.tap_when_ready(board.ACTIVE)
    board.verify_placement(board.TASK, board.ACTIVE)
    ui.wait_for_root(ui.PACKAGE, lambda root: task_has_labels(root, 'Таймер идёт', 'Секундомер работает'),
                     description='same two clocks remain active after moving')
    assert current_ms() < expires
    ui.snapshot('board-task-before-real-expiry', expected_package=ui.PACKAGE, required_text=board.TASK)
    delay = (expires + 1_000 - current_ms()) / 1_000
    assert 0 < delay < 56
    sleep(delay)
    ui.wait_for_root(ui.PACKAGE, lambda root: task_has_labels(root, 'Время вышло', 'Секундомер работает'),
                     description='the moved task reports timer expiration and its stopwatch continues')
    board.verify_placement(board.TASK, board.ACTIVE)
    ui.snapshot('board-task-after-real-expiry', expected_package=ui.PACKAGE, required_text='Время вышло')
    checked = current_ms()
    assert checked >= expires
    result = {'status': 'success', 'api': sdk, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'stopwatch_and_countdown_survived_move': True, 'countdown_expired_without_navigation': True,
              'stopwatch_continued_after_countdown': True, 'natural_expiry_ms': expires, 'captured_ms': checked}
    (output / 'board-countdown-expiry-result.json').write_text(json.dumps(result, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        run(args.apk, args.schema_json, args.output)
    except BaseException as error:
        (args.output / 'board-countdown-expiry-failure.json').write_text(json.dumps({'type': type(error).__name__, 'message': str(error)}, ensure_ascii=False))
        try:
            ui.snapshot('board-countdown-expiry-failure')
        except Exception as capture_error:
            print('Could not capture countdown failure:', capture_error)
        raise


if __name__ == '__main__':
    main()
