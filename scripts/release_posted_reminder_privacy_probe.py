"""Corrective73 probe copied from immutable audit evidence; assertions now require the corrected outcome.
No actual APK execution is implied by source preparation.
"""
"""Immutable signed release observations, with ROOT fixture delivery explicitly recorded.

The receiver remains private. Root dispatch is not an ordinary external caller claim.
Only the subsequent notebook password action uses the public app UI.
"""
from corrective_outcomes import posted as require_corrective_outcome
import argparse,base64,hashlib,json,re,shlex,shutil,sqlite3,subprocess,time
from pathlib import Path
import xml.etree.ElementTree as ET
import release_settings_gc_probe as ui
import release_running_task_probe as running
from release_subtasks_probe import replace_database
from live_hierarchy_probe import LiveHierarchy
from audit_editor_revocation_probe import visible
from corrective_release_binding import bind
SOURCE=APK_SHA=None
from audit_editor_peer_probe import frozen_threads,single_pid

OUT=Path('posted-reminder-audit')
BOOK='AuditPostedOwner'
OTHER_BOOK='OtherPostedControl'
OWNER='POSTED_OWNER_TITLE'
UNRELATED='POSTED_UNRELATED_TITLE'
PRIVATE='NEVER_PUBLIC_PRIVATE_TITLE'
GENERIC='Защищённая запись'
PASSWORD='PostedAudit572' # Disposable fixture value, never a user credential.


def records(raw):
    result={}
    for block in re.split(r'(?m)(?=^[ \t]+NotificationRecord\()',raw):
        header=block.splitlines()[0] if block.splitlines() else ''
        if not re.match(r'^[ \t]+NotificationRecord\(',header):continue
        m=re.search(r'\btag=(notels:reminder:[1-9][0-9]*)(?=[\s,)])',header)
        if not m or not re.search(r'\bpkg='+re.escape(ui.PACKAGE)+r'(?=[\s,)])',header):continue
        assert re.search(r'\bid=0\b',header),'Wrong notification numeric identity'
        tag=m.group(1);assert tag not in result,'Duplicate active ordinary reminder identity'
        values=re.findall(r'(?m)^\s+android\.text=String \(([^\n]*)\)\s*$',block)
        assert len(values)==1,'Require one actual notification text extra'
        result[tag]={'text':values[0],'raw':block}
    return result


def owner_action(root,book):
    assert root.tag=='hierarchy' and root.get('root-package')==ui.PACKAGE
    assert re.fullmatch('[0-9a-f]{32}',root.get('nonce',''))
    path=ui.match_path(root,book);assert path,'Exact owner notebook row missing'
    for parent in reversed(path):
        owners=[n for n in parent.iter() if n.get('text') in [BOOK,OTHER_BOOK]]
        actions=[n for n in parent.iter() if n.get('content-desc')=='Действия с блокнотом']
        if len(owners)>1:break
        if len(owners)==1 and owners[0].get('text')==book and len(actions)==1:
            action_path=ui.match_path(parent,'Действия с блокнотом');assert action_path
            node=next((n for n in reversed(action_path) if n.get('clickable')=='true'),None);assert node is not None
            box=ui.bounds(node);assert box;return box
    raise AssertionError('Unique action inside the exact owner notebook required')


