"""Capture the shipped Android workspace in a Windows-sized viewport."""

import argparse
import hashlib
import json
from pathlib import Path
import tempfile

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import set_screen, start_notes
from release_subtasks_probe import replace_database
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_workspace_probe import new_id, STAGES

BOOK = "Работа"
OBJECT = "Школа · Юбилейная, 3"
TASKS = ("Реестр", "Аксонометрия", "Акт")
BODIES = ("Проверить комплект документов", "Подготовить листы на согласование", "Согласован с подрядчиком")


def seed(folder):
    connection, remote, target = running.copy_database(folder)
    assert connection.execute("PRAGMA user_version").fetchone() == (23,)
    assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == ("a240c4cfba7417958f7cb407ee917e15",)
    notebook_id = running.insert(connection, "notebooks", {"syncId": new_id(), "name": BOOK})
    replica_id = new_id()
    object_id = new_id()
    revision = {"counter": 1, "replicaId": replica_id}
    columns = {}
    for index, name in enumerate(STAGES):
        key = new_id()
        columns[key] = {"id": key, "name": name, "position": index, "revision": revision,
                        "templateColumnId": new_id()}
        if index in (0, 3, 4):
            columns[key]["role"] = {0: "QUEUE", 3: "SIGNED", 4: "HANDOVER"}[index]
    column_ids = list(columns)
    placements = {}
    for index, (title, body) in enumerate(zip(TASKS, BODIES)):
        note = new_id()
        running.insert(connection, "notes", {"syncId": note, "notebookId": notebook_id,
                    "title": title, "content": body, "isTask": 1, "taskColor": "violet", "updatedAt": index + 10})
        running.insert(connection, "notebook_object_assignments", {"noteSyncId": note, "notebookId": notebook_id,
                    "objectId": object_id, "revisionCounter": 1, "revisionReplicaId": replica_id})
        placements[note] = {"noteId": note, "columnId": column_ids[0 if index < 2 else 1],
                            "position": index * 1024, "revision": revision}
    board = {"version": 3, "workflow": True, "board": {"columns": columns, "placements": placements}}
    running.insert(connection, "notebook_object_modes", {"notebookId": notebook_id,
                "enabled": 1, "revisionCounter": 1, "revisionReplicaId": replica_id})
    running.insert(connection, "notebook_objects", {"id": object_id, "notebookId": notebook_id,
                "name": OBJECT, "deleted": 0, "boardPayload": json.dumps(board, ensure_ascii=False),
                "revisionCounter": 1, "revisionReplicaId": replica_id})
    replace_database(connection, target, remote)


def capture(dark):
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    ui.adb("shell", "cmd", "uimode", "night", "yes" if dark else "no")
    start_notes()
    mode = "dark" if dark else "light"
    ui.snapshot(f"{mode}-home", expected_package=ui.PACKAGE, required_text="Заметки")
    ui.tap_when_ready("Меню")
    ui.snapshot(f"{mode}-drawer", expected_package=ui.PACKAGE, required_text="Блокноты")
    ui.tap_when_ready(BOOK)
    ui.snapshot(f"{mode}-objects", expected_package=ui.PACKAGE, required_text=OBJECT)
    ui.tap_when_ready(OBJECT)
    ui.wait_for_control(TASKS[0])
    ui.wait_for_control(TASKS[2])
    ui.snapshot(f"{mode}-board", expected_package=ui.PACKAGE, required_text=TASKS[1])
    ui.tap_when_ready("Действия с доской")
    ui.snapshot(f"{mode}-board-menu", expected_package=ui.PACKAGE, required_text="Шаблоны")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    ui.OUT = args.output.resolve()
    ui.OUT.mkdir(exist_ok=True, parents=True)
    ui.root_device()
    ui.adb("install", "-g", str(args.apk))
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    try:
        set_screen(1000, 704, 160)
        start_notes()
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        with tempfile.TemporaryDirectory(prefix="notels-visual-reference-") as temp:
            seed(Path(temp))
        capture(False)
        capture(True)
        result = {"status": "pass", "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
                  "display": ui.adb("shell", "wm", "size").strip(), "screenshots": len(list(ui.OUT.glob("*.png")))}
        (ui.OUT / "result.json").write_text(json.dumps(result, indent=2) + "\n")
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
