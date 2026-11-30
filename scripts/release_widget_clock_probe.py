"""Actual public month host, ROOT cold explicit clock events and native RTC nonwakeup lifetime.
No wall-clock/timezone/OS quota override. Synthetic stale RemoteViews are local to the helper view,
not NoteLS data or AppWidgetService. Natural midnight and physical battery are not measured.
"""
import argparse,datetime,hashlib,json,re,shlex,subprocess,time,uuid
from pathlib import Path
from zoneinfo import ZoneInfo
import xml.etree.ElementTree as ET
import release_settings_gc_probe as ui
import release_running_task_probe as running
from live_hierarchy_probe import LiveHierarchy
from widget_clock_host_probe import WidgetClockHost,PACKAGE
from corrective_release_binding import bind
OUT=Path('widget-clock-proof')
ACTION='com.notessync.app.widget.DAY_BOUNDARY'
OLD='Previous date snapshot'


def boundary_alarms(raw):
    lines=raw.splitlines();found=[]
    assert 'Alarm' in raw,'Not an actual alarm service dump'
    for i,line in enumerate(lines):
        match=re.fullmatch(r'\s+(RTC_WAKEUP|RTC|ELAPSED_WAKEUP|ELAPSED) #\d+: Alarm\{([^\n]+) com\.notessync\.app\}',line)
        if not match:continue
        assert i+1<len(lines)
        if lines[i+1].strip()!='tag=*alarm*:'+ACTION:continue
        assert match[1]=='RTC' and ' type 1 ' in ' '+match[2]+' ','Clock boundary must never wake the device'
        epoch=re.search(r' (?:origWhen|when) (\d+)(?: |$)',' '+match[2]+' ');assert epoch
        found.append(int(epoch[1]))
    assert len(found)==len(set(found)),'Duplicate boundary publication'
    return found


def report_valid(value,nonce,mode):
    assert value['nonce']==nonce and value['mode']==mode and value['status']=='success'
    assert value['host_pid']>0 and value['native_now']>0
    date=datetime.datetime.fromtimestamp(value['native_now']/1000,ZoneInfo(value['zone'])).date()+datetime.timedelta(days=1)
    next_at=int(datetime.datetime.combine(date,datetime.time(),ZoneInfo(value['zone'])).timestamp()*1000)
    assert value['next_midnight']==next_at
    if mode=='stale':assert value['updates']==0 and value['stale_visible'] is True
    if mode in ['bind','watch']:assert value['updates']>0 and value['stale_visible'] is False and value['title'] and value['title']!=OLD
    if mode=='delete':assert value['widget_id']==-1 and value['owned_ids']==[]
    else:assert value['widget_id']>0 and value['owned_ids']==[value['widget_id']]
    return value


def armed_valid(value,nonce,host_pid,widget_id):
    assert value['status']=='armed' and value['mode']=='watch' and value['nonce']==nonce
    assert value['host_pid']==host_pid and value['widget_id']==widget_id
    assert value['updates']==0 and value['stale_visible'] is True
    return value


def receive_armed(label,nonce,host_pid,widget_id):
    remote=f'/sdcard/Android/data/{PACKAGE}/files/clock-armed.json'
    def read():
        raw=subprocess.run(['adb','shell','cat',remote],capture_output=True,text=True,timeout=15)
        if raw.returncode==1 and 'No such file' in raw.stderr+raw.stdout:return None
        assert raw.returncode==0,raw.stderr
        value=json.loads(raw.stdout)
        if value.get('nonce')!=nonce:return None
        return armed_valid(value,nonce,host_pid,widget_id)
    result=running.wait(read,'Current clock host was not armed on the stale view',seconds=20)
    (OUT/(label+'-armed-report.json')).write_text(json.dumps(result,indent=2))
    return result


def start(mode,label):
    nonce=uuid.uuid4().hex
    args=['shell','am','start','-W','-f','0x24000000','-n',PACKAGE+'/.HostActivity','--es','mode',mode,'--es','nonce',nonce]
    raw=ui.adb(*args);assert 'Status: ok' in raw and 'Error:' not in raw
    (OUT/(label+'-launch.json')).write_text(json.dumps({'args':args,'output':raw,'nonce':nonce,'mode':mode},indent=2))
    return nonce


def receive(mode,label,nonce):
    remote=f'/sdcard/Android/data/{PACKAGE}/files/clock.json'
    def read():
        value=subprocess.run(['adb','shell','cat',remote],capture_output=True,text=True,timeout=15)
        if value.returncode==1 and 'No such file' in value.stderr+value.stdout:return None
        assert value.returncode==0,value.stderr
        report=json.loads(value.stdout)
        if report.get('nonce')!=nonce:return None # Only an older atomic helper report; never accept it as current.
        (OUT/(label+'-raw-report.json')).write_text(value.stdout) # Retain the original current report even if strict validation fails.
        report_valid(report,nonce,mode);return report
    result=running.wait(read,'Current clock host report missing',seconds=20)
    (OUT/(label+'-report.json')).write_text(json.dumps(result,indent=2));return result


def capture(label,nonce,required):
    ui.snapshot(label,expected_package=PACKAGE,required_text=required)
    root=ET.parse(OUT/(label+'.xml')).getroot()
    assert root.get('root-package')==PACKAGE
    assert any(n.get('content-desc')=='clock-host:'+nonce and ui.bounds(n) for n in root.iter()),'Recorded screenshot must match the native host event nonce'


