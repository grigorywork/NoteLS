"""Stage94: actual inline drawing and synthetic finger/stylus input in the signed APK."""
import argparse
import hashlib
import json
import re
import sqlite3
import xml.etree.ElementTree as ET
import shutil
from pathlib import Path
import release_settings_gc_probe as ui
import release_running_task_probe as running
import release_editor_dates_probe as dates
from release_subtasks_probe import replace_database
from drawing_input_probe import DrawingInput

OUT=Path('release-settings-probe/note-drawing')


def horizontal_gesture_regions(window, width, sdk, navigation_mode):
    regions={'left':0,'right':width}
    found=set()
    for match in re.finditer(r'type=systemGestures frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\] visible=true[^\n]*sideHint=(LEFT|RIGHT)',window):
        left,top,right,bottom=map(int,match.groups()[:4]);side=match[5]
        assert 0<=left<right<=width and top<bottom, 'Invalid native system gesture frame'
        found.add(side)
        if side=='LEFT':regions['left']=max(regions['left'],right)
        else:regions['right']=min(regions['right'],left)
    if sdk>=29 and navigation_mode=='2':assert found=={'LEFT','RIGHT'}, 'Actual gesture navigation regions missing'
    assert regions['left']<regions['right']
    return regions


def input_region(label, coordinates, sdk):
    root=ui.tree();assert root.get('root-package')==ui.PACKAGE
    path=ui.match_path(root,'Полотно рисунка');assert path, 'Input must start in the current editor canvas'
    canvas=ui.bounds(path[-1]);assert canvas
    (OUT/(label+'-before-input.xml')).write_bytes(ET.tostring(root,encoding='utf-8'))
    window=ui.adb('shell','dumpsys','window')
    (OUT/(label+'-system-window.txt')).write_text(window)
    screen=ui.adb('shell','wm','size');width,height=map(int,re.findall(r'(\d+)x(\d+)',screen)[-1])
    mode=ui.adb('shell','settings','get','secure','navigation_mode').strip()
    regions=horizontal_gesture_regions(window,width,sdk,mode)
    assert regions['left']<=canvas[0]<canvas[2]<=regions['right'], 'Canvas overlaps native Back gesture regions'
    assert canvas[0]<=min(coordinates[0],coordinates[2])<max(coordinates[0],coordinates[2])<=canvas[2]
    assert canvas[1]<=min(coordinates[1],coordinates[3])<max(coordinates[1],coordinates[3])<=canvas[3]
    record={'canvas':canvas,'coordinates':coordinates,'screen':[width,height],'navigation_mode':mode,
        'system_gestures':regions,'window_report':label+'-system-window.txt','canvas_outside_system_back':True}
    (OUT/(label+'-input-region.json')).write_text(json.dumps(record,indent=2)+'\n')
    return record


def stroke(helper, tool, coordinates, label, sdk, ending='up'):
    region=input_region(label,coordinates,sdk)
    event=helper.stroke(tool,coordinates,ending=ending,output=OUT/(label+'-input.txt'))
    running.wait(paper,'Editor canvas disappeared after drawing input')
    event.update(input_region=region,editor_remained_open=True)
    return event


def paper():
    root=ui.tree()
    if root.get('root-package')!=ui.PACKAGE:return None
    path=ui.match_path(root,'Полотно рисунка')
    if not path:return None
    box=ui.bounds(path[-1])
    if not box:return None
    footer=ui.match_path(root,'Создано')
    toolbar=ui.match_path(root,'Вставить')
    lower=min([ui.bounds(p[-1])[1] for p in [footer,toolbar] if p and ui.bounds(p[-1])] or [box[3]])
    # Accessibility bounds can clip scroll children. Inject only into the currently exposed paper.
    bottom=min(box[3],lower-8)
    if bottom-box[1]<80 or box[2]-box[0]<80:return None
    return [box[0]+20,box[1]+20,box[2]-20,bottom-20]


def launch(id,identity,label):
    dates.OUT=OUT;dates.open_parent(id,identity,label)
    running.wait(lambda:ui.match_path(ui.tree(),'Создано'),'Editor footer not ready')


