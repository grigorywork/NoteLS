"""Stage93 signed/minified runtime: actual saved controls and native month/week RemoteViews."""
import argparse
import datetime
import hashlib
import json
import re
import shutil
import shlex
import time
import uuid
import xml.etree.ElementTree as ET
from pathlib import Path
from zoneinfo import ZoneInfo
import release_settings_gc_probe as ui
import release_running_task_probe as running
from release_subtasks_probe import replace_database
from live_hierarchy_probe import LiveHierarchy
from calendar_widget_host_probe import CalendarWidgetHost, PACKAGE as HOST

OUT=Path('release-settings-probe/calendar-typography')
FIXTURE_POSITION=None
FIXTURE_PREFIX="Typography visible"
KEYS={'calendar_font','calendar_text_size','calendar_widget_font','calendar_widget_text_size'}


def preferences():
    # Filter before recording; no unrelated preference/credential is emitted.
    root=ET.fromstring(ui.adb('shell','cat',f'/data/user/0/{ui.PACKAGE}/shared_prefs/settings.xml'))
    return {node.get('name'):node.get('value',node.text) for node in root if node.get('name') in KEYS}


def has_text(node,label):
    return label in node.get('text','').splitlines() or node.get('content-desc')==label


def paths(root,label,parents=()):
    result=[]
    for node in root:
        path=(*parents,node)
        if has_text(node,label):result.append(path)
        result.extend(paths(node,label,path))
    return result


FONT_LABELS={'Как в приложении','Стандартный','Roboto','Open Sans','Montserrat','Inter',
    'PT Sans','Nunito','Rubik','Manrope','Playfair Display','Merriweather',
    'Гротеск','С засечками','Моноширинный','Рукописный'}


def popup_visible(root):
    # Compose's actual popup root can itself be android:id/content (API28).
    # Identify the menu by its option-only semantics, never by that shared resource id.
    if root.get('root-package')!=ui.PACKAGE:return False
    labels={node.get('text') for node in root.iter() if node.get('text')}
    rows=[node for node in root.iter() if node.get('clickable')=='true']
    return len(labels)>=2 and labels<=FONT_LABELS and bool(rows) and all(
        node.get('checkable')=='true' for node in rows)


def scroll_bounds(root, popup=False):
    if root.get('root-package')!=ui.PACKAGE:return None
    if popup and not popup_visible(root):return None
    boxes=[ui.bounds(node) for node in root.iter() if node.get('scrollable')=='true']
    boxes=[box for box in boxes if box]
    return max(boxes,key=lambda box:(box[2]-box[0])*(box[3]-box[1])) if boxes else None


def swipe_points(box):
    left,top,right,bottom=box
    assert right>left and bottom>top
    x=(left+right)//2
    return x,int(top+(bottom-top)*.78),int(top+(bottom-top)*.25)


def choose_font(current, target, label):
    tap(current)
    def opened():
        root=ui.tree()
        return root if popup_visible(root) and paths(root,current) else None
    running.wait(opened,'Actual font popup did not open: '+label)
    ui.snapshot(label+'-font-menu-opened')
    tap(target,popup=True)


