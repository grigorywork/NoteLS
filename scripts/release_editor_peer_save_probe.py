"""Corrective73 probe copied from immutable audit evidence; assertions now require the corrected outcome.
No actual APK execution is implied by source preparation.
"""
"""Immutable release observations. Public editor actions; root reads only synthetic emulator fixtures."""
from corrective_outcomes import peer as require_corrective_outcome
import argparse,hashlib,json,re,shutil,sqlite3,subprocess
from pathlib import Path
import release_settings_gc_probe as ui
import release_running_task_probe as running
from release_subtasks_probe import replace_database
from live_hierarchy_probe import LiveHierarchy
from audit_editor_revocation_probe import new_task_flags,task_id,visible
from corrective_release_binding import bind
SOURCE=APK_SHA=None
OUT=Path('peer-audit')


def frozen_threads(raw,pid):
    assert re.fullmatch(r'[1-9][0-9]*',pid),'Require one positive fixture PID'
    rows=[line for line in raw.splitlines() if line.strip()]
    assert rows,'No native thread states'
    seen=set()
    for line in rows:
        m=re.fullmatch(r'/proc/'+re.escape(pid)+r'/task/([1-9][0-9]*)/status:State:\s+T\s+\(stopped\)',line)
        assert m,'All fixture threads must be stopped before copying DB/WAL'
        seen.add(m.group(1))
    assert pid in seen and len(seen)==len(rows),'Main thread/unique states required'
    return sorted(seen,key=int)


def single_pid(raw):
    pid=raw.strip();assert re.fullmatch(r'[1-9][0-9]*',pid),'Require exactly one NoteLS process'
    return pid


def read_live(label,id):
    """Freeze/resume same fixture process only for a consistent read; no live DB writes or app hooks."""
    pid=single_pid(ui.adb('shell','pidof',ui.PACKAGE));folder=OUT/('fixture-'+label);folder.mkdir()
    remote=f'/data/user/0/{ui.PACKAGE}/databases/notessync.db'
    proof={'pid':pid,'signals':['STOP','CONT'],'target_database_written':False}
    ui.adb('shell','kill','-STOP',pid)
    try:
        def stopped():
            raw=ui.adb('shell',f"grep -H '^State:' /proc/{pid}/task/*/status")
            try:ids=frozen_threads(raw,pid)
            except AssertionError:
                # Only a well-formed transition to group-stop may wait. Wrong identity/data stay fatal.
                lines=raw.splitlines()
                assert lines and all(re.fullmatch(r'/proc/'+re.escape(pid)+r'/task/[1-9][0-9]*/status:State:\s+[RSDIT]\s+\([^\n]+\)',x) for x in lines)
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
            row=conn.execute('SELECT * FROM notes WHERE id=?',(id,)).fetchone();assert row is not None
            value=dict(row)
        finally:conn.close()
    finally:
        ui.adb('shell','kill','-CONT',pid)
        assert single_pid(ui.adb('shell','pidof',ui.PACKAGE))==pid
    (OUT/(label+'-read.json')).write_text(json.dumps({'snapshot':value,'freeze_read':proof},indent=2))
    shutil.rmtree(folder)
    return value


def open_editor(id,identity,label,new_task=False):
    args=['shell','am','start','-W']
    if new_task:args.extend(new_task_flags())
    args+=['-n',ui.PACKAGE+'/.MainActivity','-a','com.notessync.app.widget.OPEN_NOTE',
           '--el','widgetNoteId',id,'--es','widgetNoteSyncId',identity]
    raw=ui.adb(*args);(OUT/(label+'-start.txt')).write_text(raw)
    assert 'Status: ok' in raw and 'Error:' not in raw


def task_evidence(label):
    raw=ui.adb('shell','dumpsys','activity','activities');id=task_id(raw)
    (OUT/(label+'-task.txt')).write_text(raw)
    return id,single_pid(ui.adb('shell','pidof',ui.PACKAGE))


def favorite():
    ui.wait_for_control('Действия');ui.tap('Действия')
    ui.wait_for_control('Избранное');ui.tap('Избранное')
    ui.wait_for_root(ui.PACKAGE,lambda r:ui.match_path(r,'Избранное') is None,description='favorite menu dismissed')


