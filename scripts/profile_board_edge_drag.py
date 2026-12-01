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
            'if(index<10)SystemClock.sleep(index == 0 ? 16 + hold : 16);':
                'if(index<16)SystemClock.sleep(index == 0 ? 16 + hold : (index == 8 ? 4600 : 16));',
        }
        original = drawing_input.JAVA
        source = original
        for old, new in substitutions.items():
            assert source.count(old) == 1, old
            source = source.replace(old, new)
        try:
            drawing_input.JAVA = source
            super().prepare()
        finally:
            drawing_input.JAVA = original

    def drag_through_edge(self, start, end, edge):
        nonce = uuid4().hex
        args = ['-e', 'nonce', nonce, '-e', 'operation', 'stroke', '-e', 'tool', 'finger',
                '-e', 'ending', 'up', '-e', 'hold', '700', '-e', 'edge', edge]
        for field, number in zip(('x1', 'y1', 'x2', 'y2'), (*start, *end), strict=True):
            args.extend(('-e', field, number))
        result = ui.adb('shell', 'am', 'instrument', '-w', *args, live.PACKAGE + '/.ProbeInstrumentation')
        for marker in ('INSTRUMENTATION_CODE: -1', 'status=success', 'nonce=' + nonce, 'tool=finger', 'ending=up'):
            assert marker in result, result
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


def run(apk, schema, output):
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
    event = helper.drag_through_edge((x, y), (84, y), 532)
    ui.wait_for_root(ui.PACKAGE, lambda tree: ui.match_path(tree, 'Приёмка') and ui.match_path(tree, 'Выполненные'),
                     description='drag scroll exposed the previously hidden final column')
    ui.snapshot('board-after-edge-drag', expected_package=ui.PACKAGE, required_text='Приёмка')
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    check = output / 'observed-db'
    db, _, _ = running.copy_database(check)
    try:
        payload = db.execute('SELECT payload FROM object_boards WHERE notebookId=?', (owner,)).fetchone()[0]
        placement = json.loads(payload)['board']['placements'][identity]
        assert placement['columnId'] == destination and not placement['deleted'], placement
        assert db.execute('SELECT isCompleted,notebookId FROM notes WHERE syncId=?', (identity,)).fetchone() == (0, owner)
    finally:
        db.close()
        shutil.rmtree(check)
    result = {'status': 'success', 'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'origin': 'Без колонки', 'destination': 'Приёмка', 'custom_column_count': 4,
              'persisted_in_original_notebook': True, 'event': event}
    (output / 'edge-drag-result.json').write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