def main():
    global OUT
    parser=argparse.ArgumentParser();parser.add_argument('--apk',required=True);parser.add_argument('--binding',required=True);parser.add_argument('--output',required=True);args=parser.parse_args()
    source,apk=bind(args.apk,args.binding);OUT=Path(args.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    hierarchy=LiveHierarchy();hierarchy.prepare();ui.tree=hierarchy.tree;ui.root_device()
    ui.adb('install','-r',args.apk);api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    assert 'Success' in ui.adb('shell','pm','clear',ui.PACKAGE),'Only the disposable emulator fixture data is reset'
    ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');ui.wait_for_control('Меню')
    helper=WidgetClockHost()
    try:
        helper.prepare();nonce=start('bind','bound');initial=receive('bind','bound',nonce)
        capture('bound',nonce,initial['title'])
        raw=ui.adb('shell','dumpsys','alarm');(OUT/'bound-alarms.txt').write_text(raw)
        assert boundary_alarms(raw)==[initial['next_midnight']]
        host_pid=initial['host_pid'];widget_id=initial['widget_id'];events=[]
        for key,action in [('date','android.intent.action.DATE_CHANGED'),('time','android.intent.action.TIME_SET'),('zone','android.intent.action.TIMEZONE_CHANGED')]:
            control=start('stale',key+'-stale');stale=receive('stale',key+'-stale',control)
            assert stale['host_pid']==host_pid and stale['widget_id']==widget_id
            capture(key+'-stale',control,OLD)
            pid=running.process_id();assert re.fullmatch('[1-9][0-9]*',pid)
            (OUT/(key+'-old-pid.txt')).write_text(pid+'\n')
            ui.adb('shell','kill','-9',pid)
            absent=subprocess.run(['adb','shell','pidof',ui.PACKAGE],capture_output=True,text=True,timeout=15)
            assert absent.returncode==1 and not absent.stdout.strip(),'Actual NoteLS process must be absent before the cold event'
            event_nonce=start('watch',key+'-after')
            armed=receive_armed(key,event_nonce,host_pid,widget_id)
            post_arm=subprocess.run(['adb','shell','pidof',ui.PACKAGE],capture_output=True,text=True,timeout=15)
            assert post_arm.returncode==1 and not post_arm.stdout.strip(),'Arming the public host must not restart NoteLS before the clock broadcast'
            command=['shell','am','broadcast','-a',action,'-n',ui.PACKAGE+'/.widget.CalendarWidgetProvider']
            result=ui.adb(*command);assert 'Broadcast completed:' in result and 'Permission Denial' not in result
            fresh=receive('watch',key+'-after',event_nonce)
            assert fresh['host_pid']==host_pid and fresh['widget_id']==widget_id
            capture(key+'-after',event_nonce,fresh['title'])
            new_pid=running.process_id();assert re.fullmatch('[1-9][0-9]*',new_pid) and new_pid!=pid
            (OUT/(key+'-new-pid.txt')).write_text(new_pid+'\n')
            (OUT/(key+'-processes.txt')).write_text(ui.adb('shell','dumpsys','activity','processes'))
            value={'action':action,'command':command,'result':result,'root_fixture_explicit_protected_broadcast':True,
                'old_pid':pid,'new_pid':new_pid,'absence_before_broadcast':{'args':absent.args,'exit_code':absent.returncode,'stdout':absent.stdout,'stderr':absent.stderr},
                'armed_report':armed,'absence_after_host_armed':{'args':post_arm.args,'exit_code':post_arm.returncode,'stdout':post_arm.stdout,'stderr':post_arm.stderr},
                'stale_report':stale,'fresh_report':fresh,'synthetic_stale_view_did_not_receive_a_cached_update':True}
            events.append(value);(OUT/(key+'-event.json')).write_text(json.dumps(value,indent=2))
        nonce=start('delete','deleted');deleted=receive('delete','deleted',nonce);capture('deleted',nonce,'Owned widget deleted')
        def removed():
            raw=ui.adb('shell','dumpsys','alarm')
            return raw if not boundary_alarms(raw) else None
        final=running.wait(removed,'Deleted last widget retained its day-boundary alarm')
        (OUT/'deleted-alarms.txt').write_text(final)
        report={'status':'actual_widget_clock_corrective_success_NOT_full_release_gate','source':source,'apk_sha256':apk,'api':api,
            'host_pid':host_pid,'initial':initial,'events':events,'deleted':deleted,'real_public_AppWidgetHost_delete_last_id':True,
            'single_nonwakeup_RTC_next_local_midnight_verified':True,'all_three_cold_explicit_events_refreshed_local_stale_view':True,
            'no_NoteLS_reflection_or_data_writes':True,'wall_clock_and_timezone_unchanged':True,'natural_midnight_measured':False,'physical_phone':False}
        (OUT/'widget-clock-result.json').write_text(json.dumps(report,indent=2));print(json.dumps({'status':report['status'],'api':api}))
    finally:helper.close()

if __name__=='__main__':
    try:main()
    except BaseException as error:
        OUT.mkdir(parents=True,exist_ok=True);(OUT/'widget-clock-failure.json').write_text(json.dumps({'type':type(error).__name__,'message':str(error)}))
        for label,command in [('alarms',['shell','dumpsys','alarm']),('activities',['shell','dumpsys','activity','activities']),('crash',['shell','logcat','-b','crash','-d'])]:
            try:(OUT/('failure-'+label+'.txt')).write_text(ui.adb(*command))
            except Exception:pass
        raise
