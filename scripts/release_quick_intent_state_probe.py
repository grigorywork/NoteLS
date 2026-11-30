"""Corrective73 probe copied from immutable audit evidence; assertions now require the corrected outcome.
No actual APK execution is implied by source preparation.
"""
"""Observe reserved draft extras via a distinct foreground UID; immutable APK72 only."""
from corrective_outcomes import quick as require_corrective_outcome
import argparse,base64,datetime,hashlib,json,re,shutil,sqlite3,uuid
from pathlib import Path
import xml.etree.ElementTree as ET
import release_settings_gc_probe as ui
import release_running_task_probe as running
from release_subtasks_probe import replace_database
from live_hierarchy_probe import LiveHierarchy
from corrective_release_binding import bind
SOURCE=APK_SHA=None
from quick_intent_caller import CallerFixture,PACKAGE as CALLER
OUT=Path('quick-intent-audit')
PAYLOAD='RESERVED_INTENT_TEXT'
PRIVATE='PRIVATE_FIXTURE_BODY_NOT_FOR_CALLER'
EMPTY='Пустые задачи не сохраняются'
ERROR='Не удалось сохранить. Текст оставлен здесь; повторите попытку.'

def package_uid(raw,package):
    values=re.findall(r'^package:'+re.escape(package)+r' uid:(\d+)\s*$',raw,re.M)
    assert len(values)==1 and int(values[0])>=10000,'Ordinary separate app UID required'
    return int(values[0])

def launch_record(raw,caller_uid):
    component=r'com\.notessync\.app/(?:\.widget\.QuickNoteActivity|com\.notessync\.app\.widget\.QuickNoteActivity)'
    resumed=set()
    for line in raw.splitlines():
        if re.search(r'(?:mResumedActivity|topResumedActivity)\s*[:=]',line):
            match=re.search(component+r'\s+t(\d+)\b',line)
            if match:resumed.add(int(match.group(1)))
    assert len(resumed)==1,'Actual current QuickNote task required';task=resumed.pop()
    candidates=[]
    for block in re.split(r'(?m)(?=^[ \t]*\* Hist[ \t]+#\d+: ActivityRecord\{)',raw):
        first=block.splitlines()[0] if block.splitlines() else ''
        if re.search(component+r'\s+t'+str(task)+r'\b',first):candidates.append(block)
    assert len(candidates)==1
    block=candidates[0];uids=re.findall(r'launchedFromUid=(\d+)\b',block)
    packages=re.findall(r'launchedFromPackage=([^\s]+)',block)
    assert uids==[str(caller_uid)] and packages==[CALLER],'Shell/root launch is not an unprivileged caller proof'
    return {'task':task,'launched_from_uid':caller_uid,'launched_from_package':CALLER}

def visible(root,text,edit=False):
    assert root.tag=='hierarchy' and re.fullmatch('[a-f0-9]{32}',root.get('nonce',''))
    for n in root.iter():
        if n.get('text')==text and (not edit or n.get('class')=='android.widget.EditText') and ui.bounds(n):return True
    return False

def snapshot_rows(folder):
    connection,_,_=running.copy_database(folder);connection.row_factory=sqlite3.Row
    rows=[dict(x) for x in connection.execute('SELECT * FROM notes ORDER BY id')];connection.close();shutil.rmtree(folder)
    return rows

