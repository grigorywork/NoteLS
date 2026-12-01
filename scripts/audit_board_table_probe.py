"""Exercise the full table editor from within a real NoteLS board card."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil

from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database

FIRST = 'Cell from board'
SECOND = 'Second preserved cell'


def editable(root, text):
    return any(node.get('text') == text and node.get('class') == 'android.widget.EditText' and ui.bounds(node)
               for node in root.iter())


def open_card():
    board.start_notes()
    board.enter_board()
    ui.tap_when_ready(board.NOTE)
    ui.wait_for_control('Закрыть карточку')
    ui.tap_when_ready('Дополнительные инструменты')
    ui.tap_when_ready('Таблица')


def enter_cell(row, column, value):
    label = f'Строка {row}, столбец {column}'
    root = ui.wait_for_control(label)
    cell = ui.match_path(root, label)[-1]
    assert cell.get('class') == 'android.widget.EditText', (label, cell.attrib)
    board.click(cell)
    ui.adb('shell', 'input', 'text', value.replace(' ', '%s'))
    ui.wait_for_root(ui.PACKAGE, lambda root: editable(root, value), description='actual editable table cell contains its new value')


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
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    profile = json.loads(schema.read_text())['database']
    note_identity = board.new_id()
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        owner = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        running.insert(connection, 'notes', {'syncId': note_identity, 'notebookId': owner,
                                             'title': board.NOTE, 'content': board.BODY,
                                             'createdAt': 1_764_000_000_000})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': owner,
                                             'title': board.TASK, 'isTask': 1})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)

    open_card()
    ui.wait_for_control('Новая таблица')
    ui.tap_when_ready('Добавить')
    ui.wait_for_control('Закрыть таблицу')
    enter_cell(1, 1, FIRST)
    ui.tap_when_ready('Оформление текста')
    ui.tap_when_ready('Жирный')
    ui.wait_for_root(ui.PACKAGE, lambda root: (path := ui.match_path(root, 'Жирный')) and
                      any(node.get('checkable') == 'true' and node.get('checked') == 'true' for node in path),
                      description='the selected table cell has bold formatting')
    ui.adb('shell', 'input', 'keyevent', 'BACK')
    ui.wait_for_control('Закрыть таблицу')
    enter_cell(2, 3, SECOND)
    ui.snapshot('board-created-table', expected_package=ui.PACKAGE, required_text=FIRST)
    ui.tap_when_ready('Закрыть таблицу')
    ui.wait_for_control('Закрыть карточку')
    ui.tap_when_ready('Закрыть карточку')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, board.NOTE) and ui.match_path(root, 'Без колонки')
                     and not ui.match_path(root, 'Закрыть карточку'), description='return to the same Board after saving table')
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-saved'
    connection, _, _ = running.copy_database(fixture)
    try:
        saved = connection.execute('SELECT title,content,notebookId,tablesData,createdAt FROM notes WHERE syncId=?', (note_identity,)).fetchone()
        assert saved[:3] == (board.NOTE, board.BODY, owner) and saved[4] == 1_764_000_000_000
        document = json.loads(saved[3])
        assert document['version'] == 2 and len(document['blocks']) == 1
        table = document['blocks'][0]
        assert len(table['cells']) == 3 and all(len(row) == 3 for row in table['cells'])
        assert table['cells'][0][0] == FIRST and table['cells'][1][2] == SECOND
        assert {'row': 0, 'column': 0, 'values': {'BOLD': '1'}} in table['styles']
        saved_sha = hashlib.sha256(saved[3].encode()).hexdigest()
    finally:
        connection.close()
        shutil.rmtree(fixture)
    open_card()
    ui.tap_when_ready('Таблица 3 × 3 · 1')
    ui.wait_for_root(ui.PACKAGE, lambda root: editable(root, FIRST) and editable(root, SECOND) and
                     ui.match_path(root, 'Закрыть таблицу'), description='both table values survive reopening the same card')
    ui.snapshot('board-reopened-table', expected_package=ui.PACKAGE, required_text=FIRST)
    result = {'status': 'success', 'api': sdk, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'table_sha256': saved_sha, 'original_note_preserved': True, 'new_table_cells_persisted': True,
              'table_bold_persisted': True, 'reopened_same_note': True}
    (output / 'board-table-result.json').write_text(json.dumps(result, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        run(args.apk, args.schema_json, args.output)
    except BaseException as error:
        (args.output / 'board-table-failure.json').write_text(json.dumps({'type': type(error).__name__, 'message': str(error)}, ensure_ascii=False))
        try:
            ui.snapshot('board-table-failure')
        except Exception as capture_error:
            print('Could not capture Board table failure:', capture_error)
        raise


if __name__ == '__main__':
    main()
