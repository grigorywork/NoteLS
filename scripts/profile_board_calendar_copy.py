"""Check that copying a dated Board note refreshes an already-mounted calendar widget."""

import argparse
from datetime import date
import hashlib
import json
from pathlib import Path
import re
import shutil
from time import sleep
from uuid import uuid4

import calendar_widget_host_probe as calendar
from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


FIXTURE = 'Копия'


class BoardCalendarHost(calendar.CalendarWidgetHost):
    def prepare(self):
        anchor = '            if ("home-button".equals(kind) || "home-notes".equals(kind)) {'
        assert calendar.JAVA.count(anchor) == 1
        addition = '''            if ("board-month".equals(kind)) {
                if(nonce==null || !nonce.matches("[a-f0-9]{32}"))throw new AssertionError("Invalid host nonce");
                ComponentName component=new ComponentName("com.notessync.app","com.notessync.app.widget.CalendarWidgetProvider");
                AppWidgetProviderInfo info=mount(component,448,580);
                JSONObject result=new JSONObject();result.put("nonce",nonce);result.put("status","success");
                result.put("provider",info.provider.flattenToString());result.put("widget_id",widgetId);save(result);
                return;
            }
'''
        original = calendar.JAVA
        try:
            calendar.JAVA = original.replace(anchor, addition + anchor)
            super().prepare()
        finally:
            calendar.JAVA = original


def stage(schema, output, today):
    path = output / 'fixture-db'
    db, remote, destination = running.copy_database(path)
    identity = board.new_id()
    try:
        expected = json.loads(schema.read_text())['database']
        assert db.execute('PRAGMA user_version').fetchone() == (expected['version'],)
        assert db.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (expected['identityHash'],)
        owner = running.insert(db, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        running.insert(db, 'notes', {'syncId': identity, 'notebookId': owner, 'title': FIXTURE, 'content': 'Calendar copy fixture',
                                    'dayKey': today, 'updatedAt': 120})
        replace_database(db, destination, remote)
        return owner, identity
    finally:
        shutil.rmtree(path)


def cell_count(root, nonce):
    if not ui.match_path(root, 'fixture-host:' + nonce):
        return None
    rows = [node.get('text','') for node in root.iter() if FIXTURE in node.get('text','') and ui.bounds(node)]
    return rows[0].count(FIXTURE) if len(rows) == 1 else None


def host_task():
    state = ui.adb('shell', 'dumpsys', 'activity', 'activities')
    tasks = set(re.findall(re.escape(calendar.PACKAGE) + r'/\.HostActivity\s+t(\d+)', state))
    assert len(tasks) == 1, tasks
    return tasks.pop()


def run(apk, schema, output, expect_stale=False):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    board.set_screen(1100, 1300, 200)
    host = BoardCalendarHost()
    host.prepare()
    try:
        today = (date.fromisoformat(ui.adb('shell', 'date', '+%Y-%m-%d').strip()) - date(1970, 1, 1)).days
        board.start_notes()
        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        owner, original = stage(schema, output, today)
        nonce = uuid4().hex
        startup = ui.adb('shell', 'am', 'start', '-W', '-n', calendar.PACKAGE + '/.HostActivity',
                         '--es', 'kind', 'board-month', '--es', 'nonce', nonce)
        assert re.search(r'(?m)^Status:\s*ok\s*$', startup), startup
        ui.wait_for_root(calendar.PACKAGE, lambda root: cell_count(root, nonce) == 1,
                         description='actual mounted calendar initially shows exactly one dated board note')
        task = host_task()
        details = json.loads(ui.adb('shell', 'cat', '/sdcard/Android/data/' + calendar.PACKAGE + '/files/widget-report.json'))
        assert details['status']=='success' and details['nonce']==nonce and details['widget_id'] > 0
        ui.snapshot('calendar-before-board-copy', expected_package=calendar.PACKAGE, expected_nonce=nonce, required_text=FIXTURE)

        board.start_notes()
        ui.tap_when_ready('Доска')
        ui.tap_when_ready('Выбрать блокнот')
        ui.tap_when_ready(board.WORK)
        board.menu_from_card(FIXTURE)
        ui.tap_when_ready('Дублировать')
        ui.wait_for_root(ui.PACKAGE, lambda root: sum(node.get('text') == FIXTURE for node in root.iter()) == 2,
                         description='two normal note cards after exact board duplication')
        ui.snapshot('dated-duplicate-on-board', expected_package=ui.PACKAGE, required_text=FIXTURE)
        ui.adb('shell', 'am', 'task', 'focus', task)
        expected_count = 1 if expect_stale else 2
        if expect_stale:
            sleep(3)
        ui.wait_for_root(calendar.PACKAGE, lambda root: cell_count(root, nonce) == expected_count,
                         description='the same already-mounted calendar has the expected dated record preview')
        assert host_task() == task
        ui.snapshot('calendar-after-board-copy', expected_package=calendar.PACKAGE, expected_nonce=nonce, required_text=FIXTURE)
        ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
        staged = output / 'observed-db'
        db, _, _ = running.copy_database(staged)
        try:
            rows = db.execute('SELECT syncId,notebookId,dayKey,content FROM notes WHERE title=?', (FIXTURE,)).fetchall()
            assert len(rows) == 2 and len({row[0] for row in rows}) == 2
            assert original in {row[0] for row in rows}
            assert all(row[1:] == (owner, today, 'Calendar copy fixture') for row in rows)
        finally:
            db.close()
            shutil.rmtree(staged)
        report = {'status':'success','api':api,'apk_sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),
                  'records_before':1,'stored_records_after':2,'widget_records_after':expected_count,
                  'baseline_expected_stale':expect_stale,'same_existing_widget_id':details['widget_id'],
                  'same_existing_android_task':task,'retained_day_and_notebook':True}
        (output / 'board-calendar-copy-result.json').write_text(json.dumps(report,indent=2)+'\n')
    finally:
        host.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--expect-stale', action='store_true')
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output, expect_stale=args.expect_stale)


if __name__ == '__main__':
    main()
