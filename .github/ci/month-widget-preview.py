"""Branch-only Android check of the actual widget host using the exact debug APK."""
import argparse
import datetime
import tempfile
import uuid
from pathlib import Path
from zoneinfo import ZoneInfo

import release_calendar_typography_probe as probe

parser = argparse.ArgumentParser()
parser.add_argument('output', type=Path)
args = parser.parse_args()
args.output.mkdir(parents=True, exist_ok=True)
probe.OUT = probe.ui.OUT = args.output
ui = probe.ui
ui.root_device()
ui.adb('install', '-r', 'app/build/outputs/apk/debug/app-debug.apk')
ui.adb('shell', 'wm', 'size', '960x1920')
ui.adb('shell', 'wm', 'density', '480')
ui.adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
helper = probe.LiveHierarchy()
host = probe.CalendarWidgetHost()
try:
    helper.prepare()
    ui.tree = helper.tree
    ui.adb('shell', 'am', 'start', '-W', '-n', ui.PACKAGE + '/.MainActivity')
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    with tempfile.TemporaryDirectory(prefix='notels-month-debug-') as scratch:
        connection, remote, target = probe.running.copy_database(Path(scratch))
        zone = ZoneInfo(ui.adb('shell', 'getprop', 'persist.sys.timezone').strip() or 'UTC')
        stamp = int(ui.adb('shell', 'date', '+%s').strip())
        today = datetime.datetime.fromtimestamp(stamp, zone).date()
        first = today.replace(day=1)
        start = first - datetime.timedelta(days=first.weekday())
        probe.FIXTURE_POSITION = (today - start).days
        for title, offset, protected in [('Typography visible 😀 Кириллица', 0, False),
                                         ('PRIVATE_CALENDAR_SECRET', 0, True),
                                         ('Забрать материалы', 2, False),
                                         ('Встреча на объекте', 4, False)]:
            day = (today - datetime.date(1970, 1, 1)).days + offset
            probe.running.insert(connection, 'notes', dict(syncId=uuid.uuid4().hex,title=title,dayKey=day,
                createdAt=stamp*1000,updatedAt=stamp*1000,isTask=1,isCompleted=1,isProtected=int(protected),taskColor='mint'))
        probe.replace_database(connection, target, remote)
    probe.open_widget_settings()
    probe.tap('Зелёные и зачёркнутые')
    probe.tap('35%')
    host.prepare()
    before = probe.host_snapshot('month','default',1.0,'month-debug',True,alpha=89)
    pid_command=f'pidof {ui.PACKAGE} || true'
    pids=ui.adb('shell',pid_command).split()
    assert len(pids)==1 and pids[0].isdigit(),pids
    ui.adb('shell','kill','-KILL',pids[0])
    probe.running.wait(lambda:not ui.adb('shell',pid_command).strip(),'NoteLS process still alive')
    retained = probe.host_snapshot('month','default',1.0,'month-debug-retained',True,retained=True,alpha=89)
    assert retained['widget_id']==before['widget_id']
    assert not ui.adb('shell',pid_command).strip()
    print('The transparent debug month frame and its entries survived stopping the NoteLS process')
    probe.open_widget_settings()
    probe.choose_font('Стандартный', 'Моноширинный', 'widget')
    probe.tap('Крупный', anchor='Сбросить текст виджетов')
    probe.wait_preferences({'calendar_widget_font':'MONO','calendar_widget_text_size':'LARGE'})
    ui.adb('shell', 'settings', 'put', 'system', 'font_scale', '1.6')
    large = probe.host_snapshot('month','monospace',1.15,'month-debug-large-system',True,alpha=89)
    assert abs(large['font_scale'] - 1.6) < .01
    print('The month header, entire grid and fixture fit with the live system font scale at 160%')
finally:
    host.close()
    if helper.temporary:helper.temporary.cleanup()
