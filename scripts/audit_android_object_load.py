"""Exercise the published Android APK with a large, isolated Room library."""

import argparse
import hashlib
import json
from pathlib import Path
import tempfile
import time

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import set_screen, start_notes
from release_subtasks_probe import replace_database
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_workspace_probe import new_id, STAGES

BOOK = "Аудит объектов"
OBJECTS = ("Аудит А", "Аудит Б")
FIRST_TITLES = ("Задача А 0000", "Задача Б 0000")


def seed(folder):
    db, remote, target = running.copy_database(folder)
    assert db.execute("PRAGMA user_version").fetchone() == (23,)
    assert db.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (
        "a240c4cfba7417958f7cb407ee917e15",
    )
    notebook = running.insert(db, "notebooks", {"syncId": new_id(), "name": BOOK})
    replica = new_id()
    revision = {"counter": 1, "replicaId": replica}
    counts = [800, 360] + [10] * 228
    running.insert(db, "notebook_object_modes", {"notebookId": notebook, "enabled": 1,
        "revisionCounter": 1, "revisionReplicaId": replica})
    task_count = fact_count = 0

    for index, count in enumerate(counts):
        owner = new_id()
        name = OBJECTS[index] if index < 2 else f"Склад {index:03d}"
        columns = {}
        for stage, label in enumerate(STAGES):
            key = new_id()
            columns[key] = {"id": key, "name": label, "position": stage, "revision": revision,
                "templateColumnId": new_id()}
            if stage == 0:
                columns[key]["role"] = "QUEUE"
        stages = tuple(columns)
        placements = {}
        for task in range(count):
            note = new_id()
            lane = stages[task % len(stages)]
            prefix = ("Задача А", "Задача Б")[index] if index < 2 else f"Склад {index:03d}"
            title = f"{prefix} {task:04d}"
            running.insert(db, "notes", {"syncId": note, "notebookId": notebook, "title": title,
                "content": "Проверка работы с несколькими объектами", "isTask": 1,
                "taskColor": "violet", "updatedAt": 5_000_000 - task_count})
            running.insert(db, "notebook_object_assignments", {"noteSyncId": note, "notebookId": notebook,
                "objectId": owner, "revisionCounter": 1, "revisionReplicaId": replica})
            placements[note] = {"noteId": note, "columnId": lane, "position": task * 1024, "revision": revision}
            if index < 2:
                for column in stages:
                    fact = {"noteId": note, "columnId": column, "dateEpochDay": 20000,
                        "recipient": "Тестовый получатель", "comment": "Проверочный этап", "revision": revision}
                    running.insert(db, "board_stage_facts", {"notebookId": notebook, "boardId": owner,
                        "noteSyncId": note, "columnId": column, "payload": json.dumps(fact, ensure_ascii=False)})
                    fact_count += 1
            task_count += 1
        board = {"version": 3, "workflow": True, "board": {"columns": columns, "placements": placements}}
        running.insert(db, "notebook_objects", {"id": owner, "notebookId": notebook, "name": name,
            "deleted": 0, "boardPayload": json.dumps(board, ensure_ascii=False),
            "revisionCounter": 1, "revisionReplicaId": replica})
    replace_database(db, target, remote)
    return task_count, fact_count, len(counts)


def measure(index, cycle):
    started = time.monotonic()
    ui.tap_when_ready(OBJECTS[index])
    ui.tap_when_ready("Доска")
    ui.wait_for_control(FIRST_TITLES[index])
    board_seconds = time.monotonic() - started

    started = time.monotonic()
    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Аналитика")
    ui.wait_for_control("Сейчас на этапах")
    analytics_seconds = time.monotonic() - started
    if cycle == 0:
        ui.snapshot(f"analytics-object-{index}", expected_package=ui.PACKAGE, required_text="Сейчас на этапах")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.wait_for_control(FIRST_TITLES[index])

    started = time.monotonic()
    ui.tap_when_ready("Список")
    ui.wait_for_control(FIRST_TITLES[index])
    list_seconds = time.monotonic() - started
    if cycle == 0:
        ui.snapshot(f"list-object-{index}", expected_package=ui.PACKAGE, required_text=FIRST_TITLES[index])
    ui.tap_when_ready("Объекты")
    ui.wait_for_control(OBJECTS[index])
    return {"cycle": cycle, "object": index, "board_seconds": board_seconds,
        "analytics_seconds": analytics_seconds, "list_seconds": list_seconds, "pss_kib": ui.pss_kib()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--cycles", type=int, default=10)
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
        with tempfile.TemporaryDirectory(prefix="notels-objects-") as temp:
            tasks, facts, objects = seed(Path(temp))
        start_notes()
        ui.tap_when_ready("Меню")
        ui.tap_when_ready(BOOK)
        ui.wait_for_control(OBJECTS[0])
        ui.snapshot("objects-large-library", expected_package=ui.PACKAGE, required_text=OBJECTS[0])
        with (ui.OUT / "samples.jsonl").open("w") as log:
            for cycle in range(args.cycles):
                for index in range(len(OBJECTS)):
                    sample = measure(index, cycle)
                    log.write(json.dumps(sample) + "\n")
                    log.flush()
                    print(json.dumps(sample), flush=True)
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        with tempfile.TemporaryDirectory(prefix="notels-objects-check-") as temp:
            db, _, _ = running.copy_database(Path(temp))
            try:
                assert db.execute("SELECT count(*) FROM notes WHERE isTask=1").fetchone() == (tasks,)
                assert db.execute("SELECT count(*) FROM notebook_objects").fetchone() == (objects,)
                assert db.execute("SELECT count(*) FROM board_stage_facts").fetchone() == (facts,)
                assert db.execute("PRAGMA quick_check").fetchone() == ("ok",)
            finally:
                db.close()
        result = {"status": "pass", "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
            "api": ui.adb("shell", "getprop", "ro.build.version.sdk").strip(), "objects": objects,
            "tasks": tasks, "facts": facts, "cycles": args.cycles, "scope": "Native GUI including ADB lookup time"}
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
