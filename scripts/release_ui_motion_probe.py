"""Stage95: persisted UI motion choice and live system scale in the exact signed APK.

This checks actual emulator state, not physical frame pacing or battery usage.
"""
import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET
import release_settings_gc_probe as ui
import release_running_task_probe as running
import release_editor_dates_probe as dates
from live_hierarchy_probe import LiveHierarchy

OUT = Path('release-settings-probe/ui-motion')
LABEL = 'Плавные переходы'
SYSTEM_OFF = 'Системные анимации отключены'
SCALE = 'animator_duration_scale'


def scale_value(raw):
    if raw == 'null':
        return 1.0
    value = float(raw)
    assert math.isfinite(value) and value >= 0, 'Invalid actual system animation scale'
    return value


def preference_xml(raw):
    root = ET.fromstring(raw)
    assert root.tag == 'map'
    values = [node for node in root if node.get('name') == 'ui_animations']
    if not values:
        return None
    assert len(values) == 1 and values[0].tag == 'boolean'
    value = values[0].get('value')
    assert value in ('true', 'false'), 'Malformed persisted motion preference'
    return value == 'true'


def preference_source():
    result = subprocess.run(['adb', 'shell', 'cat', f'/data/user/0/{ui.PACKAGE}/shared_prefs/settings.xml'],
                            text=True, capture_output=True, timeout=15)
    if result.returncode != 0:
        assert result.returncode == 1 and 'No such file' in result.stderr, 'Cannot read actual settings'
        return '<map/>'
    return result.stdout


def preference():
    return preference_xml(preference_source())


def preference_evidence(raw):
    # Keep only the exact motion element, never unrelated settings or credentials.
    preference_xml(raw)
    filtered = ET.Element('map')
    for node in ET.fromstring(raw):
        if node.get('name') == 'ui_animations':
            filtered.append(node)
    return ET.tostring(filtered, encoding='unicode')


def control(root):
    assert root.get('root-package') == ui.PACKAGE, 'Wrong package for current motion controls'
    assert re.fullmatch(r'[a-f0-9]{32}', root.get('nonce', '')), 'Missing fresh live hierarchy nonce'
    path = ui.match_path(root, LABEL)
    if path is None:
        return None
    assert ui.match_path(root, 'Настройки'), 'Motion switch is not in the actual settings page'
    toggles = [node for node in path if node.get('checkable') == 'true']
    assert len(toggles) == 1, 'Expected the exact accessible motion switch'
    toggle = toggles[0]
    assert toggle.get('checked') in ('true', 'false') and ui.bounds(toggle), 'Malformed or invisible motion switch'
    disabled = ui.match_path(root, SYSTEM_OFF)
    if disabled:
        assert ui.bounds(disabled[-1]), 'System motion status is not visible'
    return {'checked': toggle.get('checked') == 'true', 'system_disabled': bool(disabled),
            'nonce': root.get('nonce'), 'bounds': ui.bounds(toggle)}


def observe(label, checked, system_disabled, pid):
    def ready():
        root = ui.tree()
        state = control(root)
        return (root, state) if state and state['checked'] == checked and state['system_disabled'] == system_disabled else None
    root, state = running.wait(ready, 'Live motion control did not publish: ' + label)
    actual_pid = running.process_id()
    assert actual_pid == pid, 'Process restarted during live motion update'
    (OUT / (label + '-pid.txt')).write_text(actual_pid + '\n')
    ET.ElementTree(root).write(OUT / (label + '.xml'), encoding='utf-8')
    actual_scale = ui.adb('shell', 'settings', 'get', 'global', SCALE).strip()
    (OUT / (label + '-scale.txt')).write_text(actual_scale + '\n')
    raw_preference = preference_evidence(preference_source())
    (OUT / (label + '-preference.xml')).write_text(raw_preference)
    result = dict(state, label=label, pid=pid, preference=preference_xml(raw_preference), system_scale_raw=actual_scale)
    (OUT / (label + '.json')).write_text(json.dumps(result, indent=2) + '\n')
    return result


def persist(value):
    running.wait(lambda: preference() is value, 'Motion preference was not written to disk')


def set_scale(value):
    ui.adb('shell', 'settings', 'put', 'global', SCALE, str(value))
    actual = ui.adb('shell', 'settings', 'get', 'global', SCALE).strip()
    assert scale_value(actual) == float(value), 'System scale command did not take effect'


def restore_scale(original):
    if original == 'null':
        ui.adb('shell', 'settings', 'delete', 'global', SCALE)
    else:
        ui.adb('shell', 'settings', 'put', 'global', SCALE, original)
    actual = ui.adb('shell', 'settings', 'get', 'global', SCALE).strip()
    if original == 'null':
        assert actual == 'null'
    else:
        assert scale_value(actual) == scale_value(original)
    record = {'original': original, 'restored': actual, 'status': 'success'}
    (OUT / 'motion-restore.json').write_text(json.dumps(record, indent=2) + '\n')


