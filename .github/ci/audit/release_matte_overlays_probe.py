"""Capture the matte menu, drawer and calendar entry on a disposable Android emulator."""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import xml.etree.ElementTree as ET

from corrective_release_binding import require_schema
from live_hierarchy_probe import LiveHierarchy
import release_editor_dates_probe as dates
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


TITLE = 'Matte overlay fixture'
BODY = 'Синтетический текст под меню для проверки читаемости. ' * 45
PREFS = f'/data/user/0/{ui.PACKAGE}/shared_prefs/settings.xml'


def set_appearance(theme):
    blob = subprocess.run(['adb', 'shell', 'cat', PREFS], capture_output=True, timeout=30)
    document = ET.fromstring(blob.stdout) if blob.returncode == 0 else ET.Element('map')
    prefs = {'theme_mode': ('string', theme), 'interface_style': ('string', 'GLASS'),
             'glass_transparency': ('float', '1.0'), 'formatting_bar_position': ('string', 'TOP')}
    for key, (kind, value) in prefs.items():
        previous = document.find(f"*[@name='{key}']")
        if previous is not None:
            document.remove(previous)
        entry = ET.SubElement(document, kind, {'name': key})
        if kind == 'string':
            entry.text = value
        else:
            entry.set('value', value)
    prefs_dir = str(Path(PREFS).parent)
    owner = ui.adb('shell', 'stat', '-c', '%u:%g', str(Path(prefs_dir).parent)).strip()
    assert len(owner.split(':')) == 2 and all(piece.isdigit() for piece in owner.split(':'))
    ui.adb('shell', 'mkdir', '-p', prefs_dir)
    subprocess.run(['adb', 'shell', '-T', f'cat > {PREFS}'], input=ET.tostring(document), check=True, timeout=30)
    ui.adb('shell', 'chown', owner, prefs_dir, PREFS)
    ui.adb('shell', 'restorecon', '-R', prefs_dir)
    assert ui.prefs()['interface_style'] == 'GLASS' and ui.prefs()['theme_mode'] == theme


def subject(folder):
    connection, remote, target = running.copy_database(folder)
    require_schema(connection, 24)
    identity = 'fixture-matte-overlay'
    row = running.insert(connection, 'notes', {'syncId': identity, 'title': TITLE, 'content': BODY, 'isTask': 1})
    for slot in range(8):
        running.insert(connection, 'notes', {'syncId': f'matte-drawer-{slot}', 'title': f'Запись для проверки {slot}', 'content': BODY})
    replace_database(connection, target, remote)
    return row, identity


def snapshot(name, label):
    ui.snapshot(name, expected_package=ui.PACKAGE, required_text=label)
    return ET.parse(ui.OUT / f'{name}.xml').getroot()


def exercise(theme, row, identity):
    name = theme.lower()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    set_appearance(theme)
    dates.open_parent(row, identity, name)
    ui.wait_for_control(TITLE)
    snapshot(f'{name}-editor', TITLE)
    ui.tap_when_ready('Действия')
    actions = snapshot(f'{name}-actions', 'Предпросмотр')
    assert ui.match_path(actions, 'Календарь') is None, 'Calendar is still duplicated in the editor actions'
    ui.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    ui.tap_when_ready('Дата в календаре')
    calendar = snapshot(f'{name}-calendar', 'Календарь')
    assert all(ui.match_path(calendar, label) for label in ('Назначить дату', 'Дублировать на день', 'Еженедельный повтор'))
    ui.tap_when_ready('Календарь')
    ui.wait_for_control('Предыдущий месяц')
    ui.tap_when_ready('Назад')
    ui.wait_for_control(TITLE)
    ui.tap_when_ready('Вставить')
    snapshot(f'{name}-insert', 'Добавить рисунок')
    if theme == 'LIGHT':
        ui.tap_when_ready('Добавить рисунок')
        ui.wait_for_control('Рисовать')
    else:
        ui.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    ui.tap_when_ready('Назад')
    ui.wait_for_control('Новая заметка')
    snapshot(f'{name}-home', 'Запись для проверки')
    ui.tap_when_ready('Меню')
    snapshot(f'{name}-drawer', 'Просроченные')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    ui.OUT = dates.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    root = ui.root_device()
    assert not ui.adb('shell', 'pm', 'list', 'packages', ui.PACKAGE).strip()
    result = subprocess.run(['adb', 'install', str(args.apk)], check=True, capture_output=True, text=True, timeout=120)
    assert result.stdout.strip().endswith('Success'), result.stdout
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    with tempfile.TemporaryDirectory(prefix='notels-matte-') as folder:
        ui.adb('shell', 'am', 'start', '-W', '-n', ui.PACKAGE + '/.MainActivity')
        ui.wait_for_control('Новая заметка')
        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        row, identity = subject(Path(folder) / 'seed')
    for theme in ('DARK', 'LIGHT'):
        exercise(theme, row, identity)
    proof = {'apk_sha256': hashlib.sha256(args.apk.read_bytes()).hexdigest(),
             'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
             'themes': ['DARK', 'LIGHT'], 'glass_transparency': 1.0, 'qemu': root}
    (ui.OUT / 'result.json').write_text(json.dumps(proof, indent=2) + '\n')


if __name__ == '__main__':
    main()
