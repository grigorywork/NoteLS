"""Exercise the approved board controls on a narrow Android screen with enlarged text."""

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


def controls(root, names):
    found = {}
    for name in names:
        path = ui.match_path(root, name)
        if name == 'Доска':
            node = next((entry for entry in root.iter() if entry.get('content-desc') == name and ui.bounds(entry)), None)
        else:
            node = path[-1] if path else None
        if node is None or not ui.bounds(node):
            return None
        left, top, right, bottom = ui.bounds(node)
        if not (0 <= left < right <= 640 and 0 <= top < bottom <= 1480):
            return None
        found[name] = [left, top, right, bottom]
    return found


def wait_controls(names, description):
    root = ui.wait_for_root(ui.PACKAGE, lambda root: controls(root, names) is not None, description=description)
    return controls(root, names)


def verify(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(640, 1480, 320)
    ui.adb('shell', 'settings', 'put', 'system', 'font_scale', '1.4')
    scale = float(ui.adb('shell', 'settings', 'get', 'system', 'font_scale').strip())
    assert scale == 1.4
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    try:
        profile = json.loads(schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        reported = connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()
        assert reported == (profile['identityHash'],)
        owner = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': owner, 'title': board.TASK,
                                              'isTask': 1, 'content': 'Fixture task body'})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    board.start_notes()
    board.enter_board()
    top = wait_controls((board.WORK, 'Поиск заметок', 'Список', 'Доска'), 'compact board toolbar controls stay on screen')
    assert top[board.WORK][2] <= top['Поиск заметок'][0]
    assert top['Поиск заметок'][2] <= top['Список'][0]
    assert top['Список'][2] <= top['Доска'][0]
    ui.snapshot('board-at-320dp-enlarged-font', expected_package=ui.PACKAGE, required_text=board.TASK)
    ui.tap_when_ready(board.TASK)
    fixed_names = ('Оформление текста', 'Цвет текста', 'Жирный', 'Вид списка', 'Вставить', 'Дополнительные инструменты')
    primary = wait_controls(fixed_names, 'all fixed board-editor tools are reachable')
    ui.tap_when_ready('Дополнительные инструменты')
    expanded = wait_controls(('Подложка', 'Выравнивание', 'Таблица', 'Добавить рисунок', 'Свернуть инструменты'),
                             'expanded tools remain reachable')
    for name in fixed_names[:-1]:
        assert primary[name] == wait_controls((name,), 'fixed tool remains in place')[name], name
    ui.snapshot('expanded-editor-320dp-enlarged-font', expected_package=ui.PACKAGE, required_text=board.TASK)
    ui.tap_when_ready('Цвет задачи')
    palette = wait_controls(('Серо-синий', 'Бирюзовый', 'Синий', 'Фиолетовый', 'Розовый', 'Мятный', 'Жёлтый'),
                           'seven reachable palette colours')
    ui.snapshot('palette-320dp-enlarged-font', expected_package=ui.PACKAGE, required_text='Цвет задачи')
    ui.tap_when_ready('Мятный')
    ui.tap_when_ready('Закрыть карточку')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, board.TASK) and not ui.match_path(root, 'Закрыть карточку'),
                     description='same board after editing with enlarged text')
    (output / 'board-large-font-result.json').write_text(json.dumps({
        'status': 'success', 'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
        'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'viewport_width_dp': 320,
        'system_font_scale': scale, 'primary_controls': primary, 'expanded_controls': expanded,
        'all_seven_palette_controls': palette, 'same_board_after_editor': True,
    }, ensure_ascii=False, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    args = parser.parse_args()
    verify(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