def frozen_rows(label):
    pid=single_pid(ui.adb('shell','pidof',ui.PACKAGE));folder=OUT/('fixture-'+label);folder.mkdir()
    remote=f'/data/user/0/{ui.PACKAGE}/databases/notessync.db'
    proof={'pid':pid,'signals':['STOP','CONT'],'target_database_written':False}
    ui.adb('shell','kill','-STOP',pid)
    try:
        def stopped():
            raw=ui.adb('shell',f"grep -H '^State:' /proc/{pid}/task/*/status")
            try:ids=frozen_threads(raw,pid)
            except AssertionError:
                lines=raw.splitlines();assert lines and all(re.fullmatch(r'/proc/'+re.escape(pid)+r'/task/[1-9][0-9]*/status:State:\s+[RSDIT]\s+\([^\n]+\)',x) for x in lines)
                return None
            proof['thread_states']=raw;proof['thread_ids']=ids;return True
        running.wait(stopped,'Fixture group-stop was not published')
        ui.adb('pull',remote,folder/'notessync.db')
        wal=ui.adb('shell','sh','-c',"'if [ -s "+remote+"-wal ]; then echo yes; else echo no; fi'").strip()
        assert wal in ['yes','no'];proof['wal_copied']=wal=='yes'
        if wal=='yes':ui.adb('pull',remote+'-wal',folder/'notessync.db-wal')
        conn=sqlite3.connect(folder/'notessync.db');conn.row_factory=sqlite3.Row
        try:
            conn.execute('PRAGMA query_only=ON')
            assert conn.execute('PRAGMA user_version').fetchone()[0]==21
            assert conn.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()[0]=='0610c5e174dadda504b83c49ec634110'
            rows={table:[dict(r) for r in conn.execute('SELECT * FROM '+table+' ORDER BY id')] for table in ['notes','notebooks']}
        finally:conn.close()
    finally:
        ui.adb('shell','kill','-CONT',pid)
        assert single_pid(ui.adb('shell','pidof',ui.PACKAGE))==pid
    (OUT/(label+'-read.json')).write_text(json.dumps({'rows':rows,'freeze_read':proof},ensure_ascii=False,indent=2))
    shutil.rmtree(folder);return rows


def capture_alerts(label,required):
    ui.adb('shell','cmd','statusbar','expand-notifications')
    ui.wait_for_control(required,package='com.android.systemui')
    ui.snapshot(label,expected_package='com.android.systemui',required_text=required)
    raw=running.notification_dump();(OUT/(label+'-notifications.txt')).write_text(raw)
    return records(raw)