def tap_caller():
    root=ui.wait_for_control('Launch synthetic QuickNote',package=CALLER)
    path=ui.match_path(root,'Launch synthetic QuickNote');assert path
    clickable=next((n for n in reversed(path) if n.get('clickable')=='true'),None);assert clickable is not None
    box=ui.bounds(clickable);assert box
    ui.adb('shell','input','tap',(box[0]+box[2])//2,(box[1]+box[3])//2)

def main():
    global OUT,SOURCE,APK_SHA
    p=argparse.ArgumentParser();p.add_argument('--apk',required=True);p.add_argument('--output',required=True);p.add_argument('--binding',required=True)
    a=p.parse_args();OUT=Path(a.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    SOURCE,APK_SHA=bind(a.apk,a.binding)
    assert hashlib.sha256(Path(a.apk).read_bytes()).hexdigest()==APK_SHA
    helper=LiveHierarchy();helper.prepare();ui.tree=helper.tree;ui.root_device()
    api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    ui.adb('install','-r',a.apk);assert 'Success' in ui.adb('shell','pm','clear',ui.PACKAGE),'Only disposable NoteLS fixture data reset'
    ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');ui.wait_for_control('Меню')
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,remote,target=running.copy_database(OUT/'fixture-seed');conn.row_factory=sqlite3.Row
    assert conn.execute('PRAGMA user_version').fetchone()[0]==21
    assert conn.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()[0]=='0610c5e174dadda504b83c49ec634110'
    salt=bytes(range(16));secret=base64.b64encode(hashlib.pbkdf2_hmac('sha256',b'SyntheticOnly572',salt,120000,32)).decode()
    ids={}
    for kind in ['public','protected']:
        identity=f'quick-intent-{kind}-{api}'
        ids[kind]=running.insert(conn,'notes',{'syncId':identity,'title':'Fixture '+kind,'content':PRIVATE if kind=='protected' else 'PUBLIC_ORIGINAL_BODY',
            'isTask':1 if kind=='protected' else 0,'isProtected':1 if kind=='protected' else 0,'passwordHash':secret if kind=='protected' else None,
            'passwordSalt':base64.b64encode(salt).decode() if kind=='protected' else None,'createdAt':1000000,'updatedAt':2000000,'dirty':0})
    initial=[dict(x) for x in conn.execute('SELECT * FROM notes ORDER BY id')];replace_database(conn,target,remote);shutil.rmtree(OUT/'fixture-seed')
    caller=CallerFixture();caller.prepare()
    uid_raw=ui.adb('shell','pm','list','packages','-U',CALLER);(OUT/'caller-uid.txt').write_text(uid_raw);caller_uid=package_uid(uid_raw,CALLER)
    target_uid_raw=ui.adb('shell','pm','list','packages','-U',ui.PACKAGE);(OUT/'target-uid.txt').write_text(target_uid_raw)
    assert package_uid(target_uid_raw,ui.PACKAGE)!=caller_uid
    (OUT/'caller-package.txt').write_text(ui.adb('shell','dumpsys','package',CALLER))
    day=(datetime.date(2026,11,29)-datetime.date(1970,1,1)).days
    results={};baseline=initial
    for mode in ['empty','public','protected']:
        ui.adb('shell','am','force-stop',ui.PACKAGE)
        nonce=uuid.uuid4().hex
        args=['shell','am','start','-W','-f','0x10008000','-n',CALLER+'/.CallerActivity','--es','proof_nonce',nonce,'--es','proof_mode',mode,'--el','proof_day',day]
        if mode!='empty':args+=['--es','proof_identity',f'quick-intent-{mode}-{api}']
        started=ui.adb(*args);assert 'Status: ok' in started and 'Error:' not in started
        (OUT/(mode+'-caller-start.json')).write_text(json.dumps({'args':args,'output':started,'nonce':nonce},indent=2))
        label=f'Audit caller uid {caller_uid} nonce {nonce}'
        ui.wait_for_root(CALLER,lambda r:visible(r,label),description='distinct foreground caller')
        ui.snapshot(mode+'-caller',expected_package=CALLER,required_text=label)
        tap_caller()
        def ready(root):
            assert root.get('root-package')==ui.PACKAGE
            if mode=='empty':return visible(root,EMPTY)
            return (visible(root,PAYLOAD,edit=True) and (visible(root,'Сохранено') or visible(root,ERROR))) or (visible(root,EMPTY) and not visible(root,PAYLOAD,edit=True))
        root=ui.wait_for_root(ui.PACKAGE,ready,description='public QuickNote reserved state outcome')
        ui.snapshot(mode+'-target',expected_package=ui.PACKAGE)
        xml=ET.parse(OUT/(mode+'-target.xml')).getroot();assert ready(xml)
        assert PRIVATE not in ET.tostring(xml,encoding='unicode'),'Protected original body must not be disclosed'
        activity=ui.adb('shell','dumpsys','activity','activities');(OUT/(mode+'-task.txt')).write_text(activity)
        record=launch_record(activity,caller_uid)
        pid=running.process_id();assert re.fullmatch('[0-9]+',pid)
        ui.adb('shell','am','force-stop',ui.PACKAGE)
        after=snapshot_rows(OUT/('fixture-'+mode));protected_before=next(x for x in baseline if x['id']==ids['protected'])
        assert next(x for x in after if x['id']==ids['protected'])==protected_before
        assert after==baseline,'Untrusted reserved extras must not alter any whole note row'
        assert not visible(xml,PAYLOAD,edit=True),'Reserved Intent body must not enter the editor draft'
        victim=next(x for x in after if x['id']==ids['public']);old=next(x for x in baseline if x['id']==ids['public'])
        results[mode]={'nonce':nonce,'caller_uid':caller_uid,'note_pid':pid,'activity':record,'target_input_from_extras_visible':visible(xml,PAYLOAD,edit=True),
            'saved_label':visible(xml,'Сохранено'),'error_label':visible(xml,ERROR),'empty_label':visible(xml,EMPTY),'whole_rows_unchanged':after==baseline,
            'existing_public_row_changed':victim!=old,'existing_public_body':victim['content'],'existing_public_is_task':victim['isTask'],
            'protected_original_row_unchanged':True,'no_input_or_save_tap_in_target':True}
        (OUT/(mode+'-rows.json')).write_text(json.dumps({'before':baseline,'after':after},indent=2));baseline=after
    result={'status':'actual_corrective_probe_success_NOT_full_release_gate','api':api,'source':SOURCE,'apk_sha256':APK_SHA,'separate_foreground_uid':caller_uid,
        'physical_phone':False,'arbitrary_user_UUIDs_accepted_by_fixture':False,'cases':results}
    require_corrective_outcome(results)
    (OUT/'quick-intent-observations.json').write_text(json.dumps(result,indent=2));print(json.dumps(result))
if __name__=='__main__':
    try:main()
    except BaseException as e:
        OUT.mkdir(parents=True,exist_ok=True);(OUT/'quick-intent-failure.json').write_text(json.dumps({'type':type(e).__name__,'message':str(e)}))
        for name,args in [('activity',['shell','dumpsys','activity','activities']),('crash',['shell','logcat','-b','crash','-d'])]:
            try:(OUT/('failure-'+name+'.txt')).write_text(ui.adb(*args))
            except Exception:pass
        try:ui.snapshot('quick-intent-failure')
        except Exception:pass
        raise
