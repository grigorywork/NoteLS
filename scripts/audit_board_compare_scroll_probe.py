"""Reach all six compared notebooks by gestures and preserve the notebook on card exit."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil

from audit_board_load_probe import BOOKS, note_visible
from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


def note_title(index):
    return f'Board load {index:02} row 000'


def visible_boards(root, width):
    result = []
    for index in range(1, len(BOOKS) + 1):
        path = ui.match_path(root, note_title(index))
        if path and (bounds := ui.bounds(path[-1])) and bounds[2] - bounds[0] >= 54 and bounds[2] <= width:
            result.append(index)
    return result


def pane_title_strip(root):
    back = ui.match_path(root, 'Закрыть сравнение')
    column = ui.match_path(root, 'Без колонки')
    if not back or not column:
        return None
    back_box, column_box = ui.bounds(back[-1]), ui.bounds(column[-1])
    if not back_box or not column_box or column_box[1] - back_box[3] < 11:
        return None
    return (back_box[3] + column_box[1]) // 2


def comparison_checkbox(root, label):
    if not ui.match_path(root, 'Сравнить блокноты') or not ui.match_path(root, 'Сравнить'):
        return None
    path = ui.match_path(root, label)
    if not path or not (rect := ui.bounds(path[-1])):
        return None
    midpoint = (rect[1] + rect[3]) // 2
    choices = [node for node in root.iter() if node.get('class') == 'android.widget.CheckBox' and
               (box := ui.bounds(node)) and (box[0] + box[2]) // 2 < rect[0] and box[1] <= midpoint < box[3]]
    return choices[0] if len(choices) == 1 else None


def select_comparison():
    ui.tap_when_ready(BOOKS[0])
    ui.tap_when_ready('Сравнить блокноты')
    for label in BOOKS[1:]:
        root = ui.wait_for_root(ui.PACKAGE, lambda tree: comparison_checkbox(tree, label) is not None,
                                description='comparison has a unique checkbox to the left of ' + label)
        checkbox = comparison_checkbox(root, label)
        assert checkbox.get('checked') == 'false', label
        board.click(checkbox)


def swipe_across(width, leftward):
    root = ui.wait_for_root(ui.PACKAGE, lambda root: pane_title_strip(root) is not None,
                           description='comparison has a clear horizontal gesture area')
    y = pane_title_strip(root)
    left, right = int(width * .27), int(width * .73)
    start, end = (right, left) if leftward else (left, right)
    assert 20 < left < right < width - 20
    ui.adb('shell', 'input', 'swipe', start, y, end, y, 710)


def wait_for_tile(index):
    return ui.wait_for_root(ui.PACKAGE, lambda root: note_visible(root, index) and not ui.match_path(root, 'Закрыть карточку'),
                           description=f'Notebook {index} remains visible in comparison')


def pane_aligned(root, label, density):
    close_control = ui.match_path(root, 'Закрыть сравнение')
    if not close_control or not (close := ui.bounds(close_control[-1])):
        return False
    return any(node.get('text') == label and (rect := ui.bounds(node)) and
               0 <= rect[0] <= round(25 * density / 160) and close[3] < rect[1] for node in root.iter())


def run(apk, schema, output, width, height, density, read_only=False, aligned_last=False):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(width, height, density)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    profile = json.loads(schema.read_text())['database']
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        for number, name in enumerate(BOOKS, 1):
            owner = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': name})
            running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': owner,
                           'title': note_title(number), 'content': f'Document of the compared notebook {number}'})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    board.start_notes()
    ui.tap_when_ready('Доска')
    ui.tap_when_ready('Выбрать блокнот')
    ui.tap_when_ready(BOOKS[0])
    wait_for_tile(1)
    select_comparison()
    ui.tap_when_ready('Сравнить')
    wide = width / density * 160 >= 580
    first = ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Закрыть сравнение') and note_visible(root, 1)
                             and (not wide or visible_boards(root, width)[:2] == [1, 2]),
                             description='comparison renders its first notebook and the second on a wide screen')
    initially_visible = visible_boards(first, width)
    reached = set(initially_visible)
    visible_steps = [initially_visible]
    ui.snapshot('comparison-start', expected_package=ui.PACKAGE, required_text=note_title(1))
    for attempt in range(1, 13):
        if len(reached) == len(BOOKS):
            break
        swipe_across(width, leftward=True)
        root = ui.wait_for_root(ui.PACKAGE, lambda tree: bool(visible_boards(tree, width)),
                                description='comparison shows notebooks after an interior horizontal gesture')
        visible = visible_boards(root, width)
        visible_steps.append(visible)
        reached.update(visible)
    assert reached == set(range(1, len(BOOKS) + 1)), visible_steps
    if aligned_last:
        expected = BOOKS[-2 if wide else -1]
        for _ in range(3):
            root = ui.wait_for_root(ui.PACKAGE, lambda tree: bool(visible_boards(tree, width)),
                                    description='compared notebook stays available before end alignment')
            if pane_aligned(root, expected, density):
                break
            swipe_across(width, leftward=True)
        ui.wait_for_root(ui.PACKAGE, lambda tree: pane_aligned(tree, expected, density) and note_visible(tree, 6),
                         description='final notebook on phone or pair on wide screen aligns completely')
    wait_for_tile(6)
    ui.snapshot('comparison-last-notebook', expected_package=ui.PACKAGE, required_text=note_title(6))
    ui.tap_when_ready(note_title(6))
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Закрыть карточку') and
                     any(node.get('text') == note_title(6) and node.get('class') == 'android.widget.EditText'
                         for node in root.iter()), description='the sixth notebook card opens in its own editor')
    ui.tap_when_ready('Закрыть карточку')
    wait_for_tile(6)
    for _ in range(12):
        root = ui.wait_for_root(ui.PACKAGE, lambda tree: bool(visible_boards(tree, width)),
                                description='a notebook remains visible on reverse horizontal gesture')
        if 1 in visible_boards(root, width):
            break
        swipe_across(width, leftward=False)
    wait_for_tile(1)
    ui.tap_when_ready('Закрыть сравнение')
    ui.wait_for_root(ui.PACKAGE, lambda root: note_visible(root, 1) and not ui.match_path(root, 'Закрыть сравнение'),
                     description='comparison exit returns to its selected first notebook')
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    observed = output / 'fixture-observed'
    connection, _, _ = running.copy_database(observed)
    try:
        writes = connection.execute('SELECT COUNT(*) FROM object_boards').fetchone()[0]
        count = connection.execute('SELECT COUNT(*) FROM notes WHERE isDeleted = 0 AND isPurged = 0').fetchone()[0]
        assert count == len(BOOKS), 'Visiting the comparison must preserve the fixture notes'
    finally:
        connection.close()
        shutil.rmtree(observed)
    result = {'status': 'success', 'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
              'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'viewport_px': [width, height],
              'density': density, 'visible_steps': visible_steps, 'all_six_reachable': True,
              'last_pane_alignment_checked': aligned_last,
              'board_rows_after_read_only_visit': writes,
              'sixth_board_preserved_after_card_exit': True, 'first_board_preserved_after_comparison_exit': True}
    (output / 'board-compare-scroll-result.json').write_text(json.dumps(result, indent=2) + '\n')
    if read_only:
        assert writes == 0, 'Merely viewing and opening cards must not insert default board rows'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--screen', choices=['phone', 'wide'], required=True)
    parser.add_argument('--read-only', action='store_true')
    parser.add_argument('--aligned-last', action='store_true')
    args = parser.parse_args()
    sizes = {'phone': (648, 1420, 270), 'wide': (1500, 1050, 160)}
    try:
        run(args.apk, args.schema_json, args.output, *sizes[args.screen],
            read_only=args.read_only, aligned_last=args.aligned_last)
    except BaseException as error:
        (args.output / 'board-compare-scroll-failure.json').write_text(json.dumps({'type': type(error).__name__, 'message': str(error)}, ensure_ascii=False))
        try:
            ui.snapshot('board-compare-scroll-failure')
        except Exception as capture_error:
            print('Could not capture failure screenshot:', capture_error)
        raise


if __name__ == '__main__':
    main()
