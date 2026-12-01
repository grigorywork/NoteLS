"""Tap the real Android Calendar widget while a note draft is warm."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil

from calendar_widget_host_probe import CalendarWidgetHost, PACKAGE as HOST
from live_hierarchy_probe import LiveHierarchy
import release_home_widgets_probe as widgets
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database

ANCHOR = 'Existing public note for widget draft audit'
DRAFT = 'Keep the typed widget draft'


def editable(root, label):
    return next((node for node in root.iter() if node.get('text') == label and
                 node.get('class') == 'android.widget.EditText' and ui.bounds(node)), None)


def open_blank_widget_note():
    root, _ = widgets.mount(widgets.NOTES_WIDGET, lambda tree: widgets.host_node(tree, 'Новая заметка') is not None)
    widgets.click(widgets.host_node(root, 'Новая заметка'))
    return ui.wait_for_root(ui.PACKAGE, lambda tree: ui.match_path(tree, 'Заголовок') and
                            ui.match_path(tree, 'Текст заметки'), description='real plus widget opens a blank note')


def calendar_button(root):
    return next((node for label in widgets.CALENDAR_BUTTON_LABELS if (node := widgets.host_node(root, label)) is not None), None)


def open_calendar_from_warm_editor(caption):
    root, nonce = widgets.mount('home-button', lambda tree: calendar_button(tree) is not None)
    ui.snapshot(caption + '-calendar-tile', expected_package=HOST, expected_nonce=nonce)
    widgets.click(calendar_button(root))
    ui.wait_for_control('Предыдущий месяц')
    ui.snapshot(caption + '-calendar', expected_package=ui.PACKAGE, required_text='Календарь')


def audit(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(900, 1450, 270)
    host = CalendarWidgetHost()
    host.prepare()
    try:
        board.start_notes()
        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        before = output / 'fixture-before'
        connection, remote, destination = running.copy_database(before)
        profile = json.loads(schema.read_text())['database']
        identity = board.new_id()
        try:
            assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
            assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
            running.insert(connection, 'notes', {'syncId': identity, 'title': ANCHOR})
            replace_database(connection, destination, remote)
        finally:
            shutil.rmtree(before)
        board.start_notes()
        open_blank_widget_note()
        ui.snapshot('untouched-draft', expected_package=ui.PACKAGE)
        open_calendar_from_warm_editor('untouched')

        open_blank_widget_note()
        ui.tap_when_ready('Заголовок')
        ui.adb('shell', 'input', 'text', DRAFT.replace(' ', '%s'))
        ui.wait_for_root(ui.PACKAGE, lambda tree: editable(tree, DRAFT), description='actual draft now contains editable text')
        ui.snapshot('typed-draft', expected_package=ui.PACKAGE, required_text=DRAFT)
        open_calendar_from_warm_editor('typed')

        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        after = output / 'fixture-after'
        connection, _, _ = running.copy_database(after)
        try:
            rows = connection.execute('SELECT syncId,title,content,isDeleted,isPurged FROM notes ORDER BY id').fetchall()
            assert rows[0] == (identity, ANCHOR, '', 0, 0), 'Anchor note changed after Calendar navigation'
            assert len([row for row in rows if row[1:] == (DRAFT, '', 0, 0)]) == 1, 'Meaningful draft text did not persist'
            empty = sum(not row[1] and not row[2] and not row[3] and not row[4] for row in rows)
            result = {'status': 'success' if not empty else 'failure',
                      'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
                      'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
                      'actual_remoteviews_widget_tap': True, 'untouched_persisted_drafts': empty,
                      'typed_draft_preserved': True, 'original_note_preserved': True}
            (output / 'widget-calendar-draft-result.json').write_text(json.dumps(result, indent=2) + '\n')
            assert empty == 0, 'Actual Calendar widget inserted an untouched editor draft'
            assert len(rows) == 2, 'Expected exactly the original note and typed draft'
        finally:
            connection.close()
            shutil.rmtree(after)
    finally:
        host.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    audit(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