def tap(label, anchor=None, popup=False):
    for attempt in range(24):
        # A windowless instrumentation snapshot is publication/readiness, not a dismissed control.
        # Reuse the existing15s wait and its narrow NoRoot classifier; other capture failures stay fatal.
        root=running.wait(ui.tree,'Fresh calendar control hierarchy missing: '+label)
        assert root.get('root-package')==ui.PACKAGE, 'Wrong calendar control window: '+label
        candidates=paths(root,label)
        scrolling=scroll_bounds(root,popup)
        if popup:assert popup_visible(root), 'Font popup dismissed before selection: '+label
        anchor_paths=paths(root,anchor) if anchor else []
        anchor_box=ui.bounds(anchor_paths[-1][-1]) if anchor_paths else None
        choices=[]
        for path in candidates:
            row=next((node for node in reversed(path) if node.get('clickable')=='true'),path[-1])
            box=ui.bounds(row)
            viewport=next((ui.bounds(node) for node in reversed(path) if node.get('scrollable')=='true'),None)
            if not box:continue
            if viewport and (box[1]<viewport[1]+2 or box[3]>viewport[3]-2):continue
            if anchor and (not anchor_box or box[3]>anchor_box[1]):continue
            choices.append((box[1],box))
        if choices:
            box=max(choices)[1] if anchor else choices[0][1]
            ui.adb('shell','input','tap',(box[0]+box[2])//2,(box[1]+box[3])//2)
            return box
        assert scrolling, 'No actual scroll viewport for control: '+label
        x,lower,upper=swipe_points(scrolling)
        ui.adb('shell','input','swipe',x,lower,x,upper,350)
    raise AssertionError(('Reachable control missing',label,anchor))


def wait_preferences(expected):
    return running.wait(lambda:(value if all(value.get(key)==item for key,item in expected.items()) else None)
        if (value:=preferences()) is not None else None, 'Typography was not persisted: '+str(expected))


def host_launch_command(kind,nonce,family,factor,position):
    assert type(position) is int and 0<=position<42, 'Invalid fixture grid position'
    # adb shell joins its command arguments before the device shell parses them.
    # Keep the multiword prefix one --es value so later --ei position is not lost.
    return shlex.join(list(map(str,['am','start','-W','-n',HOST+'/.HostActivity',
        '--es','kind',kind,'--es','nonce',nonce,'--es','family',family,'--ef','factor',factor,
        '--es','expected',FIXTURE_PREFIX,'--ei','position',position])))


def host_snapshot(kind,family,factor,label,static_month=False,retained=False,alpha=None):
    nonce=uuid.uuid4().hex
    command=host_launch_command(kind,nonce,family,factor,FIXTURE_POSITION)
    if retained: command += ' --ez retained true'
    (OUT/(label+'-launch.json')).write_text(json.dumps({'nonce':nonce,'kind':kind,
        'expected_fixture_prefix':FIXTURE_PREFIX,'fixture_grid_position':FIXTURE_POSITION,
        'remote_shell_command':command},ensure_ascii=False,indent=2))
    output=ui.adb('shell',command)
    assert 'Status: ok' in output and 'Error:' not in output,output
    remote=f'/sdcard/Android/data/{HOST}/files/widget-report.json'
    started=time.monotonic();value=None
    while time.monotonic()-started<20:
        try:value=json.loads(ui.adb('shell','cat',remote))
        except (ValueError,__import__('subprocess').CalledProcessError):time.sleep(.2);continue
        if value.get('nonce')==nonce:break
        time.sleep(.2)
    assert value and value.get('nonce')==nonce,('Fresh host report missing',kind,nonce,value)
    (OUT/(label+'.json')).write_text(json.dumps(value,ensure_ascii=False,indent=2))
    assert value['status']=='success' and value['ready'],value
    assert value['requested_fixture_position']==FIXTURE_POSITION and value['expected_fixture_prefix']==FIXTURE_PREFIX,value
    assert value['matching_typography'] and value['visible_fixture'] and value['private_text_absent'],value
    assert value['geometry_ok'], 'Native widget text bounds/row overlap: '+json.dumps(value)
    assert abs(value['width_px']/value['density']-320)<1,value
    if kind=='month' and static_month:
        assert value['static_grid'] and value['complete_grid'],value
        assert value['dates'] in (35,42) and value['visible_dates']==value['dates'],value
        assert value['fixture_scroll_position']==-1,value
    if alpha is not None:assert value['background_alpha']==alpha,value
    fixture=[node for node in value['nodes'] if 'Typography visible' in node['text']]
    assert any(node['fully_visible'] for node in fixture), ('Actual fixture clipped outside native viewport',fixture)
    assert fixture and all(node['color_spans']>=1 and node['strike_spans']>=1 for node in fixture),fixture
    if kind=='week':assert all(node['style_spans']>=1 for node in fixture),fixture
    ui.snapshot(label,expected_package=HOST,expected_nonce=nonce,required_text=FIXTURE_PREFIX)
    return {'kind':kind,'widget_id':value['widget_id'],'native_host':True,'matching_typography':True,
        'private_text_absent':True,'completed_spans_preserved':True,'geometry_ok':True,'font_scale':value['font_scale'],
        'static_grid':value['static_grid'],'dates':value['dates'],'background_alpha':value['background_alpha'],'report':label+'.json'}


def open_widget_settings():
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    output=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.widget.WidgetSettingsActivity')
    assert 'Status: ok' in output and 'Error:' not in output,output
    running.wait(lambda:paths(ui.tree(),'Текст календарных виджетов'),'Widget typography controls missing')


def calendar_grid_node(root):
    # The selected-day list can expose a clipped TextView at the screen edge.
    # Only the actual month-grid subtree counts as the visible public fixture.
    tag = 'calendar-month-grid'
    tagged = [node for node in root.iter() if node.get('resource-id') in (tag, f'{ui.PACKAGE}:id/{tag}')]
    assert len(tagged) <= 1, 'Multiple tagged calendar month grids'
    # The new month grid fits in many viewports, without any scrolling action.
    # Earlier installed releases identify the same grid by its scroll semantics.
    candidates = tagged or [node for node in root.iter() if node.get('scrollable') == 'true']
    grids=[]
    for node in candidates:
        numbers={child.get('text') for child in node.iter() if child.get('text','').isdigit()
            and 1<=int(child.get('text'))<=31}
        box=ui.bounds(node)
        if len(numbers)>=7 and box:grids.append((node,box))
    assert len(grids)==1,('Actual month-grid viewport missing or ambiguous',[box for _,box in grids])
    return grids[0]


def calendar_grid_bounds(root):
    return calendar_grid_node(root)[1]


def calendar_fixture_bounds(root):
    grid,viewport=calendar_grid_node(root)
    boxes=[]
    for node in grid.iter():
        if FIXTURE_PREFIX not in node.get('text',''):continue
        box=ui.bounds(node)
        # Accessibility clips bounds to the viewport. A clipped edge must not pass
        # as a fully visible text node; require the complete node strictly inside.
        if box and viewport[0]<box[0]<box[2]<viewport[2] and viewport[1]<box[1]<box[3]<viewport[3]:boxes.append(box)
    return sorted(boxes)


def reveal_calendar_fixture():
    gestures=[];previous=None
    for attempt in range(24):
        # Grid scrolling can briefly unpublish the current Android window, just like control taps.
        # Reuse the existing15s readiness loop; stale/malformed captures remain fatal.
        root=running.wait(ui.tree,'Fresh calendar month-grid hierarchy missing')
        assert root.get('root-package')==ui.PACKAGE, 'Wrong calendar month-grid window'
        assert paths(root,'Показать дела дня'), 'Month view changed during grid scroll'
        assert not any('PRIVATE_CALENDAR_SECRET' in node.get('text','') for node in root.iter()), 'Calendar exposed protected fixture'
        boxes=calendar_fixture_bounds(root)
        if boxes:
            if boxes==previous:return root,gestures
            previous=boxes;time.sleep(.2);continue
        previous=None
        grid,box=calendar_grid_node(root)
        if grid.get('scrollable') != 'true':
            time.sleep(.2)
            continue
        x,lower,upper=swipe_points(box)
        ui.adb('shell','input','swipe',x,lower,x,upper,350)
        gestures.append({'viewport':box,'from':[x,lower],'to':[x,upper]})
    raise AssertionError('Actual calendar fixture not reachable after bounded month-grid scroll')


def calendar_snapshot(label):
    output=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity',
        '-a','com.notessync.app.OPEN_PLANNER','-d','notels://planner')
    assert 'Status: ok' in output and 'Error:' not in output,output
    root=running.wait(lambda:(root if paths(root,'Показать дела дня') else None)
        if (root:=ui.tree()) is not None else None,'Actual calendar did not open')
    assert paths(root,'Календарь') and paths(root,'Сегодня'), 'Calendar title/actions missing'
    root,gestures=reveal_calendar_fixture()
    assert calendar_fixture_bounds(root), 'Actual month-grid fixture not fully visible'
    assert not any('PRIVATE_CALENDAR_SECRET' in node.get('text','') for node in root.iter()), 'Calendar exposed protected fixture'
    ui.snapshot(label)
    captured=ET.parse(OUT/(label+'.xml')).getroot()
    visible=calendar_fixture_bounds(captured)
    assert visible, 'Recorded calendar snapshot lost the fully visible month-grid fixture'
    assert not any('PRIVATE_CALENDAR_SECRET' in node.get('text','') for node in captured.iter()), 'Recorded calendar snapshot exposed protected fixture'
    return {'actual_calendar_screen':True,'selected_day_fixture_visible':True,'private_text_absent':True,
        'screenshot':label+'.png','month_grid_gestures':gestures,'fixture_visible_bounds':visible,
        'grid_viewport':calendar_grid_bounds(captured)}


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--apk',required=True);parser.add_argument('--output',required=True)
    parser.add_argument('--schema-json',required=True);parser.add_argument('--version-code',type=int,default=106);args=parser.parse_args()
    global OUT,FIXTURE_POSITION
    OUT=Path(args.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    assert ui.adb('shell','getprop','ro.kernel.qemu').strip()=='1','Disposable emulator required'
    helper=LiveHierarchy();host=CalendarWidgetHost()
    old_scale=ui.adb('shell','settings','get','system','font_scale').strip()
    old_size=ui.adb('shell','wm','size');old_density=ui.adb('shell','wm','density')
    try:
        ui.root_device();ui.adb('install','-r',args.apk)
        helper.prepare();ui.tree=helper.tree
        ui.adb('shell','wm','size','960x1920');ui.adb('shell','wm','density','480')
        ui.adb('shell','settings','put','system','font_scale','1.0')
        ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');ui.adb('shell','am','force-stop',ui.PACKAGE)
        schema=json.loads(Path(args.schema_json).read_text())['database']
        connection,remote,target=running.copy_database(OUT/'fixture-input')
        assert connection.execute('PRAGMA user_version').fetchone()==(schema['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()==(schema['identityHash'],)
        zone=ZoneInfo(ui.adb('shell','getprop','persist.sys.timezone').strip() or 'UTC')
        now=int(ui.adb('shell','date','+%s').strip())
        date=datetime.datetime.fromtimestamp(now,zone).date()
        day=(date-datetime.date(1970,1,1)).days
        first=date.replace(day=1);grid_start=first-datetime.timedelta(days=first.weekday())
        FIXTURE_POSITION=(date-grid_start).days
        assert 0<=FIXTURE_POSITION<42
        for title,protected in [('Typography visible 😀 Кириллица',0),('PRIVATE_CALENDAR_SECRET',1)]:
            running.insert(connection,'notes',{'syncId':'calendar-type-'+uuid.uuid4().hex,'title':title,'dayKey':day,
                'isTask':1,'isCompleted':1,'taskColor':'mint','isProtected':protected,'createdAt':now*1000,'updatedAt':now*1000})
        replace_database(connection,target,remote)
        # Select calendar font/size through actual production controls, not preference-file edits.
        ui.open_settings();choose_font('Как в приложении','PT Sans','calendar')
        tap('Крупный',anchor='Сбросить текст календаря')
        calendar=wait_preferences({'calendar_font':'PT_SANS','calendar_text_size':'LARGE'})
        ui.snapshot('calendar-settings-selected-320')
        calendar_ui=calendar_snapshot('calendar-selected-320')
        open_widget_settings();tap('Зелёные и зачёркнутые')
        static_month=args.version_code>=107
        if static_month:tap('35%')
        host.prepare()
        month_default=host_snapshot('month','default',1.0,'widget-month-default',static_month,alpha=89 if static_month else None)
        events=[month_default]
        retained_month=None
        if static_month:
            # The synthetic host stays mounted while the app process is stopped.
            pid_command=f'pidof {ui.PACKAGE} || true'
            pids=ui.adb('shell',pid_command).split()
            assert len(pids)==1 and pids[0].isdigit(),pids
            ui.adb('shell','kill','-KILL',pids[0])
            running.wait(lambda:not ui.adb('shell',pid_command).strip(),'NoteLS process still alive')
            retained_month=host_snapshot('month','default',1.0,'widget-month-retained',True,retained=True,alpha=89)
            assert retained_month['widget_id']==month_default['widget_id']
            assert not ui.adb('shell',pid_command).strip(),'Reading a retained frame restarted NoteLS'
            events.append(retained_month)
        events.append(host_snapshot('week','default',1.0,'widget-week-default'))
        open_widget_settings();choose_font('Стандартный','Моноширинный','widget');tap('Крупный',anchor='Сбросить текст виджетов')
        saved=wait_preferences({'calendar_font':'PT_SANS','calendar_text_size':'LARGE',
            'calendar_widget_font':'MONO','calendar_widget_text_size':'LARGE'})
        ui.snapshot('widget-settings-selected-320')
        events.extend(host_snapshot(kind,'monospace',1.15,'widget-'+kind+'-monospace',static_month) for kind in ['month','week'])
        # Native process restart must retain independent choices and actual widget IPC output.
        ui.adb('shell','am','force-stop',ui.PACKAGE);open_widget_settings()
        assert wait_preferences(saved)==saved
        events.extend(host_snapshot(kind,'monospace',1.15,'widget-'+kind+'-reopened',static_month) for kind in ['month','week'])
        ui.adb('shell','settings','put','system','font_scale','1.6')
        # No NoteLS UI/pref action: actual Application configuration callback must refresh widgets.
        events.extend(host_snapshot(kind,'monospace',1.15,'widget-'+kind+'-large-system',static_month) for kind in ['month','week'])
        open_widget_settings();tap('Сбросить текст виджетов')
        reset=wait_preferences({'calendar_font':'PT_SANS','calendar_text_size':'LARGE',
            'calendar_widget_font':'DEFAULT','calendar_widget_text_size':'NORMAL'})
        ui.snapshot('widget-settings-reset-large-320')
        events.extend(host_snapshot(kind,'default',1.0,'widget-'+kind+'-reset-large',static_month) for kind in ['month','week'])
        assert all(abs(event['font_scale']-1.6)<.01 for event in events[-2:]),events[-2:]
        ui.adb('shell','settings','put','system','font_scale','1.0')
        ui.adb('shell','am','force-stop',ui.PACKAGE);ui.open_settings();tap('Сбросить текст календаря')
        final=wait_preferences({'calendar_text_size':'NORMAL','calendar_widget_font':'DEFAULT','calendar_widget_text_size':'NORMAL'})
        assert 'calendar_font' not in final,final
        ui.snapshot('calendar-settings-reset-320')
        calendar_reset_ui=calendar_snapshot('calendar-reset-320')
        # Remove only synthetic raw fixture copies from successful evidence archives.
        shutil.rmtree(OUT/'fixture-input')
        result={'status':'success','apk_sha256':hashlib.sha256(Path(args.apk).read_bytes()).hexdigest(),
            'actual_android_emulator':True,'minified_installed_apk':True,'physical_phone':False,
            'sdk':int(ui.adb('shell','getprop','ro.build.version.sdk').strip()),'room_version':schema['version'],
            'room_identity':schema['identityHash'],'fixture_day_key':day,'fixture_grid_position':FIXTURE_POSITION,'calendar_selected':calendar,'independent_saved':saved,
            'widget_reset':reset,'calendar_reset':final,'events':events,'native_widget_width_dp':320,'adaptive_large_system_verified':True,
            'real_ui_controls':True,'restart_persistence':True,'large_system_font':1.6,
            'calendar_ui':calendar_ui,'calendar_reset_ui':calendar_reset_ui,'retained_month':retained_month}
        (OUT/'calendar-typography-result.json').write_text(json.dumps(result,ensure_ascii=False,indent=2))
        print(json.dumps(result,ensure_ascii=False))
    except BaseException:
        try:
            ui.snapshot('calendar-typography-before-cleanup-failure')
            (OUT/'failure-activity.txt').write_text(ui.adb('shell','dumpsys','activity','activities'))
            (OUT/'failure-crash.txt').write_text(ui.adb('logcat','-b','crash','-d'))
        except BaseException:pass
        raise
    finally:
        host.close()
        size=re.search(r'Override size: (\d+x\d+)',old_size);density=re.search(r'Override density: (\d+)',old_density)
        ui.adb('shell','wm','size',size[1] if size else 'reset');ui.adb('shell','wm','density',density[1] if density else 'reset')
        ui.adb('shell','settings','put','system','font_scale',old_scale if old_scale!='null' else '1.0')
        if helper.temporary:helper.temporary.cleanup()

if __name__=='__main__':
    try:main()
    except BaseException as error:
        OUT.mkdir(parents=True,exist_ok=True)
        (OUT/'calendar-typography-failure.json').write_text(json.dumps({'status':'failure','error_type':type(error).__name__,'message':str(error)}))
        try:ui.snapshot('calendar-typography-failure')
        except BaseException:pass
        raise
