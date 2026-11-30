"""Corrective73 probe copied from immutable audit evidence; assertions now require the corrected outcome.
No actual APK execution is implied by source preparation.
"""
"""Immutable72 recovery observations on disposable emulators, no user/physical data.

Root seeds existing-style persisted reminders and the documented durable recovery prefs
BEFORE process launch. The unchanged application alone calls AlarmManager. No quota,
exact-alarm permission, time, or application timeout is altered.
"""
from corrective_outcomes import capacity as require_corrective_outcome
import argparse,hashlib,json,re,shutil,sqlite3,subprocess,time
from pathlib import Path
import xml.etree.ElementTree as ET
import release_settings_gc_probe as ui
import release_running_task_probe as running
from release_subtasks_probe import replace_database
from live_hierarchy_probe import LiveHierarchy
from corrective_release_binding import bind
SOURCE=APK_SHA=None

OUT=Path('alarm-capacity-audit')

def active_alarms(raw):
    lines=raw.splitlines();rows=[];tokens=set()
    for i,line in enumerate(lines):
        m=re.fullmatch(r'\s+(RTC_WAKEUP|RTC|ELAPSED_WAKEUP|ELAPSED) #\d+: Alarm\{([^\n]+)\}',line)
        if not m or not m[2].endswith(' '+ui.PACKAGE):continue
        assert m[1]=='RTC_WAKEUP' and ' type 0 ' in m[2]
        token=m[2].split()[0];assert token not in tokens;tokens.add(token)
        at=re.search(r' (?:origWhen|when) (\d+)(?: |$)',m[2]);assert at
        assert i+1<len(lines) and re.fullmatch(r'\s+tag=\*walarm\*:com\.notessync\.app\.ALARM',lines[i+1])
        rows.append({'token':token,'at':int(at[1]),'header':line,'tag':lines[i+1]})
    return rows

def prefs(raw):
    root=ET.fromstring(raw);assert root.tag=='map'
    values={}
    for node in root:
        key=node.get('name');assert key not in values
        if key=='pending':assert node.tag=='boolean' and node.get('value') in ['true','false'];values[key]=node.get('value')=='true'
        elif key in ['cursor','revision']:assert node.tag=='long';values[key]=int(node.get('value'))
        else:raise AssertionError('Unexpected recovery preference key')
    assert set(values)=={'pending','cursor','revision'};return values

def whole_rows(connection):
    connection.row_factory=sqlite3.Row
    return {table:[dict(r) for r in connection.execute('SELECT * FROM '+table+' ORDER BY id')] for table in ['notes','notebooks']}

def assert_home(root):
    assert root.tag=='hierarchy' and root.get('root-package')==ui.PACKAGE
    assert re.fullmatch('[a-f0-9]{32}',root.get('nonce','')),'Fresh recorded app XML required'
    assert any((n.get('text')=='Меню' or n.get('content-desc')=='Меню') and ui.bounds(n) for n in root.iter()),'Visible exact Menu accessibility control missing'

def snapshot_home(label):
    # The actual top-bar Menu is an icon description, not a visible text caption.
    # Validate the recorded fresh XML after capture, retaining package/nonce/bounds.
    ui.snapshot(label,expected_package=ui.PACKAGE)
    assert_home(ET.parse(OUT/(label+'.xml')).getroot())

def wait_no_target_alarms():
    def empty():
        raw=ui.adb('shell','dumpsys','alarm')
        assert raw.startswith('Current Alarm Manager state:'),'Malformed alarm dump cannot prove cleanup'
        return raw if not active_alarms(raw) else None
    # force-stop removal is published asynchronously by the actual service.
    return running.wait(empty,'Stopped fixture retained old alarm')

def isolate_disposable_fixture():
    # Serial probes leave their own synthetic rows behind. This module requires
    # the same empty baseline as its standalone positive/quota measurements.
    assert ui.adb('shell','getprop','ro.kernel.qemu').strip()=='1','Never clear a physical/user device'
    argv=['shell','pm','clear',ui.PACKAGE]
    result=ui.adb(*argv)
    assert result.strip()=='Success','Disposable fixture isolation must actually succeed'
    collapse=['shell','cmd','statusbar','collapse']
    collapsed=ui.adb(*collapse) # The preceding posted-alert probe leaves SystemUI open.
    (OUT/'fixture-isolation.json').write_text(json.dumps({'qemu':'1','package':ui.PACKAGE,
        'argv':argv,'result':result.strip(),'collapse_argv':collapse,'collapse_result':collapsed,
        'before_application_launch':True},indent=2))

