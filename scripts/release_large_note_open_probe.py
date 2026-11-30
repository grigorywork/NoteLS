"""Corrective73 probe copied from immutable audit evidence; assertions now require the corrected outcome.
No actual APK execution is implied by source preparation.
"""
"""Observe immutable72 public editor reads on disposable emulators, never a release gate."""
from corrective_outcomes import large as require_corrective_outcome
import argparse,hashlib,json,re,shutil,sqlite3,subprocess
from pathlib import Path
import release_settings_gc_probe as ui
import release_running_task_probe as running
from release_subtasks_probe import replace_database
from live_hierarchy_probe import LiveHierarchy
from corrective_release_binding import bind,assert_badging
SOURCE=APK_SHA=None

OUT=Path('large-note-audit')
SMALL=32768
LARGE=2*1024*1024+8192

def note_digest(connection):
    connection.row_factory=sqlite3.Row
    rows=[dict(x) for x in connection.execute('SELECT * FROM notes ORDER BY id')]
    raw=json.dumps(rows,sort_keys=True,ensure_ascii=False,separators=(',',':')).encode()
    return {'whole_notes_sha256':hashlib.sha256(raw).hexdigest(),'rows':[
        {'id':r['id'],'syncId':r['syncId'],'body_bytes':len(r['content'].encode()),
         'body_sha256':hashlib.sha256(r['content'].encode()).hexdigest(),'createdAt':r['createdAt'],'updatedAt':r['updatedAt']} for r in rows]}

def exact_crash(raw):
    if 'FATAL EXCEPTION:' not in raw:return None
    matches=re.findall(r'Process: com\.notessync\.app, PID: (\d+)',raw)
    assert len(matches)==1,'Only one fresh exact NoteLS crash is classifiable'
    assert 'android.database.sqlite.SQLiteBlobTooBigException:' in raw
    assert 'Row too big to fit into CursorWindow' in raw
    assert 'SQLiteCursor' in raw and 'SQLiteConnection' in raw
    return {'process':ui.PACKAGE,'pid':matches[0],'kind':'SQLiteBlobTooBigException','cursor_row_overflow':True}

def open_note(note_id,sync_id,label):
    # Preserve the OS command exit status: a real app crash must be classified from fresh raw evidence.
    args=['adb','shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity',
          '-a','com.notessync.app.widget.OPEN_NOTE','--el','widgetNoteId',str(note_id),'--es','widgetNoteSyncId',sync_id]
    result=subprocess.run(args,capture_output=True,text=True,timeout=30)
    (OUT/(label+'-start.json')).write_text(json.dumps({'args':args,'exit_code':result.returncode,'stdout':result.stdout,'stderr':result.stderr},indent=2))
    return result

def visible_title(root,title):
    assert root.tag=='hierarchy' and re.fullmatch('[a-f0-9]{32}',root.get('nonce',''))
    return root.get('root-package')==ui.PACKAGE and any(n.get('text')==title and ui.bounds(n) for n in root.iter())

