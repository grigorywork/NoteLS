"""Rehearse Room 22 -> 23 from the exact published app on a throwaway emulator."""

import argparse
import hashlib
import json
import shutil
import sqlite3
import uuid
from pathlib import Path

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import set_screen, start_notes, verify_placement
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database
from release_upgrade_probe import inspect_apk, require_installed_code

TITLE = "Акт до обновления"
NOTEBOOK = "Миграция · рабочий блокнот"
CONTENT = "Проверка содержимого старой записи"
STAGE = "На подписи"
PUBLISHED = "d425abb0cb23bf59540c81874526d99583a3a4aba89768e65c1d6d5400ab66de"
DRAFT = "d30c4b37ac9eab4c418855e60850aa1fd117347ea62b1285ca07e034ecf5c265"


def id():
    return str(uuid.uuid4())


def expect_room(connection, version):
    schema = Path(f"app/schemas/com.notessync.app.data.local.AppDatabase/{version}.json")
    expected = json.loads(schema.read_text())["database"]
    assert connection.execute("PRAGMA user_version").fetchone() == (version,)
    assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (expected["identityHash"],)
    assert connection.execute("PRAGMA integrity_check").fetchone() == ("ok",)


def verify_legacy_board(output, prefix):
    start_notes()
    ui.tap_when_ready("Доска")
    ui.tap_when_ready("Выбрать блокнот")
    ui.tap_when_ready(NOTEBOOK)
    ui.wait_for_control("Без колонки")
    ui.adb("shell", "input", "swipe", 469, 640, 104, 640, 380)
    verify_placement(TITLE, STAGE)
    ui.snapshot(f"{prefix}-legacy-board", ui.PACKAGE, required_text=TITLE)


def run(baseline, candidate, output):
    ui.OUT = output
    ui.root_device()
    pin = Path(".github/signing-certificate.sha256").read_text().strip()
    previous, previous_digest = inspect_apk(baseline, 97, pin, PUBLISHED)
    candidate_digest = hashlib.sha256(candidate.read_bytes()).hexdigest()
    assert candidate_digest == DRAFT
    helper = DrawingInput()
    helper.prepare()
    ui.tree = helper.tree
    set_screen(540, 1000, 200)

    assert ui.adb("install", previous).strip().endswith("Success")
    require_installed_code(97)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    seeded = output / "seed"
    connection, remote, destination = running.copy_database(seeded)
    expect_room(connection, 22)
    owner_id = running.insert(connection, "notebooks", {"syncId": id(), "name": NOTEBOOK})
    note_id = id()
    local_id = running.insert(connection, "notes", {
        "syncId": note_id, "notebookId": owner_id, "title": TITLE, "content": CONTENT, "isTask": 1,
    })
    revision = {"counter": 1, "replicaId": id()}
    col = id()
    original_board = json.dumps({
        "version": 2, "columnColors": True, "board": {
            "columns": {col: {"id": col, "name": STAGE, "position": 0, "revision": revision, "color": "teal"}},
            "placements": {note_id: {"noteId": note_id, "columnId": col, "position": 0, "revision": revision}},
        },
    }, ensure_ascii=False, separators=(",", ":"))
    running.insert(connection, "object_boards", {"notebookId": owner_id, "payload": original_board})
    replace_database(connection, destination, remote)
    verify_legacy_board(output, "01-published")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    saved = output / "room22"
    previous_db, _, _ = running.copy_database(saved)
    expect_room(previous_db, 22)
    previous_db.close()
    assert ui.adb("uninstall", ui.PACKAGE).strip().endswith("Success")
    assert ui.adb("install", candidate).strip().endswith("Success")
    require_installed_code(98)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    disposable = output / "target"
    blank_db, candidate_remote, candidate_path = running.copy_database(disposable)
    blank_db.close()
    for wal in disposable.glob("notessync.db-*"):
        wal.unlink()
    shutil.copyfile(saved / "notessync.db", candidate_path)
    migrated = sqlite3.connect(candidate_path)
    replace_database(migrated, candidate_path, candidate_remote)
    verify_legacy_board(output, "02-candidate")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    final = output / "result-db"
    final_db, _, _ = running.copy_database(final)
    try:
        expect_room(final_db, 23)
        assert final_db.execute(
            "SELECT syncId,title,content,isTask,notebookId FROM notes WHERE id=?", (local_id,)
        ).fetchone() == (note_id, TITLE, CONTENT, 1, owner_id)
        assert final_db.execute(
            "SELECT payload FROM object_boards WHERE notebookId=?", (owner_id,)
        ).fetchone() == (original_board,)
        assert final_db.execute("SELECT COUNT(*) FROM notebook_object_modes").fetchone() == (0,)
    finally:
        final_db.close()
    return {
        "status": "pass", "original_published_apk_sha256": previous_digest, "debug_candidate_apk_sha256": candidate_digest,
        "room_versions": [22, 23], "legacy_board_bytes_preserved": True,
        "note_id_and_content_preserved": True, "object_mode_remains_opt_in": True, "android_update_installation": False,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        result = run(args.baseline, args.apk, args.output)
        (args.output / "result.json").write_text(json.dumps(result, indent=2) + "\n")
    finally:
        for folder in ("seed", "room22", "target", "result-db"):
            shutil.rmtree(args.output / folder, ignore_errors=True)
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