def seed_recovery(uid):
    remote=f'/data/user/0/{ui.PACKAGE}/shared_prefs';target=remote+'/alarm_recovery.xml'
    initial='<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><boolean name="pending" value="true"/><long name="cursor" value="0"/><long name="revision" value="1"/></map>'
    local=OUT/'seed-recovery.xml';local.write_text(initial)
    ui.adb('shell','mkdir','-p',remote);ui.adb('shell','chown',f'{uid}:{uid}',remote);ui.adb('shell','chmod','700',remote)
    ui.adb('push',local,'/data/local/tmp/notels-alarm-capacity.xml')
    ui.adb('shell',f'cat /data/local/tmp/notels-alarm-capacity.xml > {target}')
    ui.adb('shell','rm','-f',target+'.bak','/data/local/tmp/notels-alarm-capacity.xml')
    ui.adb('shell','chown',f'{uid}:{uid}',target);ui.adb('shell','chmod','600',target);ui.adb('shell','restorecon','-R',remote)
    assert prefs(ui.adb('shell','cat',target))=={'pending':True,'cursor':0,'revision':1}
    return target

def observe(label,count,api,uid,baseline,remote):
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    wait_no_target_alarms()
    folder=OUT/('fixture-'+label);folder.mkdir();target=folder/'notessync.db';shutil.copyfile(baseline,target)
    conn=sqlite3.connect(target);assert conn.execute('SELECT COUNT(*) FROM notes').fetchone()==(0,)
    now=int(ui.adb('shell','date','+%s').strip())*1000;base=now+7*86400000
    for i in range(count):
        running.insert(conn,'notes',{'syncId':f'quota-{api}-{label}-{i}','title':f'Quota fixture {i:03d}',
            'content':'Exact synthetic recovery body','reminderAt':base+i*60000,'createdAt':1000000,'updatedAt':2000000})
    before=whole_rows(conn);replace_database(conn,target,remote);shutil.rmtree(folder)
    pref=seed_recovery(uid);ui.adb('shell','logcat','-c')
    launch=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');(OUT/(label+'-start.txt')).write_text(launch)
    assert 'Status: ok' in launch and 'Error:' not in launch
    ui.wait_for_control('Меню');pid=running.process_id();assert re.fullmatch('[1-9][0-9]*',pid)
    started=time.monotonic();observed=[];current=None
    until=started+15
    while time.monotonic()<until:
        raw=ui.adb('shell','cat',pref);current=prefs(raw);observed.append({'elapsed_ms':int((time.monotonic()-started)*1000),**current})
        if not current['pending']:break
        time.sleep(.2)
    assert current is not None
    (OUT/(label+'-recovery.xml')).write_text(raw)
    alarm=ui.adb('shell','dumpsys','alarm');(OUT/(label+'-alarms.txt')).write_text(alarm);rows=active_alarms(alarm)
    log=ui.adb('shell','logcat','-d','-v','threadtime','-s','AlarmManager:W','AlarmManagerService:W','*:S');(OUT/(label+'-alarm-log.txt')).write_text(log)
    assert {x['at'] for x in rows}<=set(range(base,base+count*60000,60000)) and len({x['at'] for x in rows})==len(rows)
    assert all(x['at']>now+86400000 for x in rows),'Only farfuture fixture alarms allowed'
    if label=='small':assert not current['pending'] and len(rows)==count,'Small positive recovery must actually schedule every reminder'
    assert len(rows)==count or current['pending'],'Rejected OS publication must remain durably pending'
    snapshot_home(label+'-home')
    assert running.process_id()==pid
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,_,_=running.copy_database(OUT/('fixture-final-'+label));after=whole_rows(conn);conn.close()
    assert before==after,'Recovery must not edit whole persisted notes/notebooks'
    shutil.rmtree(OUT/('fixture-final-'+label))
    (OUT/(label+'-rows.json')).write_text(json.dumps({'before':before,'after':after},ensure_ascii=False,indent=2))
    maximum=re.findall(r'(?m)^\s*max_alarms_per_uid=(\d+)\s*$',alarm);assert len(maximum)<=1
    event={'label':label,'requested_count':count,'actual_alarm_count':len(rows),'uid':uid,'pid':pid,'initial_future_base':base,
        'device_now_before_launch':now,'recovery':current,'recovery_observations':observed,'platform_max_alarms_per_uid':int(maximum[0]) if maximum else None,
        'whole_notes_and_notebooks_unchanged':True,'missing_after_recovery_marked_complete':not current['pending'] and len(rows)<count,
        'quota_message_present_for_package':'Maximum limit of concurrent alarms' in log and ('callingPackage: '+ui.PACKAGE) in log,
        'no_limit_timeout_permission_or_clock_override':True}
    require_corrective_outcome(event)
    (OUT/(label+'-observation.json')).write_text(json.dumps(event,indent=2));return event

