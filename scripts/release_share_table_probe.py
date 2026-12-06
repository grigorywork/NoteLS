"""Verify the Android share chooser and the editor's table indicator."""

import argparse
import hashlib
import json
import re
import uuid
import xml.etree.ElementTree as ET
from pathlib import Path

import quick_intent_caller as caller
import release_launcher_icon_probe as launcher
import release_settings_gc_probe as ui
from live_hierarchy_probe import LiveHierarchy


TITLE = "NoteLS share indicator"
BODY = "Synthetic text shared into NoteLS"


def show_chooser():
    choice = ui.adb("shell", "cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.CHOOSER")
    package = re.findall(r"([\w.]+)/[\w.$]+", choice)[-1]
    nonce = uuid.uuid4().hex
    ui.adb("shell", "am", "force-stop", caller.PACKAGE)
    status = ui.adb("shell", "am", "start", "-W", "-n", caller.PACKAGE + "/.CallerActivity",
                    "--es", "proof_mode", "share", "--es", "proof_nonce", nonce)
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status
    root = ui.wait_for_root(caller.PACKAGE, lambda root: ui.match_path(root, "Share synthetic text"),
                            description="disposable share caller")
    assert any(nonce in node.get("text", "") for node in root.iter())
    tap_path(ui.match_path(root, "Share synthetic text"))
    ui.wait_for_root(package, lambda root: ui.match_path(root, "NoteLS"), description="system share chooser")
    return package


def tap_path(path):
    node = next((node for node in reversed(path) if node.get("clickable") == "true"), path[-1])
    bounds = ui.bounds(node)
    assert bounds, node.attrib
    x0, y0, x1, y1 = bounds
    ui.adb("shell", "input", "tap", (x0 + x1) // 2, (y0 + y1) // 2)


def table_indicator(name, selected):
    def matches(root):
        path = ui.match_path(root, "Таблица") or ()
        # Compose exports the selection on the clickable parent of the label as checked.
        return any(node.get("clickable") == "true" and node.get("checkable") == "true"
                   and node.get("checked") == str(selected).lower() for node in path)

    ui.wait_for_root(ui.PACKAGE, matches, description="table indicator " + name)
    ui.snapshot(name, expected_package=ui.PACKAGE)
    assert matches(ET.parse(ui.OUT / (name + ".xml")).getroot()), name


def select_icon(alias, label):
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    ui.open_settings()
    launcher.tap_icon(label)
    launcher.wait_launcher(alias)
    return launcher.text_targets(alias)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    ui.root_device()
    assert ui.adb("install", "-r", args.apk).strip().endswith("Success")
    hierarchy = LiveHierarchy()
    fixture = caller.CallerFixture()
    try:
        hierarchy.prepare()
        ui.tree = hierarchy.tree
        fixture.prepare()
        default_targets = select_icon("GradientIcon", "Градиент")
        chooser = show_chooser()
        ui.snapshot("share-default", expected_package=chooser, required_text="NoteLS")
        ui.adb("shell", "input", "keyevent", "BACK")

        selected_targets = select_icon("PaperIcon", "Лист с галочкой")
        assert show_chooser() == chooser
        ui.snapshot("share-paper-selected", expected_package=chooser, required_text="NoteLS")
        root = ui.wait_for_root(chooser, lambda root: ui.match_path(root, "NoteLS"), description="NoteLS share action")
        tap_path(ui.match_path(root, "NoteLS"))
        ui.wait_for_control(TITLE)
        ui.snapshot("shared-note", expected_package=ui.PACKAGE, required_text=BODY)

        table_indicator("table-empty", False)
        ui.tap_when_ready("Таблица")
        ui.tap_when_ready("Добавить")
        ui.tap_when_ready("Закрыть таблицу")
        table_indicator("table-created", True)
        ui.tap_when_ready("Назад")
        ui.wait_for_control("Новая заметка")
        ui.tap_when_ready(TITLE)
        table_indicator("table-reopened", True)
        ui.tap_when_ready("Таблица")
        ui.tap_when_ready("Таблица 3 × 3 · 1")
        ui.tap_when_ready("Ещё")
        ui.tap_when_ready("Удалить таблицу")
        ui.tap_when_ready("Удалить")
        table_indicator("table-removed", False)
        result = {
            "status": "success",
            "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()),
            "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
            "chooser_package": chooser,
            "default_targets": default_targets,
            "selected_targets": selected_targets,
            "share_opened_new_note": True,
            "table_indicator": [False, True, True, False],
        }
        (ui.OUT / "result.json").write_text(json.dumps(result, indent=2) + "\n")
    finally:
        if fixture.temporary:
            fixture.temporary.cleanup()
        if hierarchy.temporary:
            hierarchy.temporary.cleanup()


if __name__ == "__main__":
    try:
        main()
    except Exception:
        try:
            ui.snapshot("failure")
        except Exception:
            pass
        raise