def trace_original_menu_tap():
    # Exact original ui.tap control capture and coordinate computation; no new
    # Android reads, touch actions, retries or sleeps before the injected tap.
    root,path,box=ui.find('Меню')
    argv=['shell','input','tap',(box[0]+box[2])//2,(box[1]+box[3])//2]
    ET.ElementTree(root).write(OUT/'menu-tap-before.xml',encoding='utf-8')
    value={'root_nonce':root.get('nonce'),'root_package':root.get('root-package'),
        'box':box,'argv':argv,'before_monotonic_ns':time.monotonic_ns()}
    value['input_dump_start_monotonic_ns']=time.monotonic_ns()
    input_state=ui.adb('shell','dumpsys','input')
    value['input_dump_end_monotonic_ns']=time.monotonic_ns()
    (OUT/'input-before-menu.txt').write_text(input_state)
    (OUT/'menu-tap.json').write_text(json.dumps(value,indent=2))
    value['result']=ui.adb(*argv);value['after_monotonic_ns']=time.monotonic_ns()
    (OUT/'menu-tap.json').write_text(json.dumps(value,indent=2))


def main():
    global OUT,SOURCE,APK_SHA
    p=argparse.ArgumentParser();p.add_argument('--apk',required=True);p.add_argument('--output',required=True);p.add_argument('--binding',required=True);a=p.parse_args()
    OUT=Path(a.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    SOURCE,APK_SHA=bind(a.apk,a.binding)
    assert hashlib.sha256(Path(a.apk).read_bytes()).hexdigest()==APK_SHA
    helper=LiveHierarchy();helper.prepare();ui.tree=helper.tree;ui.root_device()
    ui.adb('install','-r',a.apk);api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    if api>=33:ui.adb('shell','pm','grant',ui.PACKAGE,'android.permission.POST_NOTIFICATIONS')
    launch=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');assert 'Status: ok' in launch
    ui.wait_for_control('Меню')
    remote=f'/data/user/0/{ui.PACKAGE}/databases/notessync.db'
    running.wait(lambda:subprocess.run(['adb','shell','test','-s',remote],capture_output=True,timeout=15).returncode==0,'Initial Room database missing')
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,remote,target=running.copy_database(OUT/'fixture-input');conn.row_factory=sqlite3.Row
    assert conn.execute('PRAGMA user_version').fetchone()[0]==21
    salt=bytes(range(16));encoded=base64.b64encode(hashlib.pbkdf2_hmac('sha256',PASSWORD.encode(),salt,120000,32)).decode()
    book=running.insert(conn,'notebooks',{'syncId':f'posted-book-{api}','name':BOOK,'createdAt':1000000,'updatedAt':2000000})
    other=running.insert(conn,'notebooks',{'syncId':f'posted-other-{api}','name':OTHER_BOOK,'createdAt':1000000,'updatedAt':2000000})
    at=int(ui.adb('shell','date','+%s').strip())*1000-1000
    fixtures=[]
    for kind,title,book_id,protected in [('owner',OWNER,book,False),('unrelated',UNRELATED,other,False),('generic',PRIVATE,other,True)]:
        values={'syncId':f'posted-note-{api}-{kind}','title':title,'content':'Unchanged synthetic reminder body '+kind,
            'notebookId':book_id,'reminderAt':at,'createdAt':1000000,'updatedAt':2000000,'isProtected':int(protected)}
        if protected:values.update(passwordHash=encoded,passwordSalt=base64.b64encode(salt).decode())
        id=running.insert(conn,'notes',values);fixtures.append({'kind':kind,'id':id,'identity':values['syncId'],'at':at,'tag':f'notels:reminder:{id}'})
    replace_database(conn,target,remote);shutil.rmtree(OUT/'fixture-input')
    raw=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');(OUT/'start.txt').write_text(raw);assert 'Status: ok' in raw and 'Error:' not in raw
    ui.wait_for_control('Меню');pid=single_pid(ui.adb('shell','pidof',ui.PACKAGE));before=frozen_rows('before')
    deliveries=[]
    for f in fixtures:
        args=['am','broadcast','-a','com.notessync.app.ALARM','-d',f'notels://alarm/reminder/{f["id"]}',
            '-n',ui.PACKAGE+'/.reminders.ReminderReceiver','--el','note_id',str(f['id']),'--el','expected_at',str(at),
            '--es','note_sync_id',f['identity'],'--ez','is_timer','false']
        result=ui.adb('shell',shlex.join(args));assert 'Broadcast completed:' in result and 'Permission Denial' not in result
        deliveries.append({'kind':f['kind'],'argv':args,'shell_uid':0,'private_receiver_root_fixture_only':True,'result':result})
    (OUT/'root-fixture-deliveries.json').write_text(json.dumps(deliveries,indent=2))
    expected={f['tag']:(GENERIC if f['kind']=='generic' else OWNER if f['kind']=='owner' else UNRELATED) for f in fixtures}
    running.wait(lambda:all(records(running.notification_dump()).get(k,{}).get('text')==v for k,v in expected.items()),'Original actual reminder publication missing')
    initial=capture_alerts('notifications-before',OWNER)
    assert {k:initial[k]['text'] for k in expected}==expected and PRIVATE not in running.notification_dump()
    ui.adb('shell','cmd','statusbar','collapse');ui.wait_for_control('Меню');trace_original_menu_tap()
    root=ui.wait_for_control(BOOK);box=owner_action(root,BOOK);ui.adb('shell','input','tap',(box[0]+box[2])//2,(box[1]+box[3])//2)
    ui.wait_for_control('Защитить паролем');ui.tap('Защитить паролем')
    ui.wait_for_control('Пароль блокнота');ui.tap('Пароль');ui.adb('shell','input','text',PASSWORD)
    ui.tap('Повторите пароль');ui.adb('shell','input','text',PASSWORD)
    ui.wait_for_root(ui.PACKAGE,lambda r:any(n.get('enabled')=='true' and n.get('clickable')=='true' and ui.match_path(n,'Сохранить') for n in r.iter()),description='Both actual password fields accepted')
    ui.snapshot('protect-dialog',expected_package=ui.PACKAGE,required_text='Повторите пароль');ui.tap('Сохранить')
    ui.wait_for_root(ui.PACKAGE,lambda r:ui.match_path(r,BOOK) is not None and ui.match_path(r,'Пароль блокнота') is None,description='Password dialog dismissed')
    n=0
    def committed():
        nonlocal n
        n+=1;rows=frozen_rows('protected-'+str(n));row=next(r for r in rows['notebooks'] if r['id']==book)
        return rows if row['isProtected']==1 else None
    after=running.wait(committed,'Actual notebook protection did not commit')
    assert before['notes']==after['notes'],'Public notebook protection must not edit any whole NoteEntity'
    owned=next(r for r in after['notebooks'] if r['id']==book);old=next(r for r in before['notebooks'] if r['id']==book)
    changed={'isProtected','passwordHash','passwordSalt','updatedAt','dirty'}
    assert {k:v for k,v in old.items() if k not in changed}=={k:v for k,v in owned.items() if k not in changed}
    assert owned['updatedAt']>old['updatedAt'] and owned['dirty']==1
    assert hashlib.pbkdf2_hmac('sha256',PASSWORD.encode(),base64.b64decode(owned['passwordSalt']),120000,32)==base64.b64decode(owned['passwordHash'])
    assert [r for r in before['notebooks'] if r['id']!=book]==[r for r in after['notebooks'] if r['id']!=book]
    root=ui.wait_for_control(BOOK);box=owner_action(root,BOOK);ui.adb('shell','input','tap',(box[0]+box[2])//2,(box[1]+box[3])//2)
    ui.wait_for_control('Заблокировать');ui.snapshot('protected-menu',expected_package=ui.PACKAGE,required_text='Заблокировать');ui.adb('shell','input','keyevent','KEYCODE_BACK')
    final=capture_alerts('notifications-after',UNRELATED)
    for f in fixtures:
        if f['kind']!='owner':assert final[f['tag']]['text']==expected[f['tag']]
    owner_tag=next(f['tag'] for f in fixtures if f['kind']=='owner');actual=final.get(owner_tag,{}).get('text')
    assert actual in [None,GENERIC],'Protecting the owner must remove or mask its previously posted title'
    assert single_pid(ui.adb('shell','pidof',ui.PACKAGE))==pid
    result={'status':'actual_corrective_probe_success_NOT_full_release_gate','api':api,'source':SOURCE,'apk_sha256':APK_SHA,'pid':pid,
        'fixtures':fixtures,'initial_notification_text':expected,'after_owner_text':actual,'owner_text_masked_or_cancelled':actual!=OWNER,
        'public_protectNotebook_UI_and_actual_PBKDF2_verified':True,'whole_notes_unchanged':True,'unrelated_book_and_alerts_unchanged':True,
        'receiver_trigger':'ROOT_private_receiver_fixture_broadcast_NOT_external_caller_or_real_alarm_scheduler_measurement',
        'freeze_read_only_same_pid':True,'actual_signed_notels_apk':True,'physical_phone':False}
    require_corrective_outcome(result)
    (OUT/'posted-observations.json').write_text(json.dumps(result,ensure_ascii=False,indent=2));print(json.dumps(result,ensure_ascii=False))


if __name__=='__main__':
    try:main()
    except BaseException as error:
        OUT.mkdir(parents=True,exist_ok=True);(OUT/'posted-failure.json').write_text(json.dumps({'type':type(error).__name__,'message':str(error)}))
        for label,args in [('window',['shell','dumpsys','window','windows']),('input',['shell','dumpsys','input']),('notifications',['shell','dumpsys','notification','--noredact']),('activities',['shell','dumpsys','activity','activities']),('crash',['shell','logcat','-b','crash','-d'])]:
            try:(OUT/('failure-'+label+'.txt')).write_text(ui.adb(*args))
            except BaseException:pass
        try:ui.snapshot('posted-failure')
        except BaseException:pass
        raise
