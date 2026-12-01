"""Check that an already-bound recent-notes collection removes a newly protected note."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import time

from calendar_widget_host_probe import CalendarWidgetHost, PACKAGE as HOST
from live_hierarchy_probe import LiveHierarchy
import release_home_widgets_probe as widget
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


BOOK = 'Widget audit notebook'
PUBLIC = 'Widget audit public note'
PROTECTED = 'Widget audit protected fixture'
BODY = 'Live cached widget preview'
IDENTITY = 'live-widget-audit-retained-id'


def host_pid():
    return ui.adb('shell', 'pidof', HOST).strip()


def source_widget_id():
    report = ui.adb('shell', 'cat', '/sdcard/Android/data/' + HOST + '/files/widget-report.json')
    return json.loads(report)['widget_id']


def at_home(root):
    return ui.match_path(root, 'Поиск заметок') and not ui.match_path(root, 'Блокноты')


def edits(root):
    return [node for node in root.iter() if node.get('class') == 'android.widget.EditText' and ui.bounds(node)]


def verify(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    host = CalendarWidgetHost()
    host.prepare()
    try:
        ui.adb('shell', 'am', 'start', '-W', '-n', ui.PACKAGE + '/.MainActivity')
        ui.wait_for_root(ui.PACKAGE, at_home, description='NoteLS starts before seeding')
        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        fixture = output / 'fixture-db'
        connection, remote, destination = running.copy_database(fixture)
        try:
            profile = json.loads(schema.read_text())['database']
            assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
            assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
            book = running.insert(connection, 'notebooks', {'syncId': 'widget-audit-book', 'name': BOOK})
            protected_id = running.insert(connection, 'notes', {'syncId': IDENTITY, 'title': PROTECTED,
                                                                'content': BODY, 'notebookId': book, 'updatedAt': 11})
            running.insert(connection, 'notes', {'syncId': 'always-public-widget-note', 'title': PUBLIC, 'updatedAt': 10})
            replace_database(connection, destination, remote)
        finally:
            shutil.rmtree(fixture)
        mounted, nonce = widget.mount(widget.NOTES_WIDGET, lambda root: widget.host_node(root, PROTECTED) is not None)
        old_host_pid = host_pid()
        old_widget_id = source_widget_id()
        assert old_host_pid and old_widget_id > 0
        assert widget.host_node(mounted, BODY) is not None
        ui.snapshot('widget-before-protection', expected_package=HOST, expected_nonce=nonce, required_text=PROTECTED)
        widget.click(widget.host_node(mounted, PROTECTED))
        ui.wait_for_root(ui.PACKAGE, lambda root: any(node.get('text') == PROTECTED for node in edits(root)),
                         description='the widget opens its note while public')
        ui.tap_when_ready('Назад')
        ui.wait_for_root(ui.PACKAGE, at_home, description='return to the notes list')
        ui.tap_when_ready('Меню')
        ui.wait_for_control(BOOK)
        ui.tap_when_ready('Действия с блокнотом')
        ui.tap_when_ready('Защитить паролем')
        # Bringing up the IME may reposition the dialog between the two field taps.
        for index in range(2):
            dialog = ui.wait_for_root(ui.PACKAGE,
                                      lambda root: ui.match_path(root, 'Пароль блокнота') and len(edits(root)) == 2,
                                      description='two actual password fields')
            field = sorted(edits(dialog), key=lambda node: ui.bounds(node)[1])[index]
            widget.click(field)
            ui.adb('shell', 'input', 'text', 'fixture1234')

        def save_ready(root):
            path = ui.match_path(root, 'Сохранить')
            return path and any(node.get('enabled') == 'true' and node.get('clickable') == 'true' for node in path)

        enabled = ui.wait_for_root(ui.PACKAGE, save_ready, description='both fixture passwords are accepted')
        action = next(node for node in reversed(ui.match_path(enabled, 'Сохранить'))
                      if node.get('enabled') == 'true' and node.get('clickable') == 'true')
        widget.click(action)
        ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, BOOK) and not ui.match_path(root, 'Пароль блокнота'),
                         description='the password dialog closes')
        ui.tap_when_ready('Действия с блокнотом')
        ui.wait_for_control('Снять защиту')
        ui.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
        ui.wait_for_control('Блокноты')
        ui.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
        ui.wait_for_root(ui.PACKAGE, at_home, description='return to main list before opening the same widget')
        ui.adb('shell', 'input keyevent KEYCODE_BACK && input keyevent KEYCODE_BACK')
        ui.wait_for_root(HOST,
                         lambda root: widget.host_node(root, 'fixture-host:' + nonce) is not None
                         and widget.host_node(root, PUBLIC) is not None
                         and widget.host_node(root, PROTECTED) is None and widget.host_node(root, BODY) is None,
                         description='the original mounted widget removes the protected row and keeps the public row')
        assert host_pid() == old_host_pid and source_widget_id() == old_widget_id
        ui.snapshot('same-widget-after-protection', expected_package=HOST, expected_nonce=nonce, required_text=PUBLIC)
        ui.adb('shell', 'am', 'start', '-W', '-n', ui.PACKAGE + '/.MainActivity', '-a',
               'com.notessync.app.widget.OPEN_NOTE', '--el', 'widgetNoteId', protected_id,
               '--es', 'widgetNoteSyncId', IDENTITY)
        ui.wait_for_root(ui.PACKAGE, at_home, description='the stale widget link returns safely to notes')
        for _ in range(3):
            time.sleep(.35)
            root = ui.wait_for_root(ui.PACKAGE, at_home, description='the stale row remains closed')
            assert all(node.get('text') not in {PROTECTED, BODY} for node in edits(root))
        ui.snapshot('stale-widget-link-remains-closed', expected_package=ui.PACKAGE)
        (output / 'widget-live-privacy-result.json').write_text(json.dumps({
            'status': 'success', 'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
            'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
            'same_widget_id': old_widget_id, 'same_host_pid': old_host_pid, 'protected_preview_removed': True,
            'unrelated_public_row_kept': True, 'stale_link_rejected': True,
        }, indent=2) + '\n')
    except Exception:
        ui.snapshot('widget-live-privacy-failure')
        raise
    finally:
        host.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    args = parser.parse_args()
    verify(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