def failure(error):
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / 'motion-failure.json').write_text(json.dumps({'status': 'failure', 'type': type(error).__name__, 'message': str(error)}))
    try:
        ui.snapshot('motion-failure')
    except BaseException as capture:
        (OUT / 'motion-capture-failure.txt').write_text(str(capture))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--apk', required=True); parser.add_argument('--output', required=True)
    args = parser.parse_args()
    global OUT
    OUT = Path(args.output); OUT.mkdir(parents=True, exist_ok=True); ui.OUT = OUT
    helper = LiveHierarchy(); helper.prepare(); ui.tree = helper.tree
    ui.root_device(); ui.adb('install', '-r', args.apk)
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    original = ui.adb('shell', 'settings', 'get', 'global', SCALE).strip(); scale_value(original)
    restored = False
    try:
        ui.open_settings(); pid = running.process_id(); assert re.fullmatch(r'\d+', pid)
        events = [observe('initial', True, scale_value(original) == 0, pid)]
        set_scale(1)
        events.append(observe('enabled', True, False, pid))
        ui.tap_when_ready(LABEL); persist(False)
        events.append(observe('off', False, False, pid))
        ui.force_gc()
        ui.tap_when_ready(LABEL); persist(True)
        events.append(observe('enabled-after-gc', True, False, pid))
        set_scale(0)
        events.append(observe('system-off', True, True, pid))
        assert preference() is True, 'System accessibility change overwrote the app preference'
        ui.snapshot('motion-system-off')
        set_scale(1)
        events.append(observe('system-restored-on', True, False, pid))
        ui.tap_when_ready(LABEL); persist(False)
        events.append(observe('off-before-death', False, False, pid))
        # Close the group and page explicitly before HOME, preserving an ordinary Notes task.
        ui.tap_when_ready('Назад')
        ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, LABEL) is None, description='collapsed appearance')
        ui.tap_when_ready('Назад'); ui.wait_for_control('Действия со списком')
        resolved = ui.adb('shell', 'cmd', 'package', 'resolve-activity', '--brief', '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
        home = re.findall(r'([\w.]+)/[\w.$]+', resolved)[-1]
        ui.adb('shell', 'input', 'keyevent', 'HOME')
        running.wait(lambda: dates.home_visible(home), 'HOME not focused before motion process-death check')
        home_root = ui.wait_for_root(home, lambda root: True, description='motion HOME before process death')
        ET.ElementTree(home_root).write(OUT / 'motion-home-before-death.xml', encoding='utf-8')
        assert running.process_id() == pid
        ui.adb('shell', 'kill', '-9', pid)
        running.wait(lambda: not running.process_id(), 'Old motion process did not die')
        running.wait(lambda: dates.old_process_record_absent(pid), 'Old motion process record still active')
        running.wait(lambda: dates.home_visible(home), 'HOME not restored after motion process death')
        process_dump = ui.adb('shell', 'dumpsys', 'activity', 'processes')
        assert not re.search(r'ProcessRecord\{[^}\n]*\s' + re.escape(pid) + r':' + re.escape(ui.PACKAGE) + r'/', process_dump)
        (OUT / 'motion-after-death-processes.txt').write_text(process_dump)
        (OUT / 'motion-home-package.txt').write_text(home + '\n')
        ui.open_settings(); new_pid = running.process_id(); assert re.fullmatch(r'\d+', new_pid) and new_pid != pid
        events.append(observe('reopened-off', False, False, new_pid)); assert preference() is False
        ui.snapshot('motion-reopened-off')
        restore_scale(original)
        events.append(observe('original-restored', False, scale_value(original) == 0, new_pid))
        restored = True
        assert len({event['nonce'] for event in events}) == len(events)
        result = {'status': 'success', 'api': api, 'apk_sha256': hashlib.sha256(Path(args.apk).read_bytes()).hexdigest(),
                  'actual_android_emulator': True, 'minified_installed_apk': True,
                  'actual_ui_toggle_and_disk_preference': True, 'callback_survives_actual_art_gc': True,
                  'same_pid_live_system_scale_1_0_1': True, 'system_does_not_overwrite_preference': True,
                  'off_survives_ordinary_process_death': True, 'original_system_scale_restored': True,
                  'original_scale': original, 'pid_before': pid, 'pid_after': new_pid, 'events': events,
                  'actual_frame_pacing_measured': False, 'physical_phone': False, 'battery_measured': False}
        (OUT / 'motion-result.json').write_text(json.dumps(result, indent=2) + '\n'); print(json.dumps(result))
    except BaseException as error:
        failure(error)
        raise
    finally:
        if not restored:
            restore_scale(original)


if __name__ == '__main__':
    main()