def prepare_final_snapshot(label,root,pid,body):
    """Only after the favorite outcome: restore the public viewport for unchanged title/body assertions."""
    (OUT/(label+'-final-before-viewport.xml')).write_text(__import__('xml.etree.ElementTree',fromlist=['tostring']).tostring(root,encoding='unicode'))
    raw=ui.adb('shell','dumpsys','input_method')
    (OUT/(label+'-final-input-method.txt')).write_text(raw)
    target=next(n for n in root.iter() if n.get('text')==body)
    m=re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',target.get('bounds',''));assert m
    left,top,right,bottom=map(int,m.groups());assert right>left and bottom-top>=120
    matches=re.findall(r'(?:mInputShown|mIsInputViewShown)=(true|false)',raw)
    assert matches,'Require actual native keyboard visibility before any Back action'
    shown='true' in matches
    actions=[]
    if shown:
        argv=['shell','input','keyevent','KEYCODE_BACK'];result=ui.adb(*argv);actions.append({'argv':argv,'result':result})
    x=(left+right)//2;start=top+(bottom-top)//4;end=top+3*(bottom-top)//4
    argv=['shell','input','swipe',x,start,x,end,250]
    result=ui.adb(*argv);actions.append({'argv':argv,'result':result})
    assert single_pid(ui.adb('shell','pidof',ui.PACKAGE))==pid
    (OUT/(label+'-final-viewport.json')).write_text(json.dumps({'only_after_favorite_commit':True,
        'pid':pid,'root_nonce':root.get('nonce'),'body_bounds':[left,top,right,bottom],
        'keyboard_shown':shown,'actions':actions,'no_document_input_or_timeout_change':True},indent=2))


def invariant(before,after):
    allowed={'content','isFavorite','updatedAt','dirty'}
    assert {k:v for k,v in before.items() if k not in allowed}=={k:v for k,v in after.items() if k not in allowed},'Unrelated fixture identity/metadata changed'
    assert after['updatedAt']>=before['updatedAt'] and not after['isDeleted'] and not after['isPurged']


def observe_case(case):
    label=case['label'];id=case['id'];identity=case['identity'];old=case['body'];expected=old+' PEER_B'
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    open_editor(id,identity,label+'-first')
    ui.wait_for_root(ui.PACKAGE,lambda r:visible(r,old),description='first editor original body')
    ui.snapshot(label+'-first',expected_package=ui.PACKAGE,required_text=old)
    first,pid=task_evidence(label+'-first')
    before=read_live(label+'-baseline',id);assert before['content']==old and before['isFavorite']==0
    if case['peer']:
        open_editor(id,identity,label+'-second',True)
        ui.wait_for_root(ui.PACKAGE,lambda r:visible(r,old),description='second editor original body')
        second,pid2=task_evidence(label+'-second');assert second!=first and pid2==pid
        ui.tap(old);ui.adb('shell','input','keyevent','KEYCODE_MOVE_END');ui.adb('shell','input','text','%sPEER_B')
        ui.wait_for_root(ui.PACKAGE,lambda r:visible(r,expected),description='public second editor text input')
        number=0
        def saved():
            nonlocal number
            number+=1;value=read_live(label+'-peer-'+str(number),id)
            return value if value['content']==expected else None
        peer=running.wait(saved,'Second editor actual body did not commit in existing15s')
        assert peer['syncId']==identity and peer['isFavorite']==0;invariant(before,peer)
        ui.snapshot(label+'-second-saved',expected_package=ui.PACKAGE,required_text=expected)
        raw=ui.adb('shell','am','task','focus',first);(OUT/(label+'-return-focus.txt')).write_text(raw)
        running.wait(lambda:task_id(ui.adb('shell','dumpsys','activity','activities'))==first,'Original editor task not focused')
        assert single_pid(ui.adb('shell','pidof',ui.PACKAGE))==pid
        ui.wait_for_root(ui.PACKAGE,lambda r:ui.match_path(r,'Действия') is not None,description='original editor toolbar restored')
        ui.snapshot(label+'-returned',expected_package=ui.PACKAGE,required_text='Peer_'+label)
        before_favorite=read_live(label+'-before-favorite',id);assert before_favorite==peer,'Returning to first task unexpectedly wrote second revision before favorite'
    else:
        peer=None;second=None
    favorite();number=0
    def committed():
        nonlocal number
        number+=1;value=read_live(label+'-favorite-'+str(number),id)
        return value if value['isFavorite']==1 else None
    after=running.wait(committed,'Public favorite did not commit in existing15s')
    invariant(before,after)
    if not case['peer']:assert after['content']==old,'Single-editor control changed body'
    else:assert after['content'] in [old,expected],'Unexpected third body, not a classified observation'
    final_root=ui.wait_for_root(ui.PACKAGE,lambda root:visible(root,expected if case['peer'] else old),description='committed peer body visible after favorite')
    if case['peer']:
        prepare_final_snapshot(label,final_root,pid,expected)
    ui.snapshot(label+'-after-favorite',expected_package=ui.PACKAGE,required_text=expected if case['peer'] else old)
    final_task,final_pid=task_evidence(label+'-after');assert final_task==first and final_pid==pid
    assert read_live(label+'-snapshot-ready',id)==after,'Viewport preparation must not change any whole-row field'
    return {'label':label,'id':id,'identity':identity,'peer':case['peer'],'task':case['task'],
        'first_task':first,'second_task':second,'pid':pid,'before':before,'peer_saved':peer,'after_favorite':after,
        'expected_peer_body':expected if case['peer'] else old,'peer_body_preserved':not case['peer'] or after['content']==expected,
        'public_body_input_in_second_only':case['peer'],'favorite_in_first_only':True,
        'freeze_read_only_same_pid':True,'outcome':'actual_corrective_probe_success_NOT_full_release_gate'}


