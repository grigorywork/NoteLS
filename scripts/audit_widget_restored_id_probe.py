"""Verify a widget-opened editor binds the note identity across process recreation."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import time

from live_hierarchy_probe import LiveHierarchy
import release_editor_dates_probe as dates
from release_editor_peer_save_probe import task_id
import release_home_system_back_probe as edge
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


TITLE = 'Original widget editor fixture'
BODY = 'Widget editor initial content'
REPLACEMENT_TITLE = 'Different note after restore'
REPLACEMENT_BODY = 'Restored under the same local row ID'


def editable(root, title):
    return any(node.get('text') == title and node.get('class') == 'android.widget.EditText' and ui.bounds(node)
               for node in root.iter())


def stage_fixture(folder, schema, mutation):
    connection, remote, destination = running.copy_database(folder)
    try:
        profile = json.loads(schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        reported = connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()
        assert reported == (profile['identityHash'],)
        result = mutation(connection)
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(folder)
    return result


def verify(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api == 35
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    original_id = board.new_id()
    replacement_id = board.new_id()
    row = stage_fixture(output / 'fixture-before', schema, lambda conn: running.insert(conn, 'notes', {
        'syncId': original_id, 'title': TITLE, 'content': BODY, 'updatedAt': 100
    }))
    launch = ui.adb('shell', 'am', 'start', '-W', '-n', ui.PACKAGE + '/.MainActivity', '-a',
                    'com.notessync.app.widget.OPEN_NOTE', '--el', 'widgetNoteId', row, '--es', 'widgetNoteSyncId', original_id)
    assert re.search(r'(?m)^Status:\s*ok\s*$', launch), launch
    ui.wait_for_root(ui.PACKAGE, lambda root: editable(root, TITLE), description='actual widget-bound editor before recreation')
    ui.snapshot('widget-editor-before-process-death', expected_package=ui.PACKAGE, required_text=TITLE)
    prior = ui.adb('shell', 'dumpsys', 'activity', 'activities')
    (output / 'before-process-activities.txt').write_text(prior)
    task = task_id(prior)
    old_pid = running.process_id()
    assert re.fullmatch(r'\d+', old_pid)
    resolution = ui.adb('shell', 'cmd', 'package', 'resolve-activity', '--brief', '-a',
                        'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
    home = re.findall(r'([\w.]+)/[\w.$]+', resolution)[-1]
    ui.adb('shell', 'input', 'keyevent', 'HOME')
    ui.wait_for_root(home, lambda root: True, description='launcher before ordinary app process death')
    ui.adb('shell', 'kill', '-9', old_pid)
    running.wait(lambda: not running.process_id(), 'Widget editor process did not die')
    running.wait(lambda: dates.old_process_record_absent(old_pid), 'Android still reports the old process instance')
    ui.wait_for_root(home, lambda root: True, description='launcher stays foreground before restore fixture')

    def replace(conn):
        count = conn.execute('UPDATE notes SET syncId=?,title=?,content=?,updatedAt=? WHERE id=? AND syncId=?',
                             (replacement_id, REPLACEMENT_TITLE, REPLACEMENT_BODY, 200, row, original_id)).rowcount
        assert count == 1, 'Expected exactly one identity to be replaced'
    stage_fixture(output / 'fixture-after', schema, replace)
    focus = ui.adb('shell', 'am', 'task', 'focus', task)
    (output / 'resume-existing-task.txt').write_text(focus)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: editable(root, REPLACEMENT_TITLE) or edge.at_notes(root),
                            description='restored widget editor or return safely to notes')
    time.sleep(.35)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: editable(root, REPLACEMENT_TITLE) or edge.at_notes(root),
                            description='restored destination remains stable')
    after = ui.adb('shell', 'dumpsys', 'activity', 'activities')
    (output / 'after-process-activities.txt').write_text(after)
    new_pid = running.process_id()
    assert task_id(after) == task and re.fullmatch(r'\d+', new_pid) and new_pid != old_pid
    wrong_editor = editable(root, REPLACEMENT_TITLE)
    ui.snapshot('same-task-after-process-death', expected_package=ui.PACKAGE)
    result = {'status': 'failure' if wrong_editor else 'success', 'api': api, 'task_id': task,
              'old_pid': old_pid, 'new_pid': new_pid, 'same_task_and_local_row_number': True,
              'replacement_was_opened_as_an_editor': wrong_editor,
              'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest()}
    (output / 'widget-restored-id-result.json').write_text(json.dumps(result, indent=2) + '\n')
    assert not wrong_editor, 'An already-open widget editor restored a different note with the reused numeric ID'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    options = parser.parse_args()
    verify(options.apk, options.schema_json, options.output)


if __name__ == '__main__':
    main()
