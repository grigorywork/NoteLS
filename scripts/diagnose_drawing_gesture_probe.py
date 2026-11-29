"""Read-only product diagnostic on the exact already-signed APK; not a stage pass."""
import argparse,json,hashlib,sqlite3,shutil,time
from pathlib import Path
import release_settings_gc_probe as ui
import release_running_task_probe as running
import release_note_drawing_probe as drawing
from release_subtasks_probe import replace_database
from drawing_input_probe import DrawingInput


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--apk',required=True);parser.add_argument('--output',required=True);parser.add_argument('--schema-json',required=True);a=parser.parse_args()
    out=Path(a.output);out.mkdir(parents=True,exist_ok=True);ui.OUT=out;drawing.OUT=out
    helper=DrawingInput();helper.prepare();ui.tree=helper.tree;ui.root_device();ui.adb('install','-r',a.apk)
    assert ui.adb('shell','getprop','ro.build.version.sdk').strip()=='35'
    ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');ui.adb('shell','am','force-stop',ui.PACKAGE)
    c,remote,target=running.copy_database(out/'fixture-input');schema=json.loads(Path(a.schema_json).read_text())['database']
    assert c.execute('PRAGMA user_version').fetchone()==(21,)
    assert c.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()==(schema['identityHash'],)
    now=int(ui.adb('shell','date','+%s').strip())*1000
    book=running.insert(c,'notebooks',{'syncId':'ink-edge-diagnostic-book','name':'Drawing diagnostic notebook'})
    identity='ink-edge-diagnostic-35';id=running.insert(c,'notes',{'syncId':identity,'notebookId':book,'title':'Drawing edge diagnostic','createdAt':now-172800000,'updatedAt':now-86400000})
    replace_database(c,target,remote)
    results=[]
    def phase(label,edge,create=False):
        drawing.launch(id,identity,label)
        if create:ui.tap('Вставить');ui.tap('Добавить рисунок')
        running.wait(lambda:ui.match_path(ui.tree(),'Рисовать'),'Drawing control not ready')
        ui.tap('Рисовать');box=running.wait(drawing.paper,'Visible drawing paper missing')
        ui.snapshot(label+'-before')
        if edge:points=[box[0],box[1],box[0]+(box[2]-box[0])*2//3,box[1]+(box[3]-box[1])*2//3]
        else:points=[box[0]+(box[2]-box[0])//3,box[1]+(box[3]-box[1])//3,box[0]+(box[2]-box[0])*2//3,box[1]+(box[3]-box[1])*2//3]
        event=helper.stroke('finger',points,output=out/(label+'-input.txt'))
        # Separate finite diagnostic observations; no production readiness deadline/assertion changes.
        observations=[]
        for i in range(3):
            root=ui.tree();canvas=bool(ui.match_path(root,'Полотно рисунка'));home=bool(ui.match_path(root,'Новая заметка'))
            undo=ui.match_path(root,'Отменить')
            observations.append({'root_package':root.get('root-package'),'nonce':root.get('nonce'),'canvas':canvas,'home':home,'undo_present':bool(undo),'undo_enabled':bool(undo and undo[-1].get('enabled')=='true')})
            ui.snapshot(label+'-after-'+str(i))
        final=observations[-1];record={'label':label,'edge':edge,'paper_box':box,'event':event,'observations':observations}
        results.append(record);(out/'edge-diagnostic-progress.json').write_text(json.dumps(results,ensure_ascii=False,indent=2))
        if final['canvas']:
            ui.tap('Назад');running.wait(lambda:ui.match_path(ui.tree(),'Новая заметка'),'Editor exit did not finish')
        else:assert final['home'],'Unexpected unrelated window after gesture'
        ui.adb('shell','am','force-stop',ui.PACKAGE)
        c,_,_=running.copy_database(out/('fixture-'+label));row=c.execute('SELECT data FROM note_drawings WHERE noteId=?',(id,)).fetchone();c.close()
        record['drawing']=json.loads(row[0]) if row else None
    phase('edge-first',True,True)
    phase('interior',False)
    phase('edge-second',True)
    navigation=ui.adb('shell','settings','get','secure','navigation_mode');density=ui.adb('shell','wm','density');screen=ui.adb('shell','wm','size')
    (out/'system-window.txt').write_text(ui.adb('shell','dumpsys','window'))
    (out/'diagnostic-logcat.txt').write_text(ui.adb('logcat','-d','-v','threadtime'))
    result={'status':'observed_not_stage_pass','apk_sha256':hashlib.sha256(Path(a.apk).read_bytes()).hexdigest(),'api':35,'navigation_mode':navigation.strip(),'density':density,'screen':screen,'results':results,'physical_phone':False}
    (out/'edge-diagnostic.json').write_text(json.dumps(result,ensure_ascii=False,indent=2));print(json.dumps(result,ensure_ascii=False))
    for p in out.glob('fixture-*'):shutil.rmtree(p)

if __name__=='__main__':main()
