"""Check that a non-primary compared notebook observes its own real deadline boundary."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import time

from live_hierarchy_probe import LiveHierarchy
from audit_board_load_probe import checkbox_by_label
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


PRIMARY = 'Deadline audit primary notebook'
SECONDARY = 'Deadline audit second notebook'
PRIMARY_NOTE = 'No deadline on primary board'
SECONDARY_TASK = 'Deadline only on compared board'


def current_ms():
    return int(ui.adb('shell', 'date', '+%s').strip()) * 1_000


def deadline_label(root, word):
    path = ui.match_path(root, SECONDARY_TASK)
    if path:
        for ancestor in reversed(path):
            if any(node.get('text','').startswith(word + ':') and ui.bounds(node) for node in ancestor.iter()):
                return True
    return False


def verify(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(1500, 1050, 160)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    try:
        profile = json.loads(schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        reported = connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()
        assert reported == (profile['identityHash'],)
        first = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': PRIMARY})
        second = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': SECONDARY})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'title': PRIMARY_NOTE, 'notebookId': first})
        expires = current_ms() + 55_000
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'title': SECONDARY_TASK, 'notebookId': second,
                                              'isTask': 1, 'taskDueAt': expires})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    board.start_notes()
    ui.tap_when_ready('Доска')
    ui.tap_when_ready('Выбрать блокнот')
    ui.tap_when_ready(PRIMARY)
    ui.wait_for_control(PRIMARY_NOTE)
    ui.tap_when_ready(PRIMARY)
    ui.tap_when_ready('Сравнить блокноты')
    modal = ui.wait_for_root(ui.PACKAGE, lambda root: checkbox_by_label(root, SECONDARY) is not None,
                             description='comparison checkbox beside the second notebook')
    checkbox = checkbox_by_label(modal, SECONDARY)
    assert checkbox.get('checked') == 'false'
    board.click(checkbox)
    ui.tap_when_ready('Сравнить')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, PRIMARY_NOTE) and deadline_label(root, 'Срок'),
                     description='comparison initially shows a future deadline only in the second notebook')
    assert current_ms() < expires, 'Test must capture before the natural deadline'
    ui.snapshot('second-board-before-deadline', expected_package=ui.PACKAGE, required_text='Срок:')
    pending_sleep = (expires + 1_000 - current_ms()) / 1_000
    assert 0 < pending_sleep < 56
    time.sleep(pending_sleep)
    assert current_ms() >= expires
    try:
        ui.wait_for_root(ui.PACKAGE, lambda root: deadline_label(root, 'Просрочено'),
                         description='second notebook reaches its own deadline without navigation')
        outcome = 'success'
    except AssertionError:
        actual = ui.wait_for_root(ui.PACKAGE, lambda root: deadline_label(root, 'Срок'),
                                  description='the same compared task remains shown as upcoming')
        assert ui.match_path(actual, PRIMARY_NOTE)
        outcome = 'failure'
    ui.snapshot('second-board-after-deadline', expected_package=ui.PACKAGE, required_text=SECONDARY_TASK)
    result = {'status': outcome, 'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
              'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'natural_deadline_ms': expires, 'observed_after_ms': current_ms(),
              'compared_board_deadline_refreshed': outcome == 'success'}
    (output / 'board-compare-deadline-result.json').write_text(json.dumps(result, indent=2) + '\n')
    assert outcome == 'success', 'The second board did not refresh a passed deadline while the comparison remained open'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    args = parser.parse_args()
    verify(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