def main():
    global OUT,SOURCE,APK_SHA
    p=argparse.ArgumentParser();p.add_argument('--apk',required=True);p.add_argument('--output',required=True);p.add_argument('--binding',required=True)
    a=p.parse_args();OUT=Path(a.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    SOURCE,APK_SHA=bind(a.apk,a.binding)
    assert hashlib.sha256(Path(a.apk).read_bytes()).hexdigest()==APK_SHA
    helper=LiveHierarchy();helper.prepare();ui.tree=helper.tree;ui.root_device()
    api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    ui.adb('install','-r',a.apk)
    raw=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');assert 'Status: ok' in raw
    ui.wait_for_control('Меню');ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,remote,target=running.copy_database(OUT/'fixture-input')
    assert conn.execute('PRAGMA user_version').fetchone()[0]==21
    assert conn.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()[0]=='0610c5e174dadda504b83c49ec634110'
    fixtures=[]
    for label,size in [('small',SMALL),('large',LARGE)]:
        sync=f'large-open-{label}-{api}'
        title='Audit '+label+' note'
        id=running.insert(conn,'notes',{'syncId':sync,'title':title,'content':'B'*size,
            'createdAt':1000000,'updatedAt':2000000,'dirty':0})
        fixtures.append({'label':label,'id':id,'syncId':sync,'title':title,'bytes':size})
    before=note_digest(conn);replace_database(conn,target,remote)
    small,large=fixtures
    ui.adb('shell','logcat','-b','crash','-c')
    start=open_note(small['id'],small['syncId'],'small');assert start.returncode==0 and 'Status: ok' in start.stdout
    ui.wait_for_root(ui.PACKAGE,lambda r:visible_title(r,small['title']),description='ordinary control editor')
    ui.snapshot('small-open',expected_package=ui.PACKAGE,required_text=small['title'])
    small_crash=ui.adb('shell','logcat','-b','crash','-d');(OUT/'small-crash.txt').write_text(small_crash)
    assert 'FATAL EXCEPTION:' not in small_crash and 'SQLiteBlobTooBigException' not in small_crash,'Ordinary small control must not crash'
    small_pid=running.process_id();assert re.fullmatch('[0-9]+',small_pid)
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    ui.adb('shell','logcat','-b','crash','-c')
    start=open_note(large['id'],large['syncId'],'large')
    assert start.returncode in [0,1],'Unsupported OS launch failure'
    def outcome():
        crash=ui.adb('shell','logcat','-b','crash','-d')
        (OUT/'large-crash.txt').write_text(crash)
        if crash.strip():
            value=exact_crash(crash)
            if value:return {'outcome':'actual_cursor_crash','crash':value}
        root=ui.tree()
        if visible_title(root,large['title']):
            assert start.returncode==0 and 'Status: ok' in start.stdout
            ui.snapshot('large-open',expected_package=ui.PACKAGE,required_text=large['title'])
            return {'outcome':'actual_editor_open','pid':running.process_id()}
        return None
    observation=running.wait(outcome,'No independently classifiable large-note outcome within existing15s')
    assert observation['outcome']=='actual_editor_open','A supported large note must open without a cursor crash'
    # The large-document whole-copy action can be rejected by the OS clipboard service.
    # Both success and a clearly handled rejection must leave this editor/process/data intact.
    import xml.etree.ElementTree as ET
    copy_label='Копировать весь текст'
    copy_pid=running.process_id();assert copy_pid==observation['pid']
    copy_before,_,copy_bounds=ui.find(copy_label)
    (OUT/'large-copy-before.xml').write_bytes(ET.tostring(copy_before,encoding='utf-8'))
    copy_args=['shell','input','tap',str((copy_bounds[0]+copy_bounds[2])//2),str((copy_bounds[1]+copy_bounds[3])//2)]
    ui.adb(*copy_args)
    copy_root=ui.wait_for_root(ui.PACKAGE,lambda r:visible_title(r,large['title']),description='large editor after whole-copy action')
    (OUT/'large-copy-root.xml').write_bytes(ET.tostring(copy_root,encoding='utf-8'))
    copy_crash=ui.adb('shell','logcat','-b','crash','-d');(OUT/'large-copy-crash.txt').write_text(copy_crash)
    assert 'FATAL EXCEPTION:' not in copy_crash,'Clipboard service rejection must never crash the editor'
    assert running.process_id()==copy_pid,'Whole-copy action must keep the original editor process'
    copy_proof={'label':copy_label,'root_nonce':copy_root.get('nonce'),'pid_before':copy_pid,'pid_after':running.process_id(),
        'actual_public_button_action':True,'tap_argv':['adb']+copy_args,'target_bounds':list(copy_bounds),'before_root_nonce':copy_before.get('nonce'),'full_clipboard_contents_NOT_measured':True,'whole_rows_verified_separately_after_force_stop':True}
    (OUT/'large-copy.json').write_text(json.dumps(copy_proof,indent=2))
    (OUT/'large-activity.txt').write_text(ui.adb('shell','dumpsys','activity','activities'))
    (OUT/'large-processes.txt').write_text(ui.adb('shell','dumpsys','activity','processes'))
    if observation['outcome']=='actual_cursor_crash':
        # Launcher/error-dialog screenshot is evidence only, never falsely accepted as editor success.
        ui.snapshot('large-crash-screen')
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,_,_=running.copy_database(OUT/'fixture-final');after=note_digest(conn);conn.close()
    assert before==after,'Open/read diagnostic must not mutate any whole note row'
    (OUT/'rows.json').write_text(json.dumps({'before':before,'after':after},indent=2))
    for folder in OUT.glob('fixture-*'):shutil.rmtree(folder)
    result={'status':'actual_corrective_probe_success_NOT_full_release_gate','source':SOURCE,'apk_sha256':APK_SHA,'api':api,
        'small_control_opened':True,'small_body_bytes':SMALL,'small_pid':small_pid,'large_body_bytes':LARGE,
        'public_widget_editor_intent':True,'whole_notes_rows_unchanged':True,'no_drawings':True,
        'large_whole_copy_button_keeps_process_and_editor':True,'clipboard_contents_measured':False,'actual_keyboard_save_measured':False,'physical_phone':False,**observation}
    require_corrective_outcome(result)
    (OUT/'large-note-observations.json').write_text(json.dumps(result,indent=2));print(json.dumps(result))

if __name__=='__main__':
    try:main()
    except BaseException as e:
        OUT.mkdir(parents=True,exist_ok=True);(OUT/'diagnostic-failure.json').write_text(json.dumps({'type':type(e).__name__,'message':str(e)}))
        for name,args in [('crash',['shell','logcat','-b','crash','-d']),('activity',['shell','dumpsys','activity','activities'])]:
            try:(OUT/('failure-'+name+'.txt')).write_text(ui.adb(*args))
            except Exception:pass
        raise
