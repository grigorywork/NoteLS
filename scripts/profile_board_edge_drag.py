"""Verify touching a board edge during a drag reveals and accepts a farther column."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
from uuid import uuid4

import drawing_input_probe as drawing_input
import live_hierarchy_probe as live
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


class EdgeDrag(drawing_input.DrawingInput):
    def prepare(self):
        substitutions = {
            'for (int index=0;index<=10;index++) {': '''
        int edge = Integer.parseInt(arguments.getString("edge"));
        if (edge < 0 || edge >= screenWidth) throw new IllegalArgumentException("Edge outside the display");
        for (int index=0;index<=16;index++) {''',
            'coords.x=x1+(x2-x1)*index/10f; coords.y=y1+(y2-y1)*index/10f;': '''
            coords.x = index <= 8 ? x1 + (edge-x1)*index/8f : edge + (x2-edge)*(index-8)/8f;
            coords.y = y1 + (y2-y1)*index/16f;''',
            'index==10 ?': 'index==16 ?',
            'mouse && index < 10': 'mouse && index < 16',
        }
        original = drawing_input.JAVA
        source = original
        substitutions['private void injectStroke(UiAutomation automation) {'] = '''
    private void captureEdge(UiAutomation automation, String name) {
        android.graphics.Bitmap image = automation.takeScreenshot();
        if (image == null) throw new IllegalStateException("Cannot capture the held drag");
        java.io.File file = new java.io.File(getContext().getFilesDir(), "edge-" + nonce + "-" + name + ".png");
        try (java.io.FileOutputStream stream = new java.io.FileOutputStream(file)) {
            if (!image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream))
                throw new IllegalStateException("Cannot encode the held drag");
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot save the held drag", error);
        } finally { image.recycle(); }
    }
    private void injectStroke(UiAutomation automation) {'''
        substitutions['if(index<10)SystemClock.sleep(index == 0 ? 16 + hold : 16);'] = '''
            if (index == 0) {
                long firstMove = SystemClock.uptimeMillis() + 16 + hold;
                SystemClock.sleep(hold - 50);
                captureEdge(automation, "before-motion");
                SystemClock.sleep(Math.max(0L, firstMove - SystemClock.uptimeMillis()));
            } else if (index == 8) {
                long resume = SystemClock.uptimeMillis() + 4600;
                SystemClock.sleep(250);
                captureEdge(automation, "edge-start");
                SystemClock.sleep(Math.max(0L, resume - 500 - SystemClock.uptimeMillis()));
                captureEdge(automation, "edge-end");
                SystemClock.sleep(Math.max(0L, resume - SystemClock.uptimeMillis()));
            } else if (index < 16) SystemClock.sleep(16);'''
        for old, new in substitutions.items():
            assert source.count(old) == 1, old
            source = source.replace(old, new)
        try:
            drawing_input.JAVA = source
            super().prepare()
        finally:
            drawing_input.JAVA = original

    def drag_through_edge(self, start, end, edge, output):
        output.mkdir(parents=True, exist_ok=True)
        nonce = uuid4().hex
        args = ['-e', 'nonce', nonce, '-e', 'operation', 'stroke', '-e', 'tool', 'finger',
                '-e', 'ending', 'up', '-e', 'hold', '700', '-e', 'edge', edge]
        for field, number in zip(('x1', 'y1', 'x2', 'y2'), (*start, *end), strict=True):
            args.extend(('-e', field, number))
        result = ui.adb('shell', 'am', 'instrument', '-w', *args, live.PACKAGE + '/.ProbeInstrumentation')
        (output / 'edge-input.txt').write_text(result)
        for marker in ('INSTRUMENTATION_CODE: -1', 'status=success', 'nonce=' + nonce, 'tool=finger', 'ending=up'):
            assert marker in result, result
        for label in ('before-motion', 'edge-start', 'edge-end'):
            path = f'/data/user/0/{live.PACKAGE}/files/edge-{nonce}-{label}.png'
            pixels = ui.adb('exec-out', 'cat', path, binary=True)
            assert pixels.startswith(b'\x89PNG\r\n\x1a\n'), label
            (output / f'drag-held-{label}.png').write_bytes(pixels)
            ui.adb('shell', 'rm', path)
        return {'nonce': nonce, 'start': start, 'end': end, 'edge': edge, 'held_at_edge_ms': 4_600}


def seed(schema, output):
    path = output / 'fixture-db'
    connection, remote, destination = running.copy_database(path)
    try:
        expected = json.loads(schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (expected['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (expected['identityHash'],)
        notebook = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        note = board.new_id()
        running.insert(connection, 'notes', {'syncId': note, 'notebookId': notebook, 'title': board.TASK, 'isTask': 1})
        replica = board.new_id()
        columns = {}
        for order, label in enumerate(('Первая', 'Вторая', 'Третья', 'Приёмка'), 1):
            column = board.new_id()
            columns[column] = {'id': column, 'name': label, 'position': order,
                               'revision': {'counter': order, 'replicaId': replica}, 'deleted': False}
        running.insert(connection, 'object_boards', {'notebookId': notebook, 'payload': json.dumps({
            'version': 1, 'board': {'columns': columns, 'placements': {}}
        }, ensure_ascii=False)})
        replace_database(connection, destination, remote)
        return notebook, note, column
    finally:
        shutil.rmtree(path)


def run(apk, schema, output, round_trip=False):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    helper = EdgeDrag()
    helper.prepare()
    ui.tree = helper.tree
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(540, 1000, 200)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    owner, identity, destination = seed(schema, output)
    board.start_notes()
    board.enter_board()
    root = board.verify_placement(board.TASK, 'Без колонки')
    assert not ui.match_path(root, 'Приёмка')
    ui.snapshot('board-before-edge-drag', expected_package=ui.PACKAGE, required_text=board.TASK)
    x, y = board.center(root, board.TASK)
    # At the far end, the final standard column fills 380 px at the right. The
    # last custom column has an approximately 140 px visible strip on the left.
    event = helper.drag_through_edge((x, y), (84, y), 515, output)
    failure = None
    expected_placement = destination
    return_event = None
    try:
        edge = ui.wait_for_root(ui.PACKAGE, lambda tree: (path := ui.match_path(tree, 'Выполненные')) and ui.bounds(path[-1]),
                                description='held drag scroll reaches the far end of the board')
        ui.snapshot('board-at-far-edge-after-drop', expected_package=ui.PACKAGE, required_text='Выполненные')
        _, header_y = board.center(edge, 'Выполненные')
        # The target cell is partially clipped at edge. Reveal its first card after the drop.
        ui.adb('shell', 'input', 'swipe', 80, header_y, 340, header_y, 540)
        placed = board.verify_placement(board.TASK, 'Приёмка')
        ui.snapshot('board-after-edge-drag', expected_package=ui.PACKAGE, required_text=board.TASK)
        if round_trip:
            start = board.center(placed, board.TASK)
            return_event = helper.drag_through_edge(start, (200, start[1]), 25, output / 'return-to-start')
            expected_placement = None
            board.verify_placement(board.TASK, 'Без колонки')
            ui.snapshot('board-after-return-to-start', expected_package=ui.PACKAGE, required_text=board.TASK)
    except AssertionError as error:
        failure = error
        ui.snapshot('board-edge-drag-failed', expected_package=ui.PACKAGE)
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    check = output / 'observed-db'
    db, _, _ = running.copy_database(check)
    try:
        payload = db.execute('SELECT payload FROM object_boards WHERE notebookId=?', (owner,)).fetchone()[0]
        placement = json.loads(payload)['board']['placements'].get(identity)
        row = db.execute('SELECT isCompleted,notebookId FROM notes WHERE syncId=?', (identity,)).fetchone()
        persisted = placement is not None and placement['columnId'] == expected_placement and not placement['deleted']
    finally:
        db.close()
        shutil.rmtree(check)
    (output / 'edge-storage-observed.json').write_text(json.dumps({
        'destination_placement_persisted': persisted, 'source_record_still_open': row == (0, owner),
        'placement': placement, 'input': event}, indent=2) + '\n')
    assert row == (0, owner), row
    if failure is not None:
        raise failure
    assert persisted, placement
    result = {'status': 'success', 'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'origin': 'Без колонки', 'destination': 'Приёмка', 'custom_column_count': 4,
              'persisted_in_original_notebook': True, 'event': event, 'return_event': return_event}
    (output / 'edge-drag-result.json').write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--round-trip', action='store_true')
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output, round_trip=args.round_trip)


if __name__ == '__main__':
    main()
