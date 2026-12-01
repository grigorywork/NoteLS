"""Exercise the expanded portion of a drawing from the actual board card editor."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import sys

from drawing_input_probe import DrawingInput
import release_note_drawing_probe as drawing
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


def card_paper_bounds():
    root = ui.tree()
    if root.get('root-package') != ui.PACKAGE or not ui.match_path(root, 'Закрыть карточку'):
        return None
    path = ui.match_path(root, 'Полотно рисунка')
    if not path or not (rect := ui.bounds(path[-1])):
        return None
    left, top, right, bottom = rect
    for label in ('Создано', 'Вставить'):
        controls = ui.match_path(root, label)
        if controls and (bounds := ui.bounds(controls[-1])) and bounds[1] > top:
            bottom = min(bottom, bounds[1] - 8)
    if bottom - top < 80 or right - left < 80:
        return None
    return [left + 20, top + 20, right - 20, bottom - 20]


def paper():
    return running.wait(card_paper_bounds, 'Drawing viewport unavailable in the board card')


def read_drawing(note_id, identity, notebook_id):
    ui.tap_when_ready('Закрыть карточку')
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, board.NOTE)
                     and not ui.match_path(root, 'Закрыть карточку'), description='return to the same board')
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = ui.OUT / 'fixture-read'
    connection, _, _ = running.copy_database(fixture)
    try:
        owner = connection.execute('SELECT syncId,notebookId,title,content FROM notes WHERE id=?', (note_id,)).fetchone()
        assert owner == (identity, notebook_id, board.NOTE, board.BODY), owner
        row = connection.execute('SELECT data, byteCount FROM note_drawings WHERE noteId=?', (note_id,)).fetchone()
        assert row and row[1] == len(row[0].encode()), 'Drawing row did not persist'
        return {'data': row[0], 'byteCount': row[1]}
    finally:
        connection.close()
        shutil.rmtree(fixture)


def open_card():
    board.start_notes()
    board.enter_board()
    ui.tap_when_ready(board.NOTE)
    ui.wait_for_control('Закрыть карточку')


def run(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = drawing.OUT = output
    drawing.paper = card_paper_bounds
    ui.root_device()
    helper = DrawingInput()
    helper.prepare()
    ui.tree = helper.tree
    sdk = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert sdk == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(1100, 1300, 200)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-initial'
    connection, remote, destination = running.copy_database(fixture)
    identity = board.new_id()
    profile = json.loads(schema.read_text())['database']
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        notebook_id = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        note_id = running.insert(connection, 'notes', {'syncId': identity, 'notebookId': notebook_id,
                                                       'title': board.NOTE, 'content': board.BODY})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': notebook_id,
                                             'title': board.TASK, 'isTask': 1})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)

    open_card()
    ui.tap_when_ready('Дополнительные инструменты')
    ui.tap_when_ready('Добавить рисунок')
    ui.tap_when_ready('Рисовать')
    left, top, right, bottom = paper()
    width, height = right - left, bottom - top
    first = drawing.stroke(helper, 'finger', (left + width // 8, top + height // 5,
                           left + width // 3, top + height // 2), 'original-ink', sdk)
    ui.snapshot('board-original-ink', expected_package=ui.PACKAGE, required_text=board.NOTE)
    baseline = drawing.vectors(read_drawing(note_id, identity, notebook_id), 1)

    open_card()
    for _ in range(2):
        ui.tap_when_ready('Размер полотна')
        ui.tap_when_ready('Шире полотно')
        paper()
    ui.tap_when_ready('Цвет чернил')
    ui.tap_when_ready('Синие чернила')
    ui.tap_when_ready('Толщина линии')
    ui.tap_when_ready('Толстая линия')
    left, top, right, bottom = paper()
    width, height = right - left, bottom - top
    middle_y = top + height // 2
    pan = helper.drag('finger', (left + width * 9 // 10, middle_y, left + width // 10, middle_y))
    ui.snapshot('board-wider-panned', expected_package=ui.PACKAGE, required_text=board.NOTE)
    ui.tap_when_ready('Рисовать')
    left, top, right, bottom = paper()
    width, height = right - left, bottom - top
    second = drawing.stroke(helper, 'finger', (left + width * 3 // 4, top + height // 5,
                            left + width * 9 // 10, top + height // 2), 'new-ink', sdk)
    ui.snapshot('board-new-ink', expected_package=ui.PACKAGE, required_text=board.NOTE)
    widened_row = read_drawing(note_id, identity, notebook_id)
    widened = drawing.vectors(widened_row, 2, width=15_000)
    assert widened['height'] == baseline['height']
    assert widened['strokes'][0] == baseline['strokes'][0], 'Width changes or panning altered the original ink'
    new_stroke = widened['strokes'][1]
    assert new_stroke['color'] == 0xff2457c5 and new_stroke['width'] == 120, new_stroke
    assert min(point['x'] for point in new_stroke['points']) > 10_000, new_stroke
    open_card()
    paper()
    ui.snapshot('board-wide-drawing-reopened', expected_package=ui.PACKAGE, required_text=board.NOTE)
    assert read_drawing(note_id, identity, notebook_id) == widened_row
    result = {'status': 'success', 'api': sdk, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'room_identity': profile['identityHash'], 'canvas_width': widened['width'],
              'new_stroke_x_range': [min(p['x'] for p in new_stroke['points']), max(p['x'] for p in new_stroke['points'])],
              'original_ink_unchanged': True, 'same_notebook_after_reopen': True,
              'drawing_sha256': hashlib.sha256(widened_row['data'].encode()).hexdigest(), 'events': [first, pan, second]}
    (output / 'board-wide-drawing-result.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps(result))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        run(args.apk, args.schema_json, args.output)
    except BaseException as error:
        (args.output / 'board-wide-drawing-failure.json').write_text(json.dumps({'type': type(error).__name__, 'message': str(error)}, ensure_ascii=False))
        try:
            ui.snapshot('board-wide-drawing-failure')
        except Exception as capture_error:
            print('Could not capture failure screenshot:', capture_error, file=sys.stderr)
        raise


if __name__ == '__main__':
    main()
