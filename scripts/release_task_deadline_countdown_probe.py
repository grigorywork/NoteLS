"""Exercise the deadline countdown on a disposable Android emulator with the actual APK."""

import argparse
import calendar
import datetime as dt
import hashlib
import json
import re
import sqlite3
import xml.etree.ElementTree as ET
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory
from zoneinfo import ZoneInfo

import release_running_task_probe as running
import release_settings_gc_probe as ui
from live_hierarchy_probe import LiveHierarchy


TITLE = "Deadline countdown fixture"
TIMER = "Таймер"
RUNNING = "Таймер идёт"
UNTIL_DUE = "До срока выполнения"
PICKER_NEXT = "Далее"
DUE_TIME = "Время срока"
END_OF_DAY = "До конца выбранного дня"
NEXT_MONTH = ("Change to next month", "Перейти к следующему месяцу")
RUSSIAN_MONTHS = ("января", "февраля", "марта", "апреля", "мая", "июня",
                  "июля", "августа", "сентября", "октября", "ноября", "декабря")
DAY_TIMER = re.compile(r"(\d+)д\s+([01]?\d|2[0-3]):([0-5]\d):([0-5]\d)")


def visible(root, label):
    path = ui.match_path(root, label)
    return bool(path and ui.bounds(path[-1]))


def button_box(path):
    return next((ui.bounds(node) for node in reversed(path or ()) if node.get("clickable") == "true"
                 and node.get("enabled") == "true" and ui.bounds(node)), None)


def tap_box(box):
    assert box is not None
    x1, y1, x2, y2 = box
    ui.adb("shell", "input", "tap", (x1 + x2) // 2, (y1 + y2) // 2)


def epoch_seconds():
    return int(ui.adb("shell", "date", "+%s").strip())


def launch():
    status = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status


def stop():
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    running.wait(lambda: not running.process_id(), "The fixture process did not stop")


def leave_editor():
    ui.tap_when_ready("Назад")
    ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, "Новая задача") and visible(root, TITLE),
                     description="saved task visible on the home screen")


def create_task():
    ui.tap_when_ready("Новая задача")
    root = ui.wait_for_control("Название задачи")
    fields = [node for node in root.iter() if node.get("class") == "android.widget.EditText"
              and node.get("enabled") == "true" and ui.bounds(node)]
    assert fields, "No editable task title"
    tap_box(ui.bounds(min(fields, key=lambda node: ui.bounds(node)[1])))
    ui.adb("shell", "input", "text", TITLE.replace(" ", "%s"))
    ui.wait_for_control(TITLE)
    leave_editor()


def open_task():
    ui.tap_when_ready(TITLE)
    ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, TITLE) and visible(root, "Параметры задачи"),
                     description="the task editor with its hourglass")


def committed_task(schema):
    with TemporaryDirectory(prefix="notels-deadline-proof-") as folder:
        connection, _, _ = running.copy_database(Path(folder))
        with closing(connection):
            if schema is not None:
                assert connection.execute("PRAGMA user_version").fetchone() == (schema["version"],)
                assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (
                    schema["identityHash"],)
            connection.row_factory = sqlite3.Row
            rows = connection.execute("""
                SELECT id, syncId, title, createdAt, isTask, isCompleted, dayKey, reminderAt,
                       taskTimerStartedAt, taskElapsedMillis, taskDueAt, taskCountdownEndAt, taskCountdownMillis
                FROM notes WHERE title=? AND isDeleted=0 AND isPurged=0
            """, (TITLE,)).fetchall()
            assert len(rows) == 1, "Expected exactly one persistent fixture task"
            return dict(rows[0])


def deadline_menu(evidence=None):
    ui.tap_when_ready(TIMER)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: button_box(ui.match_path(root, UNTIL_DUE)) is not None,
                           description="hourglass menu with the deadline action")
    due = button_box(ui.match_path(root, UNTIL_DUE))
    custom = button_box(ui.match_path(root, "До времени…"))
    assert custom is not None and due[1] >= custom[3], "The deadline action is not below the custom time action"
    if evidence is not None:
        ui.snapshot(evidence, expected_package=ui.PACKAGE, required_text=UNTIL_DUE)
    tap_box(due)


