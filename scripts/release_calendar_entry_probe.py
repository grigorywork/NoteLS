"""Verify calendar editor actions in the signed APK on a disposable Android emulator."""

import argparse
import datetime
import hashlib
import json
import re
import uuid
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory
from zoneinfo import ZoneInfo

import release_running_task_probe as running
import release_settings_gc_probe as ui
from live_hierarchy_probe import LiveHierarchy
from release_subtasks_probe import replace_database


def launch(*arguments):
    status = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity", *arguments)
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status


def open_from_day(title):
    ui.tap_when_ready(title)
    ui.tap_when_ready("Дата в календаре")
    ui.wait_for_control("Перенести на другой день")


def show_day():
    month_toggle = "Показать дела дня"
    day_toggle = "Показать месяц"
    root = ui.wait_for_root(ui.PACKAGE, lambda document: (
        ui.match_path(document, month_toggle) or ui.match_path(document, day_toggle)
    ), description="calendar after editor navigation")
    if ui.match_path(root, month_toggle):
        ui.tap_when_ready(month_toggle)
    ui.wait_for_control("Дела дня")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--schema-json", type=Path, required=True)
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)

    ui.root_device()
    assert ui.adb("install", "-r", args.apk).strip().endswith("Success")
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    launch()
    ui.wait_for_control("Новая заметка")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    schema = json.loads(args.schema_json.read_text())["database"]
    now = int(ui.adb("shell", "date", "+%s").strip())
    zone = ZoneInfo(ui.adb("shell", "getprop", "persist.sys.timezone").strip() or "UTC")
    day = (datetime.datetime.fromtimestamp(now, zone).date() - datetime.date(1970, 1, 1)).days
    sources = {}
    with TemporaryDirectory(prefix="notels-calendar-entry-") as directory:
        connection, remote, target = running.copy_database(Path(directory))
        assert connection.execute("PRAGMA user_version").fetchone() == (schema["version"],)
        assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (schema["identityHash"],)
        for kind, task in (("note", 0), ("task", 1)):
            identity = str(uuid.uuid4())
            title = f"Calendar {kind} {identity[:8]}"
            body = f"Original calendar {kind}"
            running.insert(connection, "notes", {
                "syncId": identity, "title": title, "content": body, "dayKey": day, "isTask": task,
                "createdAt": now * 1000, "updatedAt": now * 1000,
            })
            sources[kind] = (title, body, identity, task)
        replace_database(connection, target, remote)

    launch("-a", "com.notessync.app.OPEN_PLANNER", "-d", "notels://planner")
    show_day()
    open_from_day(sources["note"][0])
    ui.snapshot("note-date-menu", expected_package=ui.PACKAGE, required_text="Дублировать на день")
    ui.tap_when_ready("Дублировать на день")
    ui.tap_when_ready("Дублировать")
    ui.wait_for_control("Копия создана")
    ui.tap_when_ready("Назад")

    show_day()
    open_from_day(sources["task"][0])
    ui.tap_when_ready("Еженедельный повтор")
    ui.snapshot("task-weekly-repeat", expected_package=ui.PACKAGE, required_text="Время · 09:00")
    ui.tap_when_ready("Время · 09:00")
    ui.tap_when_ready("Минуты 01")
    ui.tap_when_ready("Готово")
    ui.wait_for_control("Время · 09:01")
    ui.tap_when_ready("Создать копии")
    ui.wait_for_control("Создано копий: 4")
    ui.tap_when_ready("Назад")
    show_day()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    counts = {}
    with TemporaryDirectory(prefix="notels-calendar-result-") as directory:
        connection, _, _ = running.copy_database(Path(directory))
        with closing(connection):
            for kind, (title, body, identity, task) in sources.items():
                rows = connection.execute(
                    "SELECT syncId, content, dayKey, calendarMinute, isTask FROM notes WHERE title=? AND isDeleted=0 ORDER BY dayKey",
                    (title,),
                ).fetchall()
                assert [row for row in rows if row[0] == identity] == [(identity, body, day, None, task)], rows
                copies = [row for row in rows if row[0] != identity]
                expected = [(body, day + gap, 541, task) for gap in (0, 7, 14, 21)] if task else [(body, day, None, task)]
                assert [row[1:] for row in copies] == expected, copies
                assert len({row[0] for row in copies}) == len(copies)
                counts[kind] = len(copies)

    (ui.OUT / "result.json").write_text(json.dumps({
        "status": "success",
        "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()),
        "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        "room": schema["version"],
        "copies": counts,
    }, indent=2))


if __name__ == "__main__":
    main()
