"""Focused SAME-APK observation, not a release or stage pass. No keyboard settings are changed."""
import json, re, shutil, sys
from pathlib import Path
import xml.etree.ElementTree as ET
import release_editor_find_probe as probe
import editor_find_probe as native
import release_settings_gc_probe as ui
import release_running_task_probe as running

class Observed(Exception): pass

original = native.EditorFind.capture
old_error = 'throw new IllegalStateException("Query keyboard missing or covers selected glyph");'
new_error = 'throw new IllegalStateException("Query keyboard missing or covers selected glyph; ime="+imeBounds+" glyph="+glyph+" focused="+queryNode.isFocused());'
assert native.JAVA.count(old_error) == 1
native.JAVA = native.JAVA.replace(old_error, new_error)

def state(folder, label):
    for name, args in [('input-method-before', ('shell','dumpsys','input_method')),
                       ('window-before', ('shell','dumpsys','window')),
                       ('settings', ('shell','settings','list','secure'))]:
        # Fresh disposable emulator only. Select just keyboard settings, never unrelated settings.
        value = ui.adb(*args)
        if name == 'settings': value = '\n'.join(line for line in value.splitlines() if re.match(r'(default_input_method|enabled_input_methods|show_ime_with_hard_keyboard)=',line))
        (folder/(label+'-'+name+'.txt')).write_text(value)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: True, description='IME diagnostic expected app window')
    (folder/(label+'.xml')).write_bytes(ET.tostring(root,encoding='utf-8'))
    (folder/(label+'.png')).write_bytes(ui.adb('exec-out','screencap','-p',binary=True))
    (folder/(label+'-input-method-after.txt')).write_text(ui.adb('shell','dumpsys','input_method'))
    return root

def capture(self, folder, label, body_sha, offset, count):
    result = {'status':'diagnostic_observations_only_NOT_stage_pass','initial_error':None,'after_tap_error':None}
    try:
        root = state(folder,'ime-initial')
        try:
            result['initial_capture'] = original(self,folder,label,body_sha,offset,count)
        except AssertionError as error:
            result['initial_error'] = str(error)
        state(folder,'ime-after-initial-capture')
        query = [n for n in root.iter('node') if n.get('class')=='android.widget.EditText' and n.get('text')=='needle' and n.get('focused')=='true']
        assert len(query)==1
        box = ui.bounds(query[0]); assert box
        result['public_query_tap']=[(box[0]+box[2])//2,(box[1]+box[3])//2]
        ui.adb('shell','input','tap',*result['public_query_tap'])
        state(folder,'ime-query-tapped')
        try:
            result['after_tap_capture'] = original(self,folder,'find-after-query-tap',body_sha,offset,count)
        except AssertionError as error:
            result['after_tap_error'] = str(error)
        state(folder,'ime-final')
        (folder/'ime-diagnostic.json').write_text(json.dumps(result,indent=2)+'\n')
    finally:
        for path in folder.glob('fixture-*'):
            if path.is_dir():shutil.rmtree(path)
    raise Observed('Focused keyboard observations completed; no native release result is generated')

native.EditorFind.capture = capture
try:
    probe.main()
except Observed as result:
    print(str(result))
