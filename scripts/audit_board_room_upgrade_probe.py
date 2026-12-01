"""Open a compiler-exported Room 21 library in the real Room 22 Android candidate."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import sqlite3

from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


LEGACY_NOTE = 'Original Room 21 note'
LEGACY_BODY = 'Part of an existing notebook library'
LEGACY_CHILD = 'Existing subtask from Room 21'
MOVED = 'Existing notebook column'
DRAWING = json.dumps({'version': 1, 'height': 7500, 'strokes': [
    {'id': 'legacy-drawing-stroke', 'points': [{'x': 810, 'y': 720}, {'x': 4400, 'y': 5200}],
     'color': 0xff2457c5, 'width': 60},
]}, separators=(',', ':'))


def create_room21(filename, schema):
    profile = json.loads(schema.read_text())['database']
    assert profile['version'] == 21
    connection = sqlite3.connect(filename)
    connection.execute('PRAGMA foreign_keys=ON')
    for entity in profile['entities']:
        table = entity['tableName']
        connection.execute(entity['createSql'].replace('${TABLE_NAME}', table))
        for index in entity['indices']:
            connection.execute(index['createSql'].replace('${TABLE_NAME}', table))
    for query in profile['setupQueries']:
        connection.execute(query)
    connection.execute('PRAGMA user_version=21')
    return connection


def verify(apk, new_schema, output):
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
    fixture = output / 'fixture-before'
    connection, remote, destination = running.copy_database(fixture)
    connection.close()
    original_id = board.new_id()
    try:
        legacy = fixture / 'room21.db'
        connection = create_room21(legacy, new_schema.with_name('21.json'))
        owner = running.insert(connection, 'notebooks', {'syncId': '', 'name': board.WORK})
        note = running.insert(connection, 'notes', {'syncId': original_id, 'notebookId': owner,
            'title': LEGACY_NOTE, 'content': LEGACY_BODY, 'createdAt': 1_764_000_000_000, 'updatedAt': 1_764_000_000_010})
        task = running.insert(connection, 'notes', {'syncId': '', 'notebookId': owner,
            'title': board.TASK, 'isTask': 1, 'taskElapsedMillis': 3_600_000, 'createdAt': 1_764_000_000_000})
        running.insert(connection, 'note_drawings', {'noteId': note, 'data': DRAWING, 'byteCount': len(DRAWING.encode())})
        running.insert(connection, 'note_subtasks', {'noteId': task, 'id': 'legacy-child', 'position': 0,
            'text': LEGACY_CHILD, 'completed': 0, 'elapsedMillis': 12_500, 'countdownMillis': 0})
        assert connection.execute('PRAGMA integrity_check').fetchone() == ('ok',)
        replace_database(connection, legacy, remote)
    finally:
        shutil.rmtree(fixture)

    board.start_notes()
    board.enter_board()
    ui.wait_for_control(LEGACY_NOTE)
    ui.snapshot('migrated-room21-board', expected_package=ui.PACKAGE, required_text=LEGACY_NOTE)
    ui.tap_when_ready(board.TASK)
    ui.wait_for_control(LEGACY_CHILD)
    ui.wait_for_control('1ч00м')
    ui.snapshot('migrated-room21-task', expected_package=ui.PACKAGE, required_text='1ч00м')
    ui.tap_when_ready('Закрыть карточку')

    def wait_for_board():
        return ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, LEGACY_NOTE)
                                and not ui.match_path(root, 'Закрыть карточку'), description='the same migrated board')

    wait_for_board()
    ui.tap_when_ready(LEGACY_NOTE)
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Закрыть карточку')
                     and any(node.get('text') == LEGACY_NOTE and node.get('class') == 'android.widget.EditText'
                             for node in root.iter()), description='the original note opens in the card editor')
    root = ui.wait_for_control('Полотно рисунка')
    ui.snapshot('migrated-room21-drawing', expected_package=ui.PACKAGE, required_text=LEGACY_NOTE)
    left, top, right, bottom = ui.bounds(ui.match_path(root, 'Полотно рисунка')[-1])
    center = (left + right) // 2
    ui.adb('shell', 'input', 'swipe', center, bottom - 25, center, top + 12, 340)
    ui.wait_for_root(ui.PACKAGE, lambda root: any(node.get('text') == LEGACY_BODY
                     and node.get('class') == 'android.widget.EditText' and ui.bounds(node)
                     for node in root.iter()), description='the original editable body below its wider drawing')
    ui.snapshot('migrated-room21-body', expected_package=ui.PACKAGE, required_text=LEGACY_BODY)
    ui.tap_when_ready('Закрыть карточку')
    wait_for_board()
    ui.tap_when_ready('Колонка')
    ui.tap_when_ready('Название')
    ui.adb('shell', 'input', 'text', MOVED.replace(' ', '%s'))
    ui.tap_when_ready('Сохранить')
    ui.wait_for_control(MOVED)
    board.menu_from_card(board.TASK)
    ui.tap_when_ready('Перенести в…')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Перенести в…') and ui.match_path(root, MOVED),
                     description='move target in the board dialog')
    ui.tap_when_ready(MOVED)
    board.verify_placement(board.TASK, MOVED)
    ui.snapshot('migrated-room21-card-moved', expected_package=ui.PACKAGE, required_text=MOVED)

    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    after = output / 'fixture-after'
    connection, _, _ = running.copy_database(after)
    try:
        profile = json.loads(new_schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (22,)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        assert connection.execute('PRAGMA foreign_key_check').fetchone() is None
        assert connection.execute('SELECT syncId,title,content,notebookId FROM notes WHERE id=?', (note,)).fetchone() == (original_id, LEGACY_NOTE, LEGACY_BODY, owner)
        dynamic_id, elapsed = connection.execute('SELECT syncId,taskElapsedMillis FROM notes WHERE id=?', (task,)).fetchone()
        assert len(dynamic_id) == 36 and elapsed == 3_600_000
        assert connection.execute('SELECT data FROM note_drawings WHERE noteId=?', (note,)).fetchone() == (DRAWING,)
        assert connection.execute('SELECT elapsedMillis,text FROM note_subtasks WHERE noteId=?', (task,)).fetchone() == (12_500, LEGACY_CHILD)
        payload = connection.execute('SELECT payload FROM object_boards WHERE notebookId=?', (owner,)).fetchone()
        data = json.loads(payload[0])['board']
        placement = data['placements'][dynamic_id]['columnId']
        assert data['columns'][placement]['name'] == MOVED
    finally:
        connection.close()
        shutil.rmtree(after)
    (output / 'board-room-upgrade-result.json').write_text(json.dumps({
        'status': 'success', 'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
        'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'opened_room_version': 21, 'migrated_room_version': 22,
        'room_identity': profile['identityHash'], 'legacy_ids_repaired': True, 'document_and_drawing_kept': True,
        'legacy_subtask_and_elapsed_time_kept': True, 'moved_existing_card_into_new_column': True,
    }, ensure_ascii=False, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    options = parser.parse_args()
    try:
        verify(options.apk, options.schema_json, options.output)
    except Exception as failure:
        (options.output / 'room-upgrade-crash-log.txt').write_text(ui.adb('logcat', '-b', 'crash', '-d', '-v', 'brief'))
        details = {'type': type(failure).__name__, 'message': str(failure)}
        try:
            ui.snapshot('room-upgrade-failure')
        except Exception as capture_error:
            details['capture_error'] = str(capture_error)
        (options.output / 'room-upgrade-failure.json').write_text(json.dumps(details, indent=2) + '\n')
        raise


if __name__ == '__main__':
    main()
