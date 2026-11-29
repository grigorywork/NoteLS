"""Stage96: actual signed launcher drawable, matching settings preview and planner URI on GHA."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import xml.etree.ElementTree as ET
import release_settings_gc_probe as ui
import release_launcher_icon_probe as launcher
import release_running_task_probe as running
import release_editor_dates_probe as dates
from launcher_artwork_probe import LauncherArtwork

OUT=Path('release-settings-probe/launcher-artwork')
LABEL='Значок: Розовое стекло'


def preview_region(root,density):
    assert root.get('root-package')==ui.PACKAGE and re.fullmatch(r'[a-f0-9]{32}',root.get('nonce',''))
    box,viewport=launcher.icon_target(root,'Розовое стекло')
    if not box or not viewport:return None
    if not (viewport[1]+4<=box[1]<box[3]<=viewport[3]-4):return None
    path=ui.match_path(root,LABEL);assert path
    if not any(n.get('checked')=='true' or n.get('selected')=='true' for n in path):return None
    side=int(math.floor(64*density+.5));top=(box[1]+box[3]-side)//2
    assert side>0 and box[0]+side<=box[2] and box[1]<=top<top+side<=box[3]
    slot=[box[0],top,box[0]+side,top+side]
    # Exclude clipped rounded corners and all labels: the original glass has NO dark contour here.
    region=[slot[0]+side*180//1254,slot[1]+side*315//1254,
            slot[0]+side*1110//1254,slot[1]+side*1025//1254]
    return {'row':box,'viewport':viewport,'slot':slot,'roi':region,'density':density,'ui_nonce':root.get('nonce')}


def valid_preview(report,layout):
    assert report['status']=='success' and report['root_package']==ui.PACKAGE
    assert re.fullmatch(r'[a-f0-9]{32}',report['nonce']) and report['ui_nonce']==layout['ui_nonce']
    assert report['roi']==layout['roi']
    x0,y0,x1,y1=report['roi'];assert 0<=x0<x1<=report['screen_width'] and 0<=y0<y1<=report['screen_height']
    assert 0<=report['dark_pixels']<=(x1-x0)*(y1-y0) and 0<=report['pink_pixels']<=(x1-x0)*(y1-y0)
    ready=report['dark_pixels']>10 and report['pink_pixels']>100
    assert report['ready'] is ready
    return ready


def launcher_note(root,home):
    assert root.get('root-package')==home
    path=ui.match_path(root,'NoteLS')
    return bool(path and ui.bounds(path[-1]))


def valid_launcher_pixels(report, root, home, code, density):
    assert root.get('root-package')==report['root_package']==home and home!=ui.PACKAGE
    assert re.fullmatch(r'[a-f0-9]{32}',report['nonce']) and root.get('nonce')==report['nonce']
    assert report['status']=='success' and report['version_code']==code
    assert report['resource']==ui.PACKAGE+':mipmap/launcher_glass' and report['density']==density
    assert report['reference_pixels']==math.floor(48*density+.5) and report['grid']==24
    nodes=[n for n in root.iter() if n.get('text')=='NoteLS' and n.get('class')=='android.widget.TextView']
    assert len(nodes)==1 and ui.bounds(nodes[0])==report['node']
    a,b,c,d=report['node'];x0,y0,x1,y1=report['bounds'];side=x1-x0
    assert a<=x0<x1<=c and b<=y0<y1<=d and side==y1-y0
    assert math.floor(32*density+.5)<=side<=math.floor(64*density+.5)
    step=max(1,math.floor(2*density+.5));assert report['refinement_radius_px']==step
    cx,cy,cx1,cy1=report['coarse_bounds'];coarse_side=cx1-cx
    assert coarse_side==cy1-cy and a<=cx<cx1<=c and b<=cy<cy1<=d
    assert math.floor(32*density+.5)<=coarse_side<=math.floor(64*density+.5)
    assert abs(x0-cx)<=step and abs(y0-cy)<=step and abs(side-coarse_side)<=step
    assert 128<=report['samples']<=24*24 and 10<=report['reference_dark_samples']<=report['samples']
    assert 0<=report['matched_dark_samples']<=report['reference_dark_samples']
    assert 0<=report['error_sum']<=report['samples']*3*255
    mean=report['error_sum']/(report['samples']*3)
    assert abs(report['mean_absolute_rgb_error']-mean)<1e-9
    ready=mean<=15 and report['matched_dark_samples']*2>=report['reference_dark_samples']
    assert report['ready'] is ready
    return ready


def calendar(root):
    assert root.get('root-package')==ui.PACKAGE
    return bool(ui.match_path(root,'Сегодня') and all(ui.match_path(root,label) for label in ['Пн','Вт','Ср','Чт','Пт','Сб','Вс']))


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--apk',required=True);parser.add_argument('--output',required=True)
    args=parser.parse_args();global OUT
    OUT=Path(args.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    helper=LauncherArtwork();helper.prepare();ui.tree=helper.tree;ui.root_device()
    ui.adb('install','-r',args.apk);api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip())
    package=ui.adb('shell','dumpsys','package',ui.PACKAGE);(OUT/'installed-package.txt').write_text(package)
    code=int(re.search(r'(?m)^\s*versionCode=(\d+)\b',package).group(1));assert code>=93
    ui.adb('shell','am','force-stop',ui.PACKAGE);ui.open_settings()
    tap=launcher.tap_icon('Розовое стекло');component=launcher.wait_launcher('GlassIcon')
    running.wait(lambda:ui.selected(LABEL),'Glass choice did not publish')
    icons=[helper.render(code,dp,OUT) for dp in [48,96]]
    assert len({record['nonce'] for record in icons})==2 and icons[0]['density']==icons[1]['density']
    def ready_preview():
        root=ui.tree();layout=preview_region(root,icons[0]['density'])
        if layout is None:return None
        report=helper.preview(layout['roi'],layout['ui_nonce'],OUT)
        if not valid_preview(report,layout):return None
        ET.ElementTree(root).write(OUT/'icon-settings-preview.xml',encoding='utf-8')
        (OUT/'icon-settings-layout.json').write_text(json.dumps(layout,indent=2)+'\n')
        return report
    preview=running.wait(ready_preview,'Actual outlined settings thumbnail did not render')
    assert launcher.wait_launcher('GlassIcon')==component
    home_output=ui.adb('shell','cmd','package','resolve-activity','--brief','-a','android.intent.action.MAIN','-c','android.intent.category.HOME')
    home=re.findall(r'([\w.]+)/[\w.$]+',home_output)[-1]
    ui.adb('shell','input','keyevent','HOME')
    running.wait(lambda:dates.home_visible(home),'Expected actual HOME before launcher screenshot')
    # Installed apps need not be pinned. Open the real app drawer if HOME lacks the entry.
    drawer_gestures=[]
    for attempt in range(9):
        root=ui.wait_for_root(home,lambda root:True,description='launcher app list')
        if launcher_note(root,home):break
        width,height=[int(n) for n in re.findall(r'\d+',ui.adb('shell','wm','size'))][-2:]
        gesture=[width//2,int(height*.82),width//2,int(height*.32)]
        ui.adb('shell','input','swipe',*gesture,350);drawer_gestures.append(gesture)
    else:raise AssertionError('Actual launcher NoteLS entry is not visible')
    def ready_launcher():
        report=helper.launcher(code,home,OUT)
        root=ET.parse(OUT/'icon-launcher.xml').getroot()
        if not valid_launcher_pixels(report,root,home,code,icons[0]['density']):return None
        return report
    launcher_pixels=running.wait(ready_launcher,'Actual launcher did not publish the outlined Glass icon')
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    start=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity','-a','com.notessync.app.OPEN_PLANNER','-d','notels://planner','-f','0x30020000')
    (OUT/'planner-launch.txt').write_text(start);assert re.search(r'(?m)^Status:\s*ok\s*$',start)
    ui.wait_for_root(ui.PACKAGE,calendar,description='actual planner calendar')
    ui.snapshot('icon-planner',expected_package=ui.PACKAGE)
    assert calendar(ET.parse(OUT/'icon-planner.xml').getroot())
    ui.adb('shell','input','keyevent','BACK');ui.wait_for_control('Действия со списком')
    result={'status':'success','api':api,'version_code':code,'apk_sha256':hashlib.sha256(Path(args.apk).read_bytes()).hexdigest(),
            'actual_android_emulator':True,'minified_installed_apk':True,'physical_phone':False,'battery_measured':False,
            'actual_package_manager_adaptive_resources':True,'settings_preview_contains_actual_contour':True,
            'actual_launcher_entry_visible':True,'planner_uri_calendar_and_back_to_notes':True,
            'actual_launcher_contour_pixels':True,'launcher_pixels':launcher_pixels,
            'icons':icons,'preview':preview,'tap_proof':tap,'home_package':home,'drawer_gestures':drawer_gestures,
            'pinned_shortcut_creation_measured':False}
    (OUT/'artwork-result.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n');print(json.dumps(result))


if __name__=='__main__':
    try:main()
    except BaseException as error:
        OUT.mkdir(parents=True,exist_ok=True)
        (OUT/'artwork-failure.json').write_text(json.dumps({'status':'failure','type':type(error).__name__,'error':str(error)}))
        try:ui.snapshot('artwork-failure')
        except BaseException as capture:(OUT/'artwork-capture-failure.txt').write_text(str(capture))
        raise
