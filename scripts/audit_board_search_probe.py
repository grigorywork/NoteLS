"""Verify literal Board search across note and task body text, plus keyboard dismissal."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil

from audit_board_edge_probe import ime_is
from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database

NOTE = 'Memo containing exact marker'
SIMILAR = 'Memo containing similar marker'
MARKER = 'Needle%_end'


def editable(root, text):
    return any(node.get('text') == text and node.get('class') == 'android.widget.EditText' and ui.bounds(node)
               for node in root.iter())


def run(apk, schema, output):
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
    board.set_screen(900, 1450, 270)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    profile = json.loads(schema.read_text())['database']
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        base = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        other = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.SECOND})
        for title, body, is_task, site in [
                (board.TASK, f'Underlying task details {MARKER}', 1, base),
                (NOTE, f'Memo body matching {MARKER.lower()}', 0, base),
                (SIMILAR, 'Nondocument NeedleOther_end', 0, base),
                (board.SECOND_NOTE, f'Other notebook with {MARKER}', 0, other)]:
            running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': site, 'title': title,
                                                 'content': body, 'isTask': is_task})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    board.start_notes()
    board.enter_board()
    ui.wait_for_control(SIMILAR)
    ui.tap_when_ready('Поиск заметок')
    ui.wait_for_control('Поиск')
    running.wait(lambda: ime_is(True), 'Opening Board search must focus it and show the actual IME')
    ui.adb('shell', 'input', 'text', MARKER)
    def matches(root):
        return editable(root, MARKER) and ui.match_path(root, NOTE) and ui.match_path(root, board.TASK) and \
            not ui.match_path(root, SIMILAR) and not ui.match_path(root, board.SECOND_NOTE)
    ui.wait_for_root(ui.PACKAGE, matches, description='Board search applies a literal marker to title and underlying body')
    ui.snapshot('board-search-literal', expected_package=ui.PACKAGE, required_text=NOTE)
    ui.adb('shell', 'input', 'swipe', 3, 780, 190, 780, 210)
    running.wait(lambda: ime_is(False), 'First edge back should hide the active Board-search IME')
    ui.wait_for_root(ui.PACKAGE, matches, description='keyboard Back retains board and search text')
    ui.tap_when_ready('Закрыть поиск')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, SIMILAR) and not editable(root, MARKER) and
                     not ui.match_path(root, 'Закрыть поиск'), description='Board search closes and all same-notebook cards return')
    ui.snapshot('board-search-closed', expected_package=ui.PACKAGE, required_text=SIMILAR)
    ui.tap_when_ready(NOTE)
    ui.wait_for_control('Закрыть карточку')
    ui.tap_when_ready('Вставить')
    ui.tap_when_ready('Блокнот')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, board.SECOND) and ui.match_path(root, 'Без блокнота'),
                     description='the original editor offers a real second notebook')
    ui.tap_when_ready(board.SECOND)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Блокнот') or ui.match_path(root, 'Закрыть карточку'),
                            description='note remains in its editor after assignment')
    if not ui.match_path(root, 'Закрыть карточку'):
        ui.adb('shell', 'input', 'keyevent', 'BACK')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Закрыть карточку') and ui.match_path(root, board.SECOND),
                     description='open card now belongs to the selected notebook')
    ui.tap_when_ready('Закрыть карточку')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, SIMILAR) and not ui.match_path(root, NOTE),
                     description='assigned note no longer appears on its source board')
    ui.tap_when_ready(board.WORK)
    ui.tap_when_ready(board.SECOND)
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, NOTE) and ui.match_path(root, board.SECOND_NOTE),
                     description='preserved note opens on its destination notebook board')
    ui.snapshot('note-assigned-to-second-notebook', expected_package=ui.PACKAGE, required_text=NOTE)
    root = ui.wait_for_control('Аналитика')
    controls = [node for node in root.iter() if node.get('content-desc') == 'Аналитика' and ui.bounds(node)]
    assert len(controls) == 1, 'Expected one existing Analytics entry point in Board mode'
    board.click(controls[0])
    ui.wait_for_control('Сводка')
    ui.wait_for_control('Всего записей')
    ui.snapshot('existing-analytics-opened-from-board', expected_package=ui.PACKAGE, required_text='Аналитика')
    ui.tap_when_ready('Назад')
    root = ui.wait_for_root(ui.PACKAGE, lambda tree: ui.match_path(tree, board.SECOND) and ui.match_path(tree, NOTE)
                           and not ui.match_path(tree, 'Сводка'), description='analytics returns to the selected notebook')
    restored_as_board = bool(ui.match_path(root, 'Без колонки') and ui.match_path(root, 'Колонка'))
    ui.snapshot('notebook-after-analytics', expected_package=ui.PACKAGE, required_text=NOTE)
    result = {'status': 'success' if restored_as_board else 'failure', 'api': sdk, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'search_preserves_literal_punctuation': True, 'matches_underlying_task_body': True,
              'first_edge_only_hides_ime': True, 'other_notebook_remains_excluded': True,
              'single_existing_analytics_entry': True, 'same_notebook_board_after_analytics': restored_as_board,
              'note_moves_to_other_notebook_through_existing_editor': True}
    (output / 'board-search-result.json').write_text(json.dumps(result, indent=2) + '\n')
    assert restored_as_board, 'Analytics returns to the notebook list instead of the selected Board workspace'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        run(args.apk, args.schema_json, args.output)
    except BaseException as error:
        (args.output / 'board-search-failure.json').write_text(json.dumps({'type': type(error).__name__, 'message': str(error)}, ensure_ascii=False))
        try:
            ui.snapshot('board-search-failure')
        except Exception as capture_error:
            print('Could not capture search failure:', capture_error)
        raise


if __name__ == '__main__':
    main()
