"""Use the same disposable Android emulator to compare aggregation with and without task-only SQL."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import sqlite3
import tempfile
import time
import uuid

from live_hierarchy_probe import LiveHierarchy
from release_notebook_board_probe import set_screen, start_notes
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database
import release_workspace_probe as workspace

PLAIN = 18_000
TASKS = 291
EXPECTED_FIRST = "Warehouse 24 task 12"


def add_plain_notes(folder, object_id, seed_path):
    connection, remote, destination = running.copy_database(folder)
    try:
        owner = connection.execute("SELECT notebookId FROM notebook_objects WHERE id=?", (object_id,)).fetchone()[0]
        scope = uuid.UUID("88fa6748-130e-4c8f-bffc-08d0c7861f85")
        content = "Синтетическое содержимое для замера памяти. " * 85
        connection.executemany(
            """INSERT INTO notes (
                 syncId,title,content,isFavorite,isDeleted,createdAt,isTask,isCompleted,taskColor,
                 taskElapsedMillis,taskCountdownMillis,isProtected,updatedAt,dirty,notebookId
               ) VALUES (?,?,?,0,0,1,0,0,'blue',0,0,0,0,0,?)""",
            ((str(uuid.uuid5(scope, f"reference-{n}")), f"Reference note {n:05d}", content, owner)
             for n in range(PLAIN)),
        )
        assert connection.execute("SELECT isTask,count(*) FROM notes GROUP BY isTask").fetchall() == [(0, PLAIN), (1, TASKS)]
        connection.commit()
        connection.execute("PRAGMA wal_checkpoint(TRUNCATE)").fetchall()
        shutil.copyfile(destination, seed_path)
        replace_database(connection, destination, remote)
    finally:
        connection.close()
        shutil.rmtree(folder, ignore_errors=True)


def capture(apk, schema, output, label, expected_digest, seed_path):
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    assert digest == expected_digest
    ui.adb("install", apk)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "fixture"
    if seed_path.exists():
        initialized, remote, destination = running.copy_database(fixture)
        initialized.close()
        shutil.copyfile(seed_path, destination)
        replay = sqlite3.connect(destination)
        replace_database(replay, destination, remote)
        shutil.rmtree(fixture)
    else:
        object_id, _, _ = workspace.seed(schema, fixture)
        add_plain_notes(fixture, object_id, seed_path)
    workspace.open_object_index()
    index = ui.pss_kib()
    started = time.monotonic()
    ui.tap_when_ready("Все задачи блокнота")
    root = ui.wait_for_control(EXPECTED_FIRST)
    delay = round((time.monotonic() - started) * 1000)
    assert not any(node.get("text", "").startswith("Reference note") for node in root.iter())
    tasks = ui.pss_kib()
    ui.snapshot(label + "-all-tasks", expected_package=ui.PACKAGE, required_text=EXPECTED_FIRST)

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    connection, _, _ = running.copy_database(fixture)
    try:
        counts = connection.execute("SELECT isTask,count(*) FROM notes GROUP BY isTask").fetchall()
        assert counts == [(0, PLAIN), (1, TASKS)]
        assert connection.execute("SELECT COUNT(*) FROM notebook_objects").fetchone() == (25,)
    finally:
        connection.close()
        shutil.rmtree(fixture, ignore_errors=True)

    assert ui.adb("uninstall", ui.PACKAGE).strip().endswith("Success")
    return {"apk_sha256": digest, "objects_view_pss": index, "all_tasks_view_pss": tasks,
            "uiautomation_seconds_to_first_task": delay / 1000}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--before", type=Path, required=True)
    parser.add_argument("--after", type=Path, required=True)
    parser.add_argument("--before-sha256", required=True)
    parser.add_argument("--after-sha256", required=True)
    parser.add_argument("--schema-json", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    ui.OUT = args.output
    ui.root_device()
    assert ui.adb("shell", "pm", "list", "packages", ui.PACKAGE).strip() == "", "Only a fresh disposable emulator"
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    set_screen(540, 1000, 200)
    try:
        with tempfile.TemporaryDirectory(prefix="notels-pss-seed-") as directory:
            seed_path = Path(directory) / "fixture.sqlite"
            before = capture(args.before, args.schema_json, args.output, "before", args.before_sha256, seed_path)
            after = capture(args.after, args.schema_json, args.output, "after", args.after_sha256, seed_path)
            fixture_sha256 = hashlib.sha256(seed_path.read_bytes()).hexdigest()
        data = {
            "status": "pass", "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()),
            "plain_notes": PLAIN, "tasks": TASKS, "objects": 25, "fixture_sha256": fixture_sha256,
            "before": before, "after": after,
            "all_tasks_pss_difference_kib": after["all_tasks_view_pss"]["median_kib"] -
                                            before["all_tasks_view_pss"]["median_kib"],
        }
        (args.output / "result.json").write_text(json.dumps(data, indent=2) + "\n")
    finally:
        shutil.rmtree(args.output / "fixture", ignore_errors=True)
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
