"""Observe the native input receiver before ONE public Menu tap after SystemUI.

The accessibility app root alone does not establish input-window readiness. All
observations share the existing 15s wait; no touch retries, sleeps or app writes.
"""
import json,re,xml.etree.ElementTree as ET

PACKAGE='com.notessync.app'
COMPONENT=PACKAGE+'/'+PACKAGE+'.MainActivity'

def input_receiver(raw,x,y,pid):
    assert isinstance(raw,str) and raw.count('Input Dispatcher State:')==1,'Malformed native input state'
    state=raw.split('Input Dispatcher State:',1)[1]
    enabled=re.findall(r'(?m)^\s*DispatchEnabled: (1|0|true|false)\s*$',state)
    frozen=re.findall(r'(?m)^\s*DispatchFrozen: (1|0|true|false)\s*$',state)
    assert len(enabled)==len(frozen)==1,'Native dispatcher flags missing'
    if enabled[0] not in ['1','true'] or frozen[0] not in ['0','false']:return None
    if '  FocusedWindow:' in state:
        focus=re.findall(r'(?m)^\s*FocusedWindow: (.+)$',state);assert len(focus)==1
        focused=focus[0]
    else:
        assert '  FocusedWindows:' in state and '  FocusRequests:' in state
        block=state.split('  FocusedWindows:',1)[1].split('  FocusRequests:',1)[0]
        focus=re.findall(r"(?m)^\s*displayId=0, name='([^']+)'\s*$",block)
        assert len(focus)<=1,'Ambiguous focused display'
        focused=focus[0] if focus else '<none>'
    if COMPONENT not in focused:return None
    rows=[line for line in state.splitlines() if re.match(r'^\s*\d+: name=',line)]
    assert rows,'Native input windows missing'
    for line in rows:
        if "name='" in line:
            name=re.search(r"name='([^']+)'",line)
            flags=re.search(r'flags=(0x[0-9a-fA-F]+)',line)
            assert name and flags and 'visible=' in line
            if 'visible=true' not in line or int(flags[1],16)&0x10:continue
        else:
            name=re.search(r'name=(.+?), id=\d+,',line)
            flags=re.search(r'inputConfig=(.*?), alpha=',line)
            assert name and flags,'Unsupported native input-window shape'
            if any(flag in flags[1].split(' | ') for flag in ['NOT_VISIBLE','NOT_TOUCHABLE','NO_INPUT_CHANNEL','SPY']):continue
        region=re.search(r'touchableRegion=(.*?), (?:inputFeatures|ownerPid)=',line)
        assert region,'Native touch region missing'
        if region[1]=='<empty>':continue
        rects=re.findall(r'\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]',region[1])
        assert rects,'Unsupported native touch region'
        if not any(int(a)<=x<int(c) and int(b)<=y<int(d) for a,b,c,d in rects):continue
        if COMPONENT not in name[1]:return None # A foreign input window above the app owns this point.
        owner=re.search(r'ownerPid=(\d+), ownerUid=(\d+)',line);assert owner
        assert int(owner[1])==int(pid),'NoteLS input PID changed'
        assert int(owner[2])>=10000,'Expected the actual normal app UID'
        return {'focused_window':focused,'receiver_window':name[1],'owner_pid':int(owner[1]),
            'owner_uid':int(owner[2]),'native_window_line':line}
    return None

def open_menu(ui,out,pid):
    accepted={}
    def ready(root):
        assert root.tag=='hierarchy' and root.get('root-package')==PACKAGE
        assert re.fullmatch('[0-9a-f]{32}',root.get('nonce','')),'Fresh root required'
        path=ui.match_path(root,'Меню')
        if not path:return False
        node=next((item for item in reversed(path) if item.get('clickable')=='true'),None)
        box=ui.bounds(node) if node is not None else None
        assert box,'Menu has no actual clickable target'
        if any(item.get('enabled')=='false' for item in path):return False
        point=[(box[0]+box[2])//2,(box[1]+box[3])//2]
        raw=ui.adb('shell','dumpsys','input');receiver=input_receiver(raw,*point,pid)
        if receiver is None:return False
        accepted.update(root=root,box=box,point=point,raw=raw,receiver=receiver)
        return True
    # Replaces the original Menu readiness wait, using the SAME single15s budget.
    ui.wait_for_root(PACKAGE,ready,15,'Menu native input receiver')
    assert accepted
    ET.ElementTree(accepted['root']).write(out/'menu-input-ready.xml',encoding='utf-8')
    (out/'menu-input-ready.txt').write_text(accepted['raw'])
    argv=['shell','input','tap',*accepted['point']]
    report={'root_nonce':accepted['root'].get('nonce'),'root_package':PACKAGE,'pid':int(pid),
        'target_bounds':accepted['box'],'point':accepted['point'],'tap_argv':argv,
        'receiver':accepted['receiver'],'same_single15s_readiness_budget':True,'touch_injections':1}
    (out/'menu-input-ready.json').write_text(json.dumps(report,indent=2))
    report['tap_result']=ui.adb(*argv)
    (out/'menu-input-ready.json').write_text(json.dumps(report,indent=2))