def main():
    global OUT,SOURCE,APK_SHA
    p=argparse.ArgumentParser();p.add_argument('--apk',required=True);p.add_argument('--output',required=True);p.add_argument('--binding',required=True);a=p.parse_args()
    OUT=Path(a.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    SOURCE,APK_SHA=bind(a.apk,a.binding)
    assert hashlib.sha256(Path(a.apk).read_bytes()).hexdigest()==APK_SHA
    helper=LiveHierarchy();helper.prepare();ui.tree=helper.tree;ui.root_device()
    ui.adb('install','-r',a.apk);api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    raw=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');assert 'Status: ok' in raw
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,remote,target=running.copy_database(OUT/'fixture-input')
    assert conn.execute('PRAGMA user_version').fetchone()==(21,)
    assert conn.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()==('0610c5e174dadda504b83c49ec634110',)
    cases=[]
    for task in [False,True]:
        for peer in [False,True]:
            label=('task' if task else 'plain')+('-peer' if peer else '-control');identity=f'audit-peer-{api}-{label}';body='Original_'+label.replace('-','_')
            id=running.insert(conn,'notes',{'syncId':identity,'title':'Peer_'+label,'content':body,'isTask':int(task),
                'createdAt':1000000,'updatedAt':2000000})
            cases.append({'label':label,'id':id,'identity':identity,'body':body,'task':task,'peer':peer})
    replace_database(conn,target,remote);shutil.rmtree(OUT/'fixture-input')
    results=[observe_case(case) for case in cases]
    assert all(row['peer_body_preserved'] for row in results),'A favorite-only save must preserve the peer body'
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    report={'status':'actual_corrective_probe_success_NOT_full_release_gate','api':api,'source':SOURCE,'apk_sha256':APK_SHA,
        'cases':results,'public_editors_and_favorite':True,'root_read_freeze_explicitly_measured':True,
        'runtime_db_mutation_only_public_ui_after_initial_seed':True,'actual_immutable_signed_notels_apk':True,'physical_phone':False}
    require_corrective_outcome(results)
    (OUT/'peer-observations.json').write_text(json.dumps(report,indent=2));print(json.dumps({'api':api,'status':report['status'],'peer_preserved':[x['peer_body_preserved'] for x in results]}))

if __name__=='__main__':
    try:main()
    except BaseException as error:
        OUT.mkdir(parents=True,exist_ok=True)
        (OUT/'peer-failure.json').write_text(json.dumps({'type':type(error).__name__,'message':str(error)}))
        for name,args in [('activities',['shell','dumpsys','activity','activities']),('crash',['shell','logcat','-b','crash','-d'])]:
            try:(OUT/('failure-'+name+'.txt')).write_text(ui.adb(*args))
            except BaseException:pass
        try:ui.snapshot('peer-failure')
        except BaseException:pass
        raise
