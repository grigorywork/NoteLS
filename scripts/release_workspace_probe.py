"""Verify the objects board and its workflow on a disposable Android emulator."""

import argparse
import hashlib
import json
import shutil
import uuid
from pathlib import Path

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import center, menu_from_card, set_screen, start_notes
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


NOTEBOOK = "Work fixtures"
OBJECT = "School fixtures"
TASKS = ["Fixture act", "Fixture register", "Fixture drawings"]
STAGES = ["В очереди", "В работе", "На подписи", "Подписано", "Сдано"]


def new_id():
    return str(uuid.uuid4())


def seed(schema, folder):
    profile = json.loads(schema.read_text())["database"]
    connection, remote, target = running.copy_database(folder)
    assert connection.execute("PRAGMA user_version").fetchone() == (profile["version"],)
    assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (profile["identityHash"],)
    book = running.insert(connection, "notebooks", {"syncId": new_id(), "name": NOTEBOOK})
    replica = new_id()
    revision = {"counter": 1, "replicaId": replica}
    running.insert(connection, "notebook_object_modes", {
        "notebookId": book, "enabled": 1, "revisionCounter": 1, "revisionReplicaId": replica
    })
    object_id = new_id()
    queue = new_id()
    members = [new_id() for _ in TASKS]
    placements = {note: {"noteId": note, "columnId": queue, "position": index * 1024, "revision": revision}
                  for index, note in enumerate(members)}
    board = {"version": 3, "workflow": True, "board": {
        "columns": {queue: {"id": queue, "name": STAGES[0], "position": 0, "revision": revision, "role": "QUEUE"}},
        "placements": placements,
    }}
    running.insert(connection, "notebook_objects", {
        "id": object_id, "notebookId": book, "name": OBJECT, "deleted": 0,
        "boardPayload": json.dumps(board, ensure_ascii=False), "revisionCounter": 1, "revisionReplicaId": replica
    })
    for note, title in zip(members, TASKS):
        insert_task(connection, book, object_id, replica, note, title)
    for index in range(24):
        other = new_id()
        running.insert(connection, "notebook_objects", {
            "id": other, "notebookId": book, "name": f"Warehouse {index + 1:02d}", "deleted": 0,
            "revisionCounter": 1, "revisionReplicaId": replica,
        })
        for task in range(12):
            insert_task(connection, book, other, replica, new_id(), f"Warehouse {index + 1} task {task + 1}")
    replace_database(connection, target, remote)
    shutil.rmtree(folder)
    return object_id, set(members), queue


def insert_task(connection, book, object_id, replica, note, title):
    running.insert(connection, "notes", {"syncId": note, "notebookId": book, "title": title, "isTask": 1})
    running.insert(connection, "notebook_object_assignments", {
        "noteSyncId": note, "notebookId": book, "objectId": object_id, "revisionCounter": 1,
        "revisionReplicaId": replica,
    })


def order(labels):
    ui.wait_for_root(ui.PACKAGE, lambda root: (
        all(ui.match_path(root, key) is not None for key in labels)
        and [center(root, key)[1] for key in labels] == sorted(center(root, key)[1] for key in labels)
    ), description="visible work queue in expected order")


def run(apk, schema, output):
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    ui.adb("install", "-r", apk)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    set_screen(400, 1000, 200)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "workspace-fixture"
    object_id, members, original_queue = seed(schema, fixture)
    start_notes()
    ui.tap_when_ready("Меню")
    ui.tap_when_ready(NOTEBOOK)
    ui.wait_for_control(OBJECT)
    ui.snapshot("01-objects", expected_package=ui.PACKAGE, required_text=OBJECT)
    overview_pss = ui.pss_kib()
    ui.tap_when_ready(OBJECT)
    order(TASKS)

    ui.tap_when_ready("Действия с доской")
    ui.snapshot("02-board-menu", expected_package=ui.PACKAGE, required_text="Шаблоны")
    ui.tap_when_ready("Шаблоны")
    ui.tap_when_ready("Применить к доске")
    order(TASKS)
    board_pss = ui.pss_kib()

    menu_from_card(TASKS[2])
    ui.tap_when_ready("В начало очереди")
    order([TASKS[2], TASKS[0], TASKS[1]])
    ui.snapshot("03-reordered-queue", expected_package=ui.PACKAGE, required_text="Порядок очереди изменён")
    ui.tap_when_ready("Отменить")
    order(TASKS)

    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Аналитика")
    ui.snapshot("04-analytics", expected_package=ui.PACKAGE, required_text="Сейчас на этапах")
    ui.tap_when_ready("Внести данные")
    ui.snapshot("05-manual-analytics", expected_package=ui.PACKAGE, required_text="Получатель")
    ui.tap_when_ready("Дата")
    ui.snapshot("06-narrow-date", expected_package=ui.PACKAGE, required_text="Год")
    for field, value in (("Число", "10"), ("Месяц", "12"), ("Год", "2026")):
        ui.tap_when_ready(field)
        ui.adb("shell", "input", "text", value)
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready("Выбрать")
    ui.tap_when_ready("Получатель")
    ui.adb("shell", "input", "text", "FixtureRecipient")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready("Сохранить")
    ui.wait_for_control("Сейчас на этапах")
    ui.snapshot("07-saved-analytics", expected_package=ui.PACKAGE, required_text="FixtureRecipient")

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    connection, _, _ = running.copy_database(fixture)
    with connection:
        payload = connection.execute("SELECT boardPayload FROM notebook_objects WHERE id=?", (object_id,)).fetchone()[0]
        persisted = json.loads(payload)["board"]
        active = sorted((column for column in persisted["columns"].values() if not column.get("deleted")),
                        key=lambda column: (column["position"], column["id"]))
        assert [column["name"] for column in active] == STAGES
        assert active[0]["id"] == original_queue
        assert set(persisted["placements"]) == members
        assert not persisted.get("facts")
        details = [json.loads(value) for value, in connection.execute(
            "SELECT payload FROM board_stage_facts WHERE boardId = ?", (object_id,)
        )]
        assert len(details) == 1 and details[0]["recipient"] == "FixtureRecipient"
        assert details[0]["columnId"] == original_queue and details[0]["dateEpochDay"] == 20797
    connection.close()
    shutil.rmtree(fixture)
    return {
        "status": "pass", "api": api, "apk_sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "preserved_queue_and_cards": True, "undo": True, "stored_manual_analytics": True,
        "saved_details_visible": True, "narrow_date_entry": True,
        "fixture": {"objects": 25, "tasks": 291}, "pss": {"objects_overview": overview_pss, "open_board": board_pss},
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--schema-json", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        result = run(args.apk, args.schema_json, args.output)
        (args.output / "workspace-result.json").write_text(json.dumps(result, indent=2) + "\n")
    finally:
        shutil.rmtree(args.output / "workspace-fixture", ignore_errors=True)
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
