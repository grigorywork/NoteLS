"""Verify native Board completion freezes both clocks and keeps them frozen on reopening."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil

from audit_board_countdown_expiry_probe import current_ms, task_has_labels
from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


FORMATTING = '{"version":17,"future":true}'
TABLES = '{"version":18,"future":true}'
DURATION = 600_000
INITIAL_STOPWATCH = 3_600_000
INITIAL_CHILD = 8_000
PAUSED = ('Таймер на паузе', 'Секундомер на паузе')
RUNNING = ('Таймер идёт', 'Секундомер работает')


def stage(schema, output):
    path = output / 'fixture-db'
    db, remote, destination = running.copy_database(path)
    task_identity, child_identity, destination_id = (board.new_id() for _ in range(3))
    started_at = current_ms()
    end_at = started_at + DURATION
    reminder_at = end_at + 1_000
    try:
        profile = json.loads(schema.read_text())['database']
        assert db.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert db.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        owner = running.insert(db, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        note = running.insert(db, 'notes', {'syncId': task_identity, 'notebookId': owner, 'title': board.TASK,
            'content': board.BODY, 'textFormat': FORMATTING, 'tablesData': TABLES, 'isTask': 1, 'taskColor': 'mint',
            'taskElapsedMillis': INITIAL_STOPWATCH, 'taskTimerStartedAt': started_at, 'taskCountdownMillis': DURATION,
            'taskCountdownEndAt':end_at, 'reminderAt':reminder_at, 'taskDueAt':end_at+2_000, 'updatedAt':started_at})
        running.insert(db, 'note_subtasks', {'noteId':note, 'id':child_identity, 'position':0,'text':'Проверить',
            'elapsedMillis':INITIAL_CHILD,'startedAt':started_at,'countdownMillis':DURATION,'countdownEndAt':end_at})
        columns = {destination_id:{'id':destination_id, 'name':board.SIGNING, 'position':0,
            'revision':{'counter':1,'replicaId':board.new_id()}, 'deleted':False}}
        running.insert(db,'object_boards',{'notebookId':owner,'payload':json.dumps({'version':1,
            'board':{'columns':columns,'placements':{}}}, ensure_ascii=False)})
        replace_database(db,destination,remote)
        return owner, task_identity, child_identity, destination_id, started_at, end_at
    finally:
        shutil.rmtree(path)


def capture_clock_state(expected, screenshot):
    root = ui.wait_for_root(ui.PACKAGE, lambda tree: task_has_labels(tree, *expected) and
                           ui.match_path(tree, '1ч00м'), description='the same Board card displays both requested clock states')
    assert len([node for node in root.iter() if node.get('text') == board.TASK and ui.bounds(node)]) == 1
    ui.snapshot(screenshot, expected_package=ui.PACKAGE, required_text='1ч00м')


def validate_storage(output, fixture, before, after):
    owner, task_identity, child_identity, destination_id, started_at, end_at = fixture
    path = output / 'observed-db'
    db, _, _ = running.copy_database(path)
    try:
        row = db.execute('''SELECT id,notebookId,content,textFormat,tablesData,taskColor,taskDueAt,isTask,isCompleted,
            taskCompletedAt,taskElapsedMillis,taskTimerStartedAt,taskCountdownMillis,taskCountdownEndAt,reminderAt,updatedAt,dirty
            FROM notes WHERE syncId=?''',(task_identity,)).fetchone()
        assert row[1:10] == (owner, board.BODY, FORMATTING, TABLES, 'mint', end_at+2_000, 1, 0, None), row
        stop = started_at + (row[10] - INITIAL_STOPWATCH)
        assert before <= stop <= after and row[11:15] == (None,end_at-stop,None,None), row
        assert row[15] > stop and row[16] == 1
        children = db.execute('''SELECT id,text,completed,elapsedMillis,startedAt,countdownMillis,countdownEndAt,countdownFinishedAt
                                 FROM note_subtasks WHERE noteId=?''',(row[0],)).fetchall()
        assert children == [(child_identity,'Проверить',0,INITIAL_CHILD+stop-started_at,None,end_at-stop,None,None)], children
        payload = db.execute('SELECT payload FROM object_boards WHERE notebookId=?',(owner,)).fetchone()[0]
        assert json.loads(payload)['board']['placements'][task_identity]['columnId'] == destination_id
        return stop
    finally:
        db.close()
        shutil.rmtree(path)


def run(apk, schema, output):
    output.mkdir(parents=True,exist_ok=True)
    ui.OUT = output
    ui.root_device()
    recorder = LiveHierarchy()
    recorder.prepare()
    ui.tree = recorder.tree
    api = int(ui.adb('shell','getprop','ro.build.version.sdk').strip())
    ui.adb('install','-r',apk)
    ui.adb('shell','pm','clear',ui.PACKAGE)
    board.set_screen(1500,1050,160)
    board.start_notes()
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    fixture = stage(schema,output)
    board.start_notes()
    board.enter_board()
    board.verify_placement(board.TASK,'Без колонки')
    capture_clock_state(RUNNING,'running-clock-card-before-completion')
    board.menu_from_card(board.TASK)
    before = current_ms()
    ui.tap_when_ready('Отметить выполненной')
    board.verify_placement(board.TASK,'Выполненные')
    capture_clock_state(PAUSED,'paused-clock-card-after-completion')
    after = current_ms()+1_000
    board.menu_from_card(board.TASK)
    ui.tap_when_ready('Перенести в…')
    ui.tap_when_ready(board.SIGNING)
    board.verify_placement(board.TASK,board.SIGNING)
    capture_clock_state(PAUSED,'paused-clock-card-after-reopening')
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    stop = validate_storage(output,fixture,before,after)
    report = {'status':'success','api':api,'apk_sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),
              'stopwatch_and_countdown_paused_by_completion':True,'clocks_still_paused_after_reopening':True,
              'child_timers_froze_at_same_timestamp':True,'placed_in_selected_column':True,
              'source_contents_and_notebook_preserved':True,'frozen_at_device_epoch_ms':stop}
    (output/'board-completion-clocks-result.json').write_text(json.dumps(report,indent=2)+'\n')
    print(json.dumps(report))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk',type=Path,required=True)
    parser.add_argument('--schema-json',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parameters = parser.parse_args()
    run(parameters.apk,parameters.schema_json,parameters.output)


if __name__ == '__main__':
    main()