def calendar_day(root, target):
    month_names = (calendar.month_name[target.month].casefold(), RUSSIAN_MONTHS[target.month - 1])
    day = re.compile(rf"(?<!\d){target.day}(?!\d)")
    year = re.compile(rf"(?<!\d){target.year}(?!\d)")
    results = set()

    def visit(node, parent):
        path = (*parent, node)
        text = (node.get("text", "") + " " + node.get("content-desc", "")).casefold()
        if day.search(text) and year.search(text) and any(month in text for month in month_names):
            box = button_box(path)
            if box is not None:
                results.add(tuple(box))
        for child in node:
            visit(child, path)

    visit(root, ())
    assert len(results) <= 1, (target, results)
    return next(iter(results), None)


def wheel_selection(root, label):
    wheel = next((node for node in root.iter() if node.get("content-desc") == label
                  and node.get("scrollable") == "true" and ui.bounds(node)), None)
    if wheel is None:
        return None
    for node in wheel.iter():
        match = re.fullmatch(rf"{re.escape(label)} (\d\d)", node.get("content-desc", ""))
        if match and (node.get("selected") == "true" or node.get("checked") == "true") and ui.bounds(node):
            return int(match[1]), ui.bounds(node), ui.bounds(wheel)
    return None


def scroll_wheel(label, original):
    root = ui.wait_for_root(ui.PACKAGE, lambda root: (value := wheel_selection(root, label)) is not None
                            and value[0] == original, description=f"{label} wheel at {original:02d}")
    _, item, wheel = wheel_selection(root, label)
    x, y = (item[0] + item[2]) // 2, (item[1] + item[3]) // 2
    distance = item[3] - item[1]
    assert y + distance < wheel[3], (label, item, wheel)
    ui.adb("shell", "input", "swipe", x, y, x, y + distance, 450)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: (value := wheel_selection(root, label)) is not None
                            and value[0] < original, description=f"scroll changes the {label} selection")
    return wheel_selection(root, label)[0]


def choose_future_end_of_day(today, target, verify_wheels):
    ui.wait_for_control(PICKER_NEXT)
    ui.snapshot("02-missing-deadline-opens-calendar", expected_package=ui.PACKAGE, required_text=PICKER_NEXT)
    if (today.year, today.month) != (target.year, target.month):
        root = ui.wait_for_root(ui.PACKAGE, lambda root: any(button_box(ui.match_path(root, label)) for label in NEXT_MONTH),
                               description="DatePicker next month")
        tap_box(next(box for label in NEXT_MONTH if (box := button_box(ui.match_path(root, label))) is not None))
    root = ui.wait_for_root(ui.PACKAGE, lambda root: bool(calendar_day(root, target)), description=f"calendar day {target}")
    tap_box(calendar_day(root, target))
    ui.tap_when_ready(PICKER_NEXT)
    ui.wait_for_control(DUE_TIME)
    wheel = None
    if verify_wheels:
        wheel = {"hour": scroll_wheel("Часы", 23), "minute": scroll_wheel("Минуты", 59)}
        ui.snapshot("03a-deadline-wheels-scrolled", expected_package=ui.PACKAGE, required_text=DUE_TIME)
    ui.snapshot("03-deadline-end-of-day-action", expected_package=ui.PACKAGE, required_text=END_OF_DAY)
    ui.tap_when_ready(END_OF_DAY)
    return wheel


def remaining(root):
    matches = [DAY_TIMER.fullmatch(node.get("text", "")) for node in root.iter() if ui.bounds(node)]
    values = {tuple(map(int, match.groups())) for match in matches if match is not None}
    assert len(values) <= 1, values
    if values:
        parts, = values
        day, hour, minute, second = parts
        assert day > 0, parts
        return ((day * 24 + hour) * 60 + minute) * 60 + second
    return None


