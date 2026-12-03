"""Observe template application and persisted stage identity in the exact signed APK."""

import argparse
import hashlib
import json
from pathlib import Path
import tempfile

from corrective_release_binding import require_schema
from drawing_input_probe import DrawingInput
from release_notebook_board_probe import set_screen, start_notes
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database
from release_workspace_probe import NOTEBOOK, OBJECT, open_object_index

TEMPLATE_TITLE = 'Stage identity fixture'
STAGE = 'Review stage'
CARD = 'Assigned before applying template'
COMMENT = 'Stage note before applying template'


def identifier(suffix):
    return f'00000000-0000-0000-0000-{suffix:012d}'


BOOK, OBJECT_ID, CARD_ID, TEMPLATE, NEW_STAGE, OLD_STAGE, OLD_COLUMN, REPLICA = map(identifier, range(1, 9))


def stage_row():
    return {
        'id': OLD_COLUMN, 'name': STAGE, 'position': 0,
        'revision': {'counter': 1, 'replicaId': REPLICA},
        'role': 'HANDOVER', 'templateColumnId': OLD_STAGE,
    }


def seed(connection):
    book = running.insert(connection, 'notebooks', {'syncId': BOOK, 'name': NOTEBOOK})
    revision = {'counter': 1, 'replicaId': REPLICA}
    row_revision = {'revisionCounter': 1, 'revisionReplicaId': REPLICA}
    running.insert(connection, 'notebook_object_modes', {'notebookId': book, 'enabled': 1, **row_revision})
    columns = {OLD_COLUMN: stage_row()}
    placements = {CARD_ID: {'noteId': CARD_ID, 'columnId': OLD_COLUMN, 'position': 0, 'revision': revision}}
    payload = {'version': 3, 'workflow': True, 'board': {'columns': columns, 'placements': placements}}
    running.insert(connection, 'notebook_objects', {'id': OBJECT_ID, 'notebookId': book, 'name': OBJECT,
        'deleted': 0, 'boardPayload': json.dumps(payload), **row_revision})
    running.insert(connection, 'notes', {'syncId': CARD_ID, 'notebookId': book, 'title': CARD, 'isTask': 1})
    running.insert(connection, 'notebook_object_assignments', {
        'notebookId': book, 'noteSyncId': CARD_ID, 'objectId': OBJECT_ID, **row_revision})
    columns = [{'id': NEW_STAGE, 'name': STAGE, 'role': 'QUEUE'},
               {'id': OLD_STAGE, 'name': STAGE, 'role': 'HANDOVER'}]
    template = {'id': TEMPLATE, 'name': TEMPLATE_TITLE, 'revision': revision, 'columns': columns}
    running.insert(connection, 'board_templates', {'id': TEMPLATE, 'payload': json.dumps(template)})
    fact = {
        'noteId': CARD_ID, 'columnId': OLD_COLUMN, 'dateEpochDay': None,
        'recipient': '', 'comment': COMMENT, 'revision': revision,
    }
    running.insert(connection, 'board_stage_facts', {'notebookId': book, 'boardId': OBJECT_ID,
        'noteSyncId': CARD_ID, 'columnId': OLD_COLUMN, 'payload': json.dumps(fact)})


def project(connection):
    raw, = connection.execute('SELECT boardPayload FROM notebook_objects WHERE id = ?', (OBJECT_ID,)).fetchone()
    board = json.loads(raw)['board']
    fact, = connection.execute('SELECT payload FROM board_stage_facts WHERE boardId = ?', (OBJECT_ID,)).fetchone()
    return {
        'active_columns': sorted([column for column in board['columns'].values() if not column.get('deleted')],
                                 key=lambda column: column['position']),
        'card': {'deleted': False, 'queueRank': None, **board['placements'][CARD_ID]},
        'fact': json.loads(fact),
    }


def run(apk, output, expect_preserved):
    output.mkdir(exist_ok=True, parents=True)
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api in (28, 35)
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    set_screen(950, 1100, 200)
    start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    with tempfile.TemporaryDirectory(prefix='notels-template-fixture-') as directory:
        fixture = Path(directory)
        connection, remote, target = running.copy_database(fixture / 'seed')
        require_schema(connection, 23)
        seed(connection)
        before = project(connection)
        replace_database(connection, target, remote)
        open_object_index()
        ui.tap_when_ready(OBJECT)
        ui.snapshot('before', expected_package=ui.PACKAGE, required_text=CARD)
        ui.tap_when_ready('Действия с доской')
        ui.tap_when_ready('Шаблоны')
        ui.tap_when_ready(TEMPLATE_TITLE)
        ui.snapshot('selected-template', expected_package=ui.PACKAGE, required_text=TEMPLATE_TITLE)
        ui.tap_when_ready('Применить к доске')
        ui.wait_for_control(CARD)
        ui.wait_for_root(ui.PACKAGE, lambda tree: sum(n.get('text') == STAGE and bool(ui.bounds(n)) for n in tree.iter()) >= 2,
                         description='two applied stages')
        ui.snapshot('after', expected_package=ui.PACKAGE, required_text=CARD)
        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        connection, _, _ = running.copy_database(fixture / 'read')
        try:
            assert connection.execute('PRAGMA quick_check').fetchone() == ('ok',)
            after = project(connection)
        finally:
            connection.close()
    original_column = next((column for column in after['active_columns'] if column['id'] == OLD_COLUMN), {})
    expected_preserved = original_column.get('role') == 'HANDOVER' and original_column.get('templateColumnId') == OLD_STAGE
    report = {'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'stable_stage_preserved': expected_preserved, 'before': before, 'after': after}
    (output / 'stage-identity.json').write_text(json.dumps(report, indent=2) + '\n')
    assert before['card'] == after['card'] and before['fact'] == after['fact'], report
    assert len(after['active_columns']) == 2
    assert [column['templateColumnId'] for column in after['active_columns']] == [NEW_STAGE, OLD_STAGE]
    assert expected_preserved is expect_preserved, report
    print(json.dumps({'api': api, 'stable_stage_preserved': expected_preserved}))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--expect-preserved', action=argparse.BooleanOptionalAction, default=True)
    args = parser.parse_args()
    try:
        run(args.apk, args.output, args.expect_preserved)
    finally:
        ui.adb('shell', 'wm', 'size', 'reset')
        ui.adb('shell', 'wm', 'density', 'reset')
