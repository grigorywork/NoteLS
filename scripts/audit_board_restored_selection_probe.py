"""Check that Android process recreation resumes the same selected notebook board."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil

from live_hierarchy_probe import LiveHierarchy
import release_editor_dates_probe as dates
from release_editor_peer_save_probe import task_id
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


def actual_app_task(output, caption):
    report = ui.adb('shell', 'dumpsys', 'activity', 'activities')
    (output / (caption + '-activities.txt')).write_text(report)
    return task_id(report)


def same_selected_board(root):
    return ui.match_path(root, board.TASK) and ui.match_path(root, 'Без колонки') and ui.match_path(root, board.WORK)


def reset_to_picker(root):
    return ui.match_path(root, 'Выбрать блокнот') and not ui.match_path(root, board.TASK)


def run(apk, schema, output, mode):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    sdk = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert sdk == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(1100, 1300, 200)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    profile = json.loads(schema.read_text())['database']
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        selected_identity = board.new_id()
        selected = running.insert(connection, 'notebooks', {'syncId': selected_identity, 'name': board.WORK})
        other = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.SECOND})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': selected, 'title': board.TASK, 'isTask': 1})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': other, 'title': board.SECOND_NOTE})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    board.start_notes()
    board.enter_board()
    ui.wait_for_root(ui.PACKAGE, same_selected_board, description='original selected notebook is open in Board mode')
    ui.snapshot('selected-board-before-process-death', expected_package=ui.PACKAGE, required_text=board.TASK)
    task = actual_app_task(output, 'before-process')
    old_pid = running.process_id()
    assert re.fullmatch(r'\d+', old_pid)
    resolution = ui.adb('shell', 'cmd', 'package', 'resolve-activity', '--brief', '-a',
                        'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
    home = re.findall(r'([\w.]+)/[\w.$]+', resolution)[-1]
    ui.adb('shell', 'input', 'keyevent', 'HOME')
    ui.wait_for_root(home, lambda root: True, description='launcher before ordinary app process death')
    ui.adb('shell', 'kill', '-9', old_pid)
    running.wait(lambda: not running.process_id(), 'Board process did not die')
    running.wait(lambda: dates.old_process_record_absent(old_pid), 'Android still reports the old process instance')
    ui.wait_for_root(home, lambda root: True, description='launcher remains foreground before task focus')
    if mode != 'unchanged':
        fixture = output / 'fixture-restored'
        connection, remote, destination = running.copy_database(fixture)
        try:
            if mode == 'reused-local-id':
                row = connection.execute('UPDATE notebooks SET syncId=? WHERE id=? AND syncId=?',
                                         (board.new_id(), selected, selected_identity))
                assert row.rowcount == 1
                row = connection.execute('UPDATE notes SET title=?,content=? WHERE notebookId=?',
                                         ('Replacement notebook task', 'Document of a different notebook', selected))
                assert row.rowcount == 1
            else:
                row = connection.execute('UPDATE notebooks SET isProtected=1 WHERE id=? AND syncId=?',
                                         (selected, selected_identity))
                assert row.rowcount == 1
            replace_database(connection, destination, remote)
        finally:
            shutil.rmtree(fixture)
    focus = ui.adb('shell', 'am', 'task', 'focus', task)
    (output / 'resume-existing-task.txt').write_text(focus)
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Доска'), description='Board screen is recreated')
    if mode == 'unchanged':
        try:
            ui.wait_for_root(ui.PACKAGE, same_selected_board, description='restored board contains its original notebook and task')
            outcome = True
        except AssertionError:
            ui.wait_for_root(ui.PACKAGE, reset_to_picker, description='restored Board stayed at the empty notebook picker')
            outcome = False
    else:
        def safe(root):
            return reset_to_picker(root) and all(not ui.match_path(root, forbidden) for forbidden in (
                'Replacement notebook task', 'Document of a different notebook', board.TASK,
            ))
        ui.wait_for_root(ui.PACKAGE, safe, description='a changed or protected notebook is not restored as a readable board')
        outcome = True
    assert actual_app_task(output, 'after-process') == task
    new_pid = running.process_id()
    assert re.fullmatch(r'\d+', new_pid) and old_pid != new_pid
    ui.snapshot('selected-board-after-process-death', expected_package=ui.PACKAGE)
    result = {'status': 'success' if outcome else 'failure', 'api': sdk,
              'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'same_task': task, 'old_pid': old_pid, 'new_pid': new_pid, 'mode': mode,
              'original_selected_notebook_restored': outcome if mode == 'unchanged' else False,
              'stale_or_protected_selection_hidden': outcome if mode != 'unchanged' else None}
    (output / 'board-restored-selection-result.json').write_text(json.dumps(result, indent=2) + '\n')
    assert outcome, 'The same Android task restored Board mode without its original selected notebook'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--mode', choices=['unchanged', 'reused-local-id', 'protected'], default='unchanged')
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output, args.mode)


if __name__ == '__main__':
    main()