def timer_evidence(name, endpoint_ms, must_be_less_than=None):
    def ready(root):
        value = remaining(root)
        return (visible(root, TITLE) and visible(root, RUNNING) and value is not None and
                (must_be_less_than is None or value < must_be_less_than))

    lower_time = epoch_seconds()
    ui.wait_for_root(ui.PACKAGE, ready, description="visible countdown with days, hours, minutes and seconds")
    ui.snapshot(name, expected_package=ui.PACKAGE, required_text=TITLE)
    upper_time = epoch_seconds()
    root = ET.parse(ui.OUT / (name + ".xml")).getroot()
    assert ready(root), "Captured duration must show all units and keep counting down"
    value = remaining(root)
    assert endpoint_ms // 1_000 - upper_time - 2 <= value <= endpoint_ms // 1_000 - lower_time + 1, (
        endpoint_ms, lower_time, upper_time, value)
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--schema-json", type=Path)
    parser.add_argument("--verify-time-wheels", action="store_true", help="Also scroll the hour and minute wheels")
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    assert api in (28, 35), api
    assert ui.adb("install", "-r", args.apk).strip().endswith("Success")
    assert ui.adb("shell", "pm", "clear", ui.PACKAGE).strip() == "Success"
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    schema = json.loads(args.schema_json.read_text())["database"] if args.schema_json else None
    zone = ZoneInfo(ui.adb("shell", "getprop", "persist.sys.timezone").strip() or "UTC")

    launch()
    create_task()
    stop()
    before = committed_task(schema)
    assert before["isTask"] == 1 and before["isCompleted"] == 0
    assert before["taskDueAt"] is None and before["taskCountdownEndAt"] is None and before["taskCountdownMillis"] == 0

    launch()
    open_task()
    today = dt.datetime.fromtimestamp(epoch_seconds(), zone).date()
    target = today + dt.timedelta(days=2)
    next_midnight = dt.datetime.combine(target + dt.timedelta(days=1), dt.time(), zone)
    endpoint_ms = int(max(next_midnight.timestamp(), next_midnight.replace(fold=1).timestamp())) * 1_000 - 1
    assert dt.datetime.fromtimestamp(endpoint_ms / 1_000, zone).date() == target
    assert dt.datetime.fromtimestamp((endpoint_ms + 1) / 1_000, zone).date() > target
    deadline_menu("01-hourglass-deadline-bottom-action")
    wheel = choose_future_end_of_day(today, target, args.verify_time_wheels)
    shown = timer_evidence("04-countdown-started", endpoint_ms)
    leave_editor()
    stop()
    saved = committed_task(schema)
    assert saved["taskDueAt"] == saved["taskCountdownEndAt"] == endpoint_ms
    assert all(saved[key] == before[key] for key in before if key not in (
        "taskDueAt", "taskCountdownEndAt", "taskCountdownMillis")), "Starting the countdown changed other task fields"

    launch()
    open_task()
    reopened = timer_evidence("05-countdown-reopened", endpoint_ms, must_be_less_than=shown)
    leave_editor()
    stop()
    assert committed_task(schema) == saved, "Reopening changed the committed timer or task identity"
    assert not any(path.name.endswith((".db", ".sqlite", ".sqlite3", "-wal", "-shm")) for path in ui.OUT.rglob("*")), (
        "Do not archive Room fixture files")
    result = {
        "api": api,
        "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        "zone": str(zone),
        "chosen_day": target.isoformat(),
        "deadline_ms": endpoint_ms,
        "countdown_end_ms": saved["taskCountdownEndAt"],
        "visible_remaining_seconds_started": shown,
        "visible_remaining_seconds_reopened": reopened,
        "persisted_unchanged_on_reopen": True,
        "scrolled_time_wheels": wheel,
    }
    (ui.OUT / "task-deadline-countdown-proof.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