def main():
    global OUT,SOURCE,APK_SHA
    p=argparse.ArgumentParser();p.add_argument('--apk',required=True);p.add_argument('--output',required=True);p.add_argument('--binding',required=True);a=p.parse_args()
    OUT=Path(a.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    SOURCE,APK_SHA=bind(a.apk,a.binding)
    assert hashlib.sha256(Path(a.apk).read_bytes()).hexdigest()==APK_SHA
    helper=LiveHierarchy();helper.prepare();ui.tree=helper.tree;ui.root_device()
    ui.adb('install','-r',a.apk);api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    isolate_disposable_fixture()
    uid_text=ui.adb('shell','cmd','package','list','packages','-U',ui.PACKAGE);(OUT/'target-uid.txt').write_text(uid_text)
    uid=re.findall(r'^package:com\.notessync\.app uid:(\d+)\s*$',uid_text,re.M);assert len(uid)==1 and int(uid[0])>=10000;uid=int(uid[0])
    raw=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');assert 'Status: ok' in raw
    ui.wait_for_control('Меню');remote=f'/data/user/0/{ui.PACKAGE}/databases/notessync.db'
    running.wait(lambda:subprocess.run(['adb','shell','test','-s',remote],capture_output=True,timeout=15).returncode==0,'Room missing')
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,remote,baseline=running.copy_database(OUT/'fixture-baseline')
    assert conn.execute('PRAGMA user_version').fetchone()==(21,) and conn.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()==('0610c5e174dadda504b83c49ec634110',)
    assert conn.execute('SELECT COUNT(*) FROM notes').fetchone()==(0,)
    assert conn.execute('SELECT COUNT(*) FROM notebooks').fetchone()==(0,)
    conn.close()
    values=[observe(label,count,api,uid,baseline,remote) for label,count in [('small',10),('large',501)]]
    shutil.rmtree(OUT/'fixture-baseline')
    final=wait_no_target_alarms();(OUT/'after-stop-alarms.txt').write_text(final)
    (OUT/'capacity-observations.json').write_text(json.dumps({'status':'actual_corrective_probe_success_NOT_full_release_gate','api':api,'source':SOURCE,'apk_sha256':APK_SHA,
        'cases':values,'persisted_root_fixture_before_launch_only':True,'actual_signed73_AlarmReconciler_and_AlarmManager':True,'farfuture_alarms_cancelled_after_stop':True,
        'physical_phone':False,'battery_measured':False},indent=2))
    print(json.dumps({'api':api,'requested_vs_actual':[(x['requested_count'],x['actual_alarm_count'],x['recovery']['pending']) for x in values]}))

if __name__=='__main__':
    try:main()
    except BaseException as error:
        OUT.mkdir(parents=True,exist_ok=True);(OUT/'capacity-failure.json').write_text(json.dumps({'type':type(error).__name__,'message':str(error)}))
        for label,args in [('alarm',['shell','dumpsys','alarm']),('crash',['shell','logcat','-b','crash','-d'])]:
            try:(OUT/('failure-'+label+'.txt')).write_text(ui.adb(*args))
            except BaseException:pass
        try:ui.snapshot('capacity-failure')
        except BaseException:pass
        raise
