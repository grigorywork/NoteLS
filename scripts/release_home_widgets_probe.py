"""Bind and operate both NoteLS home widgets on a real disposable Android widget host."""

import argparse
import hashlib
import json
import re
import shutil
import uuid
from pathlib import Path

from calendar_widget_host_probe import CalendarWidgetHost, PACKAGE as HOST
from live_hierarchy_probe import LiveHierarchy
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database

TITLE = re.compile(r"Widget note \d\d$")
NOTES_WIDGET = "home-notes"
CALENDAR_BUTTON_LABELS = ("Открыть календарь NoteLS", "Open the NoteLS calendar")


def host_node(root, label):
    path = ui.match_path(root, label)
    return path[-1] if path and ui.bounds(path[-1]) else None


def click(node):
    x, y, right, bottom = ui.bounds(node)
    ui.adb("shell", "input", "tap", (x + right) // 2, (y + bottom) // 2)


def notes(root):
    return [node for node in root.iter() if TITLE.fullmatch(node.get("text", "")) and ui.bounds(node)]


def mount(kind, accepts):
    nonce = uuid.uuid4().hex
    start = ui.adb("shell", "am", "start", "-W", "-n", HOST + "/.HostActivity",
                   "--es", "kind", kind, "--es", "nonce", nonce)
    assert re.search(r"(?m)^Status:\s*ok\s*$", start), start
    def ready(root):
        return host_node(root, "fixture-host:" + nonce) is not None and accepts(root)

    root = ui.wait_for_root(HOST, ready, description="live mounted " + kind)
    report = json.loads(ui.adb("shell", "cat", "/sdcard/Android/data/" + HOST + "/files/widget-report.json"))
    assert report["status"] == "success" and report["nonce"] == nonce
    return root, nonce


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--schema-json", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    ui.OUT = args.output
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    ui.adb("install", "-r", args.apk)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    host = CalendarWidgetHost()
    host.prepare()
    try:
        ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
        ui.wait_for_control("Поиск заметок")
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        fixture = args.output / "fixture-db"
        connection, remote, target = running.copy_database(fixture)
        profile = json.loads(args.schema_json.read_text())["database"]
        assert connection.execute("PRAGMA user_version").fetchone() == (profile["version"],)
        assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (profile["identityHash"],)
        for index in range(1, 13):
            running.insert(connection, "notes", {
                "syncId": "home-widget-note-" + str(index), "title": f"Widget note {index:02}",
                "content": f"Preview text {index:02} on the home screen.", "updatedAt": index,
            })
        running.insert(connection, "notes", {
            "syncId": "home-widget-private", "title": "PRIVATE_NOTES_WIDGET_SECRET",
            "content": "PRIVATE_NOTES_WIDGET_SECRET", "isProtected": 1, "updatedAt": 99,
        })
        replace_database(connection, target, remote)
        shutil.rmtree(fixture)
        ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
        ui.wait_for_control("Поиск заметок")

        def button(root):
            return next((node for label in CALENDAR_BUTTON_LABELS if (node := host_node(root, label)) is not None), None)

        root, nonce = mount("home-button", lambda root: button(root) is not None)
        ui.snapshot("calendar-button-1x1", expected_package=HOST, expected_nonce=nonce)
        click(button(root))
        ui.wait_for_control("Предыдущий месяц")
        ui.snapshot("calendar-opened-from-widget", expected_package=ui.PACKAGE, required_text="Календарь")

        root, nonce = mount(NOTES_WIDGET, lambda root: host_node(root, "Widget note 12") is not None)
        assert host_node(root, "Preview text 12 on the home screen.") is not None
        assert not any("PRIVATE_NOTES_WIDGET_SECRET" in node.get("text", "") for node in root.iter())
        ui.snapshot("notes-widget-top", expected_package=HOST, expected_nonce=nonce, required_text="Widget note 12")
        first = notes(root)
        assert len(first) >= 2
        x1, y1, right, bottom = ui.bounds(first[0])
        x = (x1 + right) // 2
        _, y2, _, bottom2 = ui.bounds(first[-1])
        ui.adb("shell", "input", "swipe", x, (y2 + bottom2)//2, x, (y1 + bottom)//2, 350)

        def shifted(root):
            visible = notes(root)
            if not host_node(root, "fixture-host:" + nonce) or not visible:
                return False
            return visible[0].get("text") not in {note.get("text") for note in first[:1]}

        scrolled = ui.wait_for_root(HOST, shifted, description="scroll moves the note collection")
        ui.snapshot("notes-widget-scrolled", expected_package=HOST, expected_nonce=nonce)
        visible = notes(scrolled)
        row = visible[1] if len(visible)>1 else visible[0]
        title = row.get("text")
        click(row)
        ui.wait_for_root(ui.PACKAGE, lambda root: any(node.get("class")=="android.widget.EditText" and node.get("text")==title for node in root.iter()),
                         description="note editor opens the exact tapped note")
        ui.snapshot("note-opened-from-widget", expected_package=ui.PACKAGE, required_text=title)

        root, _ = mount(NOTES_WIDGET, lambda root: host_node(root, "Новая заметка") is not None)
        click(host_node(root, "Новая заметка"))
        ui.wait_for_root(ui.PACKAGE, lambda root: host_node(root, "Заголовок") is not None and host_node(root, "Текст заметки") is not None,
                         description="widget plus opens a blank regular note")
        ui.snapshot("new-note-from-widget", expected_package=ui.PACKAGE)
        (args.output / "home-widgets-result.json").write_text(json.dumps({
            "status": "success", "api": api,
            "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
            "calendar_widget_opens_calendar": True, "notes_widget_scrolls": True,
            "tapped_note": title, "new_regular_note_opened": True,
            "protected_fixture_not_displayed": True,
        }, indent=2) + "\n")
    finally:
        host.close()


if __name__ == "__main__":
    main()
