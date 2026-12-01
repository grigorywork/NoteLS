"""Exercise additional vector strokes on an existing large drawing and verify real undo and redo."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
from time import sleep

from audit_board_wide_drawing_probe import open_card, paper, read_drawing
from profile_board_ink import LongInkInput, report_frames
import release_note_drawing_probe as drawing
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


EXISTING_STROKES = 64
NEW_STROKES = 12
INK = 0xff2457c5


def stage(schema, output):
    path = output / 'drawing-fixture'
    db, remote, destination = running.copy_database(path)
    identity = board.new_id()
    document = {'version':1,'height':7500,'strokes':[
        {'id':board.new_id(), 'color':0xff202124, 'width':30, 'points':[
            {'x':500+step*30,'y':950+index*14+(step%20)*10} for step in range(100)]}
        for index in range(EXISTING_STROKES)]}
    try:
        profile = json.loads(schema.read_text())['database']
        assert db.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert db.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        owner = running.insert(db,'notebooks',{'syncId':board.new_id(),'name':board.WORK})
        note = running.insert(db,'notes',{'syncId':identity,'notebookId':owner,'title':board.NOTE,'content':board.BODY})
        running.insert(db,'notes',{'syncId':board.new_id(),'notebookId':owner,'title':board.TASK,'isTask':1})
        raw = json.dumps(document,separators=(',',':'))
        running.insert(db,'note_drawings',{'noteId':note,'byteCount':len(raw.encode()),'data':raw})
        replace_database(db,destination,remote)
        return (note,identity,owner), document['strokes']
    finally:
        shutil.rmtree(path)


def control_enabled(root, label):
    path = ui.match_path(root, label)
    return path and any(node.get('clickable')=='true' and node.get('enabled')=='true' and ui.bounds(node) for node in path)


def run(apk,schema,output):
    output.mkdir(parents=True,exist_ok=True)
    ui.OUT = output
    ui.root_device()
    helper = LongInkInput()
    helper.prepare()
    ui.tree = helper.tree
    api = int(ui.adb('shell','getprop','ro.build.version.sdk').strip())
    assert api == 35
    ui.adb('install','-r',apk)
    ui.adb('shell','pm','clear',ui.PACKAGE)
    board.set_screen(1100,1300,200)
    board.start_notes()
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    owner, previous = stage(schema,output)
    open_card()
    ui.tap_when_ready('Дополнительные инструменты')
    ui.tap_when_ready('Цвет чернил')
    ui.tap_when_ready('Синие чернила')
    ui.tap_when_ready('Толщина линии')
    ui.tap_when_ready('Толстая линия')
    ui.tap_when_ready('Рисовать')
    left,top,right,bottom = paper()
    ui.snapshot('drawing-with-64-existing-strokes',expected_package=ui.PACKAGE,required_text=board.NOTE)
    ui.adb('shell','dumpsys','gfxinfo',ui.PACKAGE,'reset')
    events=[]
    for index in range(NEW_STROKES):
        x=left+(right-left)*52//100
        y=top+(bottom-top)*40//100+4*index
        events.append(helper.ink((x,y,right-10,bottom-10),100,'up'))
    sleep(.2)
    measurements=report_frames(output)
    ui.snapshot('drawing-with-76-strokes',expected_package=ui.PACKAGE,required_text=board.NOTE)
    ui.wait_for_root(ui.PACKAGE,lambda root:control_enabled(root,'Отменить'),description='undo available for the committed stroke')
    ui.tap_when_ready('Отменить')
    ui.wait_for_root(ui.PACKAGE,lambda root:control_enabled(root,'Повторить'),description='redo available after one drawing undo')
    ui.snapshot('drawing-after-undo',expected_package=ui.PACKAGE,required_text=board.NOTE)
    ui.tap_when_ready('Повторить')
    ui.snapshot('drawing-after-redo',expected_package=ui.PACKAGE,required_text=board.NOTE)
    row=read_drawing(*owner)
    vectors=drawing.vectors(row,EXISTING_STROKES+NEW_STROKES)
    assert vectors['strokes'][:EXISTING_STROKES]==previous
    appended=vectors['strokes'][EXISTING_STROKES:]
    assert all(stroke['color']==INK and stroke['width']==120 and 50<=len(stroke['points'])<=101 for stroke in appended)
    assert len({stroke['id'] for stroke in vectors['strokes']})==len(vectors['strokes'])
    report={'status':'success','api':api,'apk_sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),
            'preserved_initial_strokes':EXISTING_STROKES,'new_strokes':NEW_STROKES,
            'stored_new_point_count':sum(len(stroke['points']) for stroke in appended),
            'all_prior_vectors_identical':True,'native_undo_and_redo_available':True,'physical_device':False,
            'frames':measurements,'injected_events':events}
    (output/'many-strokes-profile-result.json').write_text(json.dumps(report,indent=2)+'\n')
    print(json.dumps({key:value for key,value in report.items() if key!='injected_events'}))


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk',type=Path,required=True)
    parser.add_argument('--schema-json',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    run(args.apk,args.schema_json,args.output)


if __name__=='__main__':
    main()