def exit_and_read(id,label):
    ui.tap('Назад');running.wait(lambda:ui.match_path(ui.tree(),'Новая заметка'),'Editor exit did not commit')
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    folder=OUT/('fixture-'+label)
    connection,_,_=running.copy_database(folder);connection.row_factory=sqlite3.Row
    note=dict(connection.execute('SELECT * FROM notes WHERE id=?',(id,)).fetchone())
    row=connection.execute('SELECT * FROM note_drawings WHERE noteId=?',(id,)).fetchone()
    drawing=dict(row) if row is not None else None;connection.close()
    record={'note':{key:note[key] for key in ['id','syncId','notebookId','createdAt','updatedAt','isDeleted']},'drawing':drawing}
    (OUT/('drawing-'+label+'-db.json')).write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n')
    return note,drawing


def vectors(row,expected,width=10_000):
    assert row is not None and row['byteCount']==len(row['data'].encode()), 'Missing or mis-sized drawing payload'
    value=json.loads(row['data'])
    assert value['version']==(1 if width==10_000 else 2) and len(value['strokes'])==expected,value
    assert value.get('width',10_000)==width,value
    assert len({stroke['id'] for stroke in value['strokes']})==expected
    for stroke in value['strokes']:
        assert 1<=len(stroke['points'])<=2048 and 10<=stroke['width']<=300
        assert all(0<=p['x']<=width and 0<=p['y']<=value['height'] for p in stroke['points'])
    return value


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--apk',required=True);parser.add_argument('--output',required=True);parser.add_argument('--schema-json',required=True)
    args=parser.parse_args()
    global OUT
    OUT=Path(args.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    schema=json.loads(Path(args.schema_json).read_text())['database']
    assert schema['version']==22
    helper=DrawingInput();helper.prepare();ui.tree=helper.tree
    ui.root_device();ui.adb('install','-r',args.apk)
    sdk=int(ui.adb('shell','getprop','ro.build.version.sdk').strip())
    ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');ui.adb('shell','am','force-stop',ui.PACKAGE)
    connection,remote,target=running.copy_database(OUT/'fixture-input')
    assert connection.execute('PRAGMA user_version').fetchone()==(schema['version'],)
    assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()==(schema['identityHash'],)
    now=int(ui.adb('shell','date','+%s').strip())*1000
    book=running.insert(connection,'notebooks',{'syncId':f'ink-book-{sdk}','name':'Drawing fixture notebook'})
    identity=f'ink-note-{sdk}'
    id=running.insert(connection,'notes',{'syncId':identity,'notebookId':book,'title':'Drawing fixture',
        'createdAt':now-172800000,'updatedAt':now-86400000})
    replace_database(connection,target,remote)
    launch(id,identity,'initial');ui.tap('Вставить');ui.tap('Добавить рисунок')
    running.wait(lambda:ui.match_path(ui.tree(),'Рисовать'),'Inline drawing controls absent')
    ui.tap('Рисовать');box=running.wait(paper,'Visible paper viewport absent')
    finger_box=[box[0],box[1],box[0]+(box[2]-box[0])*2//3,box[1]+(box[3]-box[1])*2//3]
    events=[stroke(helper,'finger',finger_box,'finger',sdk)]
    ui.snapshot('drawing-finger')
    # Undo/redo must affect the same committed stroke, not a duplicate gesture.
    ui.tap('Отменить');ui.tap('Повторить')
    first,first_row=exit_and_read(id,'finger');first_doc=vectors(first_row,1)
    assert first['createdAt']==now-172800000 and first['updatedAt']>now-86400000
    assert first['syncId']==identity and first['notebookId']==book and not first['isDeleted']
    launch(id,identity,'stylus');ui.tap('Рисовать');ui.tap('Цвет чернил');ui.tap('Синие чернила')
    ui.tap('Толщина линии');ui.tap('Толстая линия')
    box=running.wait(paper,'Reopened canvas not visible')
    stylus_box=[box[0]+(box[2]-box[0])//3,box[1]+(box[3]-box[1])//5,box[2],box[3]-(box[3]-box[1])//10]
    events.append(stroke(helper,'stylus',stylus_box,'stylus',sdk))
    ui.snapshot('drawing-stylus')
    second,second_row=exit_and_read(id,'stylus');second_doc=vectors(second_row,2)
    assert second_doc['strokes'][0]==first_doc['strokes'][0] and second['updatedAt']>first['updatedAt']
    assert second_doc['strokes'][1]['color']==0xff2457c5, 'Stylus must use the selected native UI ink color'
    assert second_doc['strokes'][1]['width']==120, 'Stylus must use the selected native UI line thickness'
    launch(id,identity,'cancel');ui.tap('Рисовать');box=running.wait(paper,'Canvas not ready for cancel')
    events.append(stroke(helper,'finger',box,'cancel',sdk,ending='cancel'))
    cancelled,cancelled_row=exit_and_read(id,'cancel')
    assert cancelled_row==second_row and cancelled['updatedAt']==second['updatedAt'], 'Cancelled gesture changed DB or date'
    launch(id,identity,'resize');ui.tap('Размер полотна');ui.tap('Больше полотна')
    ui.snapshot('drawing-taller')
    resized,resized_row=exit_and_read(id,'resize');resized_doc=vectors(resized_row,2)
    assert resized_doc['height']==second_doc['height']+2500 and resized_doc['strokes']==second_doc['strokes']
    launch(id,identity,'resize-width');ui.tap('Размер полотна');ui.tap('Шире полотно')
    ui.snapshot('drawing-wider')
    widened,widened_row=exit_and_read(id,'resize-width');widened_doc=vectors(widened_row,2,width=12_500)
    assert widened_doc['height']==resized_doc['height'] and widened_doc['strokes']==resized_doc['strokes']
    launch(id,identity,'process-before')
    resolved=ui.adb('shell','cmd','package','resolve-activity','--brief','-a','android.intent.action.MAIN','-c','android.intent.category.HOME')
    home=re.findall(r'([\w.]+)/[\w.$]+',resolved)[-1]
    ui.adb('shell','input','keyevent','HOME');running.wait(lambda:dates.home_visible(home),'HOME not focused')
    pid=running.process_id();assert re.fullmatch(r'\d+',pid)
    ui.adb('shell','kill','-9',pid);running.wait(lambda:not running.process_id(),'Old process did not die')
    running.wait(lambda:dates.old_process_record_absent(pid),'Old process record is still active')
    running.wait(lambda:dates.home_visible(home),'HOME not restored after death')
    launch(id,identity,'process-reopen');assert running.process_id()!=pid
    running.wait(paper,'Canvas missing after ordinary process death');ui.snapshot('drawing-reopened')
    final,final_row=exit_and_read(id,'final');assert final_row==widened_row and final['updatedAt']==widened['updatedAt']
    assert final['createdAt']==first['createdAt'] and final['syncId']==identity and final['notebookId']==book
    for folder in OUT.glob('fixture-*'):shutil.rmtree(folder)
    result={'status':'success','api':sdk,'apk_sha256':hashlib.sha256(Path(args.apk).read_bytes()).hexdigest(),
        'room_version':schema['version'],'room_identity':schema['identityHash'],'actual_android_emulator':True,'minified_installed_apk':True,
        'inline_canvas_visible':True,'synthetic_finger_and_stylus_input':True,'cancel_does_not_persist':True,'undo_redo_single_stroke':True,
        'canvas_outside_system_back_regions':True,'near_paper_edge_input_keeps_editor_open':True,
        'resize_extends_without_stretch':True,'reopen_and_ordinary_process_death_preserve_vectors':True,'no_op_dates_unchanged':True,
        'selected_line_thickness_persisted':True,'horizontal_resize_preserved_ink':True,
        'parent_identity_notebook_created_preserved':True,'events':events,'drawing_sha256':hashlib.sha256(final_row['data'].encode()).hexdigest(),
        'physical_phone':False,'physical_stylus_measured':False}
    (OUT/'drawing-result.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result))


if __name__=='__main__':
    try:main()
    except BaseException as error:
        OUT.mkdir(parents=True,exist_ok=True);(OUT/'drawing-failure.json').write_text(json.dumps({'status':'failure','type':type(error).__name__,'message':str(error)}))
        try:ui.snapshot('drawing-failure')
        except BaseException:pass
        for label,args in [('activities',('shell','dumpsys','activity','activities')),('crash',('logcat','-b','crash','-d','-v','brief'))]:
            try:(OUT/('failure-'+label+'.txt')).write_text(ui.adb(*args))
            except BaseException:pass
        raise
