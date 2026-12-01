"""Inspect manual analytics at 320 dp and increased app and Android font sizes."""

import argparse
import datetime
import hashlib
import json
import shutil
from pathlib import Path

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import click, set_screen, start_notes
from release_upgrade_probe import enter_text
import release_running_task_probe as running
import release_settings_gc_probe as ui
import release_workspace_probe as workspace


HANDOVER = "Сдано"
RECIPIENT = "FixtureSupervisor"
COMMENT = "SignedCopyDelivered"


def matches(root, expected):
    return any(node.get("text") == expected and ui.bounds(node) for node in root.iter())


def choose_day(output):
    ui.tap_when_ready("Дата сдачи")
    ui.wait_for_control("Выбрать")
    ui.snapshot("06-date-picker", ui.PACKAGE, required_text="Выбрать")
    root = ui.wait_for_control("Выбрать")
    path = next((
        ui.match_path(root, str(day))
        for day in range(10, 21)
        if matches(root, str(day))
    ), None)
    if path is None:
        raise AssertionError("No accessible date choice in the rendered calendar")
    target = next((node for node in reversed(path) if ui.bounds(node) and node.get("clickable") == "true"), None)
    assert target is not None, "Date has no clickable ancestor"
    date_value = int(path[-1].get("text"))
    assert 10 <= date_value <= 20
    click(target)
    ui.tap_when_ready("Выбрать")
    return date_value


def run(apk, schema, output):
    ui.OUT = output
    ui.root_device()
    ui.adb("install", "-r", apk)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    input_helper = DrawingInput()
    input_helper.prepare()
    ui.tree = input_helper.tree
    set_screen(480, 1080, 240)
    ui.adb("shell", "settings", "put", "system", "font_scale", "1.25")
    start_notes()
    ui.open_settings()
    ui.tap_when_ready("Тёмная")
    ui.wait_pref("theme_mode", "DARK")
    ui.tap_when_ready("Крупный")
    ui.wait_pref("font_scale", "1.15")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "fixture"
    object_id, _, _ = workspace.seed(schema, fixture)

    start_notes()
    ui.tap_when_ready("Меню")
    ui.snapshot("01-drawer-large-font", ui.PACKAGE, required_text="Просроченные")
    ui.tap_when_ready(workspace.NOTEBOOK)
    ui.tap_when_ready(workspace.OBJECT)
    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Шаблоны")
    ui.snapshot("02-templates-large-font", ui.PACKAGE, required_text="Документы")
    ui.tap_when_ready("Применить к доске")
    ui.wait_for_control(workspace.STAGES[0])
    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Аналитика")
    ui.snapshot("03-original-analytics", ui.PACKAGE, required_text="Сейчас на этапах")
    ui.tap_when_ready("Внести данные")
    ui.tap_when_ready(workspace.STAGES[0])
    ui.tap_when_ready(HANDOVER)
    ui.snapshot("04-handover-large-font", ui.PACKAGE, required_text="Кому передали")

    enter_text("Кому передали", RECIPIENT)
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    enter_text("Комментарий", COMMENT)
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.snapshot("05-entered-details-large-font", ui.PACKAGE, required_text=COMMENT)
    selected_day = choose_day(output)
    ui.tap_when_ready("Сохранить")
    ui.wait_for_control("Сейчас на этапах")
    ui.snapshot("07-analytics-after-saving", ui.PACKAGE, required_text="Сейчас на этапах")
    totals_window = ui.wait_for_control("Сейчас на этапах")
    details_discoverable = matches(totals_window, RECIPIENT) and matches(totals_window, COMMENT)

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    connection, _, _ = running.copy_database(fixture)
    try:
        payload = connection.execute("SELECT boardPayload FROM notebook_objects WHERE id=?", (object_id,)).fetchone()[0]
        board = json.loads(payload)["board"]
        fact, = board["facts"].values()
    finally:
        connection.close()
        shutil.rmtree(fixture)
    assert board["columns"][fact["columnId"]]["name"] == HANDOVER
    assert fact["recipient"] == RECIPIENT and fact["comment"] == COMMENT
    actual_date = datetime.date(1970, 1, 1) + datetime.timedelta(days=fact["dateEpochDay"])
    assert actual_date.day == selected_day
    return {
        "status": "pass",
        "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()),
        "apk_sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "screen_dp": 320, "system_font_scale": 1.25, "app_font_scale": 1.15,
        "manual_handover_persisted": True,
        "date": actual_date.isoformat(),
        "stored_details_visible_on_analytics_summary": details_discoverable,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--schema-json", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        result = run(args.apk, args.schema_json, args.output)
        (args.output / "result.json").write_text(json.dumps(result, indent=2) + "\n")
    finally:
        shutil.rmtree(args.output / "fixture", ignore_errors=True)
        ui.adb("shell", "settings", "put", "system", "font_scale", "1.0")
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
