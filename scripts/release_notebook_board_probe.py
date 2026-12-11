"""Verify the notebook board, editor and pointer input on a disposable Android emulator."""

import argparse
import hashlib
import json
import re
import shutil
import time
import uuid
from pathlib import Path
import xml.etree.ElementTree as ET

from drawing_input_probe import DrawingInput
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


WORK = "Школа · Юбилейная, 3"
SECOND = "Объект · Цветной"
ACTIVE = "В работе"
SIGNING = "На подписи"
TASK = "Board task for timers"
NOTE = "Board note for editing"
BODY = "Original note body"
SECOND_NOTE = "Second notebook card"
CREATED = "Created from board"
PROTECTED = "PROTECTED_BOARD_FIXTURE"
PHONE = (540, 1000, 200)


def new_id():
    return str(uuid.uuid4())


def click(node):
    left, top, right, bottom = ui.bounds(node)
    ui.adb("shell", "input", "tap", (left + right) // 2, (top + bottom) // 2)


def center(root, label):
    left, top, right, bottom = ui.bounds(ui.match_path(root, label)[-1])
    return (left + right) // 2, (top + bottom) // 2


def menu_from_card(label):
    root = ui.wait_for_control(label)
    path = ui.match_path(root, label)
    for ancestor in reversed(path):
        choices = [node for node in ancestor.iter() if node.get("content-desc") == "Действия с карточкой" and ui.bounds(node)]
        if len(choices) == 1:
            click(choices[0])
            return
    raise AssertionError("Card action menu missing: " + label)


def column_control(label, action):
    root = ui.wait_for_control(label)
    path = ui.match_path(root, label)
    title_box = ui.bounds(path[-1])
    row_y = (title_box[1] + title_box[3]) // 2
    choices = [node for node in root.iter() if node.get("content-desc") == action
               and (box := ui.bounds(node)) and box[0] >= title_box[2] and box[1] <= row_y < box[3]]
    assert choices, f"Column action {action} missing: {label}"
    click(min(choices, key=lambda node: ui.bounds(node)[0]))


def column_grip(root, label):
    title_box = ui.bounds(ui.match_path(root, label)[-1])
    row_y = (title_box[1] + title_box[3]) // 2
    grips = [box for node in root.iter() if node.get("content-desc") == "Перетащить колонку"
             and (box := ui.bounds(node)) and box[2] <= title_box[0] and box[1] <= row_y < box[3]]
    assert grips, f"Column grip missing: {label}"
    left, top, right, bottom = max(grips, key=lambda box: box[2])
    return (left + right) // 2, (top + bottom) // 2


def set_screen(width, height, density):
    ui.adb("shell", "wm", "size", f"{width}x{height}")
    ui.adb("shell", "wm", "density", density)
    time.sleep(.8)


def verify_task_footer(root, display_dump):
    width, height, _ = PHONE
    frames = re.findall(r"\btype=navigationBars frame=\[0,(\d+)\]\[(\d+),(\d+)\][^\n]*\bvisible=true\b", display_dump)
    navigation_tops = [top for top, right, bottom in (map(int, frame) for frame in frames)
                       if right == width and top < bottom == height]
    assert navigation_tops, "Visible bottom navigation inset missing from the window manager"
    navigation_top = min(navigation_tops)
    footer = {}
    for label in ("Открыть задачу", "Готово"):
        path = ui.match_path(root, label)
        button = next((node for node in reversed(path or ()) if node.get("clickable") == "true"), None)
        box = ui.bounds(button) if button is not None else None
        assert box and box[3] <= navigation_top, (label, box, navigation_top)
        footer[label] = box
    return {"navigation_top": navigation_top, "footer_bounds": footer}


def start_notes():
    launch = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", launch), launch

    def notes_ready(root):
        package = root.get("root-package")
        if package == "android" and ui.match_path(root, "Pixel Launcher isn't responding"):
            close = ui.match_path(root, "Close app")
            if close and ui.bounds(close[-1]):
                ET.ElementTree(root).write(ui.OUT / "emulator-launcher-anr.xml", encoding="utf-8")
                click(close[-1])
        return package == ui.PACKAGE and ui.match_path(root, "Доска") is not None

    ui.wait_for_root(None, notes_ready, description="live NoteLS board entry")


def enter_board():
    ui.tap_when_ready("Доска")
    ui.tap_when_ready("Выбрать блокнот")
    ui.wait_for_control(WORK)
    ui.snapshot("01-picker-phone", expected_package=ui.PACKAGE, required_text=WORK)
    ui.tap_when_ready(WORK)
    ui.wait_for_control(TASK)


def verify_placement(card, column):
    return ui.wait_for_root(ui.PACKAGE, lambda root: (
        ui.match_path(root, card) and ui.match_path(root, column)
        and abs(center(root, card)[0] - center(root, column)[0]) < 116
    ), description=card + " appears in " + column)


def run(apk, schema, output):
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    ui.adb("install", "-r", apk)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    input_helper = DrawingInput()
    input_helper.prepare()
    ui.tree = input_helper.tree
    set_screen(*PHONE)
    start_notes()
    ui.tap_when_ready("Действия со списком")
    ui.tap_when_ready("Настройки")
    ui.tap_when_ready("Внешний вид")
    ui.tap_when_ready("Тёмная")
    ui.wait_pref("theme_mode", "DARK")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "fixture-db"
    conn, remote, target = running.copy_database(fixture)
    profile = json.loads(schema.read_text())["database"]
    assert conn.execute("PRAGMA user_version").fetchone() == (profile["version"],)
    assert conn.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (profile["identityHash"],)
    work = running.insert(conn, "notebooks", {"syncId": new_id(), "name": WORK})
    second = running.insert(conn, "notebooks", {"syncId": new_id(), "name": SECOND})
    note = new_id()
    task = new_id()
    running.insert(conn, "notes", {"syncId": task, "notebookId": work, "title": TASK, "isTask": 1,
                                   "taskDueAt": int(time.time() * 1000) + 86_400_000})
    running.insert(conn, "notes", {"syncId": note, "notebookId": work, "title": NOTE, "content": BODY})
    running.insert(conn, "notes", {"syncId": new_id(), "notebookId": second, "title": SECOND_NOTE})
    running.insert(conn, "notes", {"syncId": new_id(), "notebookId": work, "title": PROTECTED, "isProtected": 1})
    column_ids = {name: new_id() for name in (ACTIVE, SIGNING)}
    replica = new_id()
    columns = {id: {"id": id, "name": name, "position": index, "revision": {"counter": index + 1,
        "replicaId": replica}, "deleted": False} for index, (name, id) in enumerate(column_ids.items())}
    running.insert(conn, "object_boards", {"notebookId": work, "payload": json.dumps({"version": 1,
        "board": {"columns": columns, "placements": {}}}, ensure_ascii=False)})
    replace_database(conn, target, remote)
    shutil.rmtree(fixture)

    start_notes()
    enter_board()
    ui.snapshot("01-board-phone", expected_package=ui.PACKAGE, required_text=TASK)
    assert ui.match_path(ui.wait_for_control(TASK), PROTECTED) is None
    menu_from_card(TASK)
    ui.wait_for_control("Дублировать")
    ui.snapshot("02-card-actions-phone", expected_package=ui.PACKAGE, required_text="Дублировать")
    ui.tap_when_ready("Запустить секундомер")
    menu_from_card(TASK)
    ui.tap_when_ready("Таймер")
    ui.tap_when_ready("1 час")

    ui.tap_when_ready(NOTE)
    ui.wait_for_control("Дополнительные инструменты")
    ui.snapshot("03-editor-phone", expected_package=ui.PACKAGE)
    ui.tap_when_ready("Дополнительные инструменты")
    ui.wait_for_control("Добавить рисунок")
    ui.snapshot("03-editor-tools-phone", expected_package=ui.PACKAGE)
    ui.tap_when_ready("Цвет заметки")
    ui.tap_when_ready("Обычные цвета")
    ui.wait_for_control("Мятный")
    ui.snapshot("05-note-color-phone", expected_package=ui.PACKAGE)
    ui.tap_when_ready("Мятный")
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, "Мятный") is None
                     and ui.match_path(root, "Закрыть карточку"), description="note palette closed after selection")
    ui.tap_when_ready("Цвет заметки")
    ui.wait_for_control("Мятный")
    assert ui.selected("Мятный"), "The chosen note color must be selected before the card is closed"
    ui.snapshot("05-note-color-selected-phone", expected_package=ui.PACKAGE)
    ui.adb("shell", "input", "keyevent", "BACK")
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, "Мятный") is None
                     and ui.match_path(root, "Закрыть карточку"), description="note palette dismissed")
    ui.tap_when_ready("Закрыть карточку")
    ui.wait_for_control(NOTE)
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, "Закрыть карточку") is None
                     and ui.match_path(root, TASK), description="close card returns to the same board")
    ui.tap_when_ready(TASK)
    ui.wait_for_control("Открыть задачу")
    ui.snapshot("03-task-panel-phone", expected_package=ui.PACKAGE, required_text="Открыть задачу")
    task_footer_geometry = None
    if api >= 35:
        task_footer_geometry = verify_task_footer(ET.parse(output / "03-task-panel-phone.xml").getroot(),
                                                 ui.adb("shell", "dumpsys", "window", "displays"))
    ui.adb("shell", "input", "keyevent", "BACK")
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, "Открыть задачу") is None
                     and ui.match_path(root, TASK), description="system Back closes just the task panel")
    ui.tap_when_ready(TASK)
    ui.tap_when_ready("Открыть задачу")
    ui.wait_for_control("Цвет задачи")
    ui.snapshot("03-task-editor-phone", expected_package=ui.PACKAGE, required_text=TASK)
    ui.adb("shell", "input", "keyevent", "BACK")
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, "Закрыть карточку") is None
                     and ui.match_path(root, TASK), description="system Back closes just the card")

    set_screen(1500, 1050, 160)
    root = ui.wait_for_control(SIGNING)
    ui.tap_when_ready(TASK)
    ui.tap_when_ready("Открыть задачу")
    ui.wait_for_control("Дополнительные инструменты")
    ui.snapshot("03-task-editor-wide", expected_package=ui.PACKAGE, required_text=TASK)
    ui.tap_when_ready("Дополнительные инструменты")
    ui.wait_for_control("Добавить рисунок")
    ui.snapshot("03-task-tools-wide", expected_package=ui.PACKAGE, required_text=TASK)
    ui.tap_when_ready("Закрыть карточку")
    root = ui.wait_for_control(SIGNING)
    x, y = center(root, TASK)
    to_x, _ = center(root, ACTIVE)
    finger = input_helper.drag("finger", (x, y, to_x, y), hold=700)
    verify_placement(TASK, ACTIVE)
    ui.snapshot("01-board-wide", expected_package=ui.PACKAGE, required_text="Выполненные")

    root = ui.wait_for_control(TASK)
    x, y = center(root, TASK)
    to_x, _ = center(root, SIGNING)
    mouse = input_helper.drag("mouse", (x, y, to_x, y))
    verify_placement(TASK, SIGNING)
    column_control(SIGNING, "Действия с колонкой")
    ui.tap_when_ready("Цвет колонки")
    ui.wait_for_control("Розовый")
    ui.snapshot("04-column-color-wide", expected_package=ui.PACKAGE, required_text="Цвет колонки")
    ui.tap_when_ready("Розовый")
    menu_from_card(TASK)
    ui.tap_when_ready("Дублировать")
    ui.wait_for_root(ui.PACKAGE, lambda root: sum(n.get("text") == TASK for n in root.iter()) == 2,
                     description="the duplicate appears in the source column")

    column_control(ACTIVE, "Добавить")
    ui.tap_when_ready("Новая заметка")
    root = ui.wait_for_control("Закрыть карточку")
    fields = [node for node in root.iter() if node.get("class") == "android.widget.EditText" and ui.bounds(node)]
    assert fields, "The new card must contain editable fields"
    click(min(fields, key=lambda node: ui.bounds(node)[1]))
    ui.adb("shell", "input", "text", CREATED.replace(" ", "%s"))
    ui.wait_for_control(CREATED)
    ui.tap_when_ready("Закрыть карточку")
    verify_placement(CREATED, ACTIVE)

    ui.tap_when_ready(WORK)
    ui.tap_when_ready("Сравнить блокноты")
    root = ui.wait_for_control(SECOND)
    second_path = ui.match_path(root, SECOND)
    checkbox = next((node for node in second_path[-2].iter() if node.get("checkable") == "true"), None)
    assert checkbox is not None, "Missing checkbox beside second notebook"
    click(checkbox)
    ui.tap_when_ready("Сравнить")
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, SECOND_NOTE) and ui.match_path(root, ACTIVE),
                     description="both notebook boards appear side by side")
    ui.snapshot("01-compare-wide", expected_package=ui.PACKAGE, required_text=SECOND_NOTE)
    ui.tap_when_ready("Закрыть сравнение")
    root = ui.wait_for_control(TASK)
    duplicates = sorted((node for node in root.iter() if node.get("text") == TASK and ui.bounds(node)),
                        key=lambda node: ui.bounds(node)[1])
    assert len(duplicates) == 2, "Both source and copied task must be visible"
    second_y = sum(ui.bounds(duplicates[-1])[1::2]) // 2
    same_row = [node for node in root.iter() if node.get("checkable") == "true"
                and (box := ui.bounds(node)) and box[1] <= second_y < box[3]]
    assert len(same_row) == 1, "Missing checkbox beside copied task"
    click(same_row[0])
    ui.wait_for_root(ui.PACKAGE, lambda root: any(node.get("text") == TASK and ui.bounds(node)
        and abs((ui.bounds(node)[0] + ui.bounds(node)[2]) // 2 - center(root, "Выполненные")[0]) < 116
        for node in root.iter() if ui.match_path(root, "Выполненные")),
        description="completed copy appears in the completed column")
    ui.snapshot("01-completed-wide", expected_package=ui.PACKAGE, required_text="Выполненные")
    root = ui.wait_for_control(ACTIVE)
    x, y = column_grip(root, ACTIVE)
    to_x, _ = center(root, SIGNING)
    assert x < to_x
    column_drag = input_helper.drag("finger", (x, y, to_x, y))
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, ACTIVE) and ui.match_path(root, SIGNING)
                     and center(root, SIGNING)[0] < center(root, ACTIVE)[0], description="column moved after grip release")
    verify_placement(CREATED, ACTIVE)
    column_control(ACTIVE, "Действия с колонкой")
    ui.tap_when_ready("Удалить колонку")
    ui.wait_for_control("Куда переместить карточки")
    ui.snapshot("06-column-delete-wide", expected_package=ui.PACKAGE, required_text="Куда переместить карточки")
    ui.tap_when_ready(SIGNING)
    ui.tap_when_ready("Удалить")
    verify_placement(CREATED, SIGNING)
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, ACTIVE) is None
                     and ui.match_path(root, SIGNING), description="only the selected column was removed")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    conn, _, _ = running.copy_database(fixture)
    persisted = json.loads(conn.execute("SELECT payload FROM object_boards WHERE notebookId=?", (work,)).fetchone()[0])
    assert persisted["board"]["columns"][column_ids[SIGNING]]["color"] == "pink"
    assert persisted["board"]["placements"][task]["columnId"] == column_ids[SIGNING]
    edited = conn.execute("SELECT noteColor,content FROM notes WHERE syncId=?", (note,)).fetchone()
    assert edited == ("mint", BODY), edited
    created = conn.execute("SELECT syncId, notebookId FROM notes WHERE title=? AND isTask=0", (CREATED,)).fetchone()
    assert persisted["board"]["columns"][column_ids[ACTIVE]]["deleted"]
    assert created and created[1] == work and persisted["board"]["placements"][created[0]]["columnId"] == column_ids[SIGNING]
    timers = conn.execute("SELECT taskTimerStartedAt, taskCountdownEndAt, isCompleted FROM notes WHERE title=? ORDER BY id",
                          (TASK,)).fetchall()
    assert len(timers) == 2 and all(timers[0][:2]) and timers[0][2] == 0 and timers[1] == (None, None, 1), timers
    conn.close()
    shutil.rmtree(fixture)
    return {
        "status": "success", "api": api, "apk_sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "main_and_notebook_board": True, "separate_card_and_column_colors": True, "protected_card_hidden": True,
        "same_notebook_after_editor": True, "system_back_closes_card": True, "compact_task_panel": True,
        "task_footer_geometry": task_footer_geometry,
        "both_task_clocks_survive_moves": True,
        "duplicate_clocks_inactive": True, "real_completed_column": True, "wide_comparison": True,
        "create_in_selected_column": True,
        "finger": finger, "mouse": mouse, "column_drag": column_drag, "deleted_column_preserves_notes": True,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--schema-json", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        report = run(args.apk, args.schema_json, args.output)
        (args.output / "notebook-board-result.json").write_text(json.dumps(report, indent=2) + "\n")
    except Exception:
        try:
            ui.snapshot("failure")
        except Exception:
            pass
        raise
    finally:
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
