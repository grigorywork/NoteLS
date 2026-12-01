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


def seed(schema, folder, extra_objects=24):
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
    for index in range(extra_objects):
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


def matching_control(root, card, action):
    path = ui.match_path(root, card)
    assert path is not None, card
    for ancestor in reversed(path):
        candidates = [node for node in ancestor.iter() if node.get("content-desc") == action and ui.bounds(node)]
        if len(candidates) == 1:
            return candidates[0]
    raise AssertionError(f"Missing unambiguous {action} on {card}")


def enter_fixture_text(label, value):
    def wait_for_text(expected):
        def exact_focused_text(root):
            fields = [node for node in root.iter() if node.get("class") == "android.widget.EditText"
                      and node.get("focused") == "true" and ui.bounds(node)]
            return len(fields) == 1 and fields[0].get("text") == expected

        ui.wait_for_root(ui.PACKAGE, exact_focused_text, description=f"{label} with text {expected!r}")

    ui.tap_when_ready(label)
    wait_for_text("")
    # Read each acknowledged key before injecting the next one into the focused field.
    for index, character in enumerate(value, start=1):
        ui.adb("shell", "input", "text", character)
        wait_for_text(value[:index])


def measure_large_workspace(schema, output, hierarchy):
    set_screen(540, 1000, 200)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "workspace-fixture"
    object_id, members, queue_id = seed(schema, fixture, extra_objects=249)
    open_object_index()
    overview = ui.pss_kib()
    ui.snapshot("08-large-workspace", expected_package=ui.PACKAGE, required_text="Все задачи блокнота")
    ui.tap_when_ready(OBJECT)
    order(TASKS)
    board = ui.pss_kib()
    ui.snapshot("09-board-in-large-workspace", expected_package=ui.PACKAGE, required_text=TASKS[0])
    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Аналитика")
    ui.tap_when_ready("Внести данные")
    ui.tap_when_ready("Дата")
    ui.snapshot("10-wide-localized-calendar", expected_package=ui.PACKAGE, required_text="Выберите дату")
    ui.wait_for_control("Перейти в режим ввода текста")

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    open_object_index()
    ui.tap_when_ready("Все задачи блокнота")
    moving_task = "Warehouse 249 task 12"
    root = ui.wait_for_control(moving_task)
    all_tasks_pss = ui.pss_kib()
    action = matching_control(root, moving_task, "Переместить в объект")
    left, top, right, bottom = ui.bounds(action)
    ui.adb("shell", "input", "tap", (left + right) // 2, (top + bottom) // 2)
    ui.tap_when_ready("Поиск объектов")
    ui.adb("shell", "input", "text", "warehouse%s125")
    ui.snapshot("11-search-object-destination", expected_package=ui.PACKAGE, required_text="Warehouse 125")
    ui.tap_when_ready("Warehouse 125")
    ui.wait_for_control(moving_task)

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    connection, remote, target = running.copy_database(fixture)
    try:
        assert connection.execute("SELECT COUNT(*) FROM notebook_objects").fetchone() == (250,)
        assert connection.execute("SELECT COUNT(*) FROM notes").fetchone() == (2991,)
        moved = connection.execute(
            """SELECT o.name FROM notebooks b JOIN notes n ON n.notebookId = b.id
               JOIN notebook_object_assignments a ON a.noteSyncId = n.syncId AND a.notebookId = b.id
               JOIN notebook_objects o ON o.id = a.objectId AND o.notebookId = b.id
               WHERE n.title = ?""", (moving_task,)
        ).fetchone()
        assert moved == ("Warehouse 125",), moved
        notebook_id, raw, replica = connection.execute(
            "SELECT notebookId, boardPayload, revisionReplicaId FROM notebook_objects WHERE id = ?", (object_id,)
        ).fetchone()
        payload = json.loads(raw)
        placements = payload["board"]["placements"]
        first_id = connection.execute("SELECT syncId FROM notes WHERE title = ?", (TASKS[0],)).fetchone()[0]
        assert first_id in members and placements[first_id]["position"] == 0
        for index in range(3, 55):
            note = new_id()
            insert_task(connection, notebook_id, object_id, replica, note, f"Queue task {index + 1:02d}")
            placements[note] = {
                "noteId": note, "columnId": queue_id, "position": index * 1024,
                "revision": {"counter": 1, "replicaId": replica},
            }
        connection.execute("UPDATE notebook_objects SET boardPayload = ? WHERE id = ?",
                           (json.dumps(payload, ensure_ascii=False), object_id))
        replace_database(connection, target, remote)
    finally:
        connection.close()
        shutil.rmtree(fixture)

    # Real pointer release after the dragged row has left the viewport.
    open_object_index()
    ui.tap_when_ready(OBJECT)
    order(TASKS)
    root = ui.wait_for_control(TASKS[0])
    path = ui.match_path(root, TASKS[0])
    handle = matching_control(root, TASKS[0], "Место в очереди")
    left, top, right, bottom = ui.bounds(handle)
    x, y = (left + right) // 2, (top + bottom) // 2
    vertical = next(ui.bounds(node) for node in reversed(path)
                    if node.get("scrollable") == "true" and ui.bounds(node) and
                    ui.bounds(node)[2] - ui.bounds(node)[0] < 440 and ui.bounds(node)[3] - ui.bounds(node)[1] > 300)
    edge_y = vertical[3] - 14
    visible_tail = max((index for index in range(4, 56) if ui.match_path(root, f"Queue task {index:02d}")), default=3)
    hierarchy.drag("finger", (x, y, x, edge_y), linger=1450)
    ui.wait_for_control("Порядок очереди изменён")
    ui.snapshot("12-long-queue-drop", expected_package=ui.PACKAGE, required_text="Порядок очереди изменён")

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    connection, _, _ = running.copy_database(fixture)
    try:
        raw = connection.execute("SELECT boardPayload FROM notebook_objects WHERE id = ?", (object_id,)).fetchone()[0]
        positions = json.loads(raw)["board"]["placements"]
        position = positions[first_id]["position"]
        predecessors = sum(other["position"] < position for other in positions.values())
        assert len(positions) == 55 and predecessors >= visible_tail, (predecessors, visible_tail)
    finally:
        connection.close()
        shutil.rmtree(fixture)
    return {
        "objects": 250, "tasks": 2991, "open_board_tasks": 3, "russian_wide_calendar": True,
        "pss": {"objects_overview": overview, "open_board": board, "all_tasks": all_tasks_pss},
        "assignment_by_search": True,
        "long_queue": {"tasks": 55, "initial_visible_tail": visible_tail, "persisted_predecessors": predecessors},
    }


def open_object_index():
    start_notes()
    ui.tap_when_ready("Меню")
    ui.tap_when_ready(NOTEBOOK)
    ui.wait_for_control(OBJECT)


def run(apk, schema, output, stress=False):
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
    open_object_index()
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
        enter_fixture_text(field, value)
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready("Выбрать")
    enter_fixture_text("Получатель", "FixtureRecipient")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    enter_fixture_text("Комментарий", "FixtureComment")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready("Сохранить")
    ui.wait_for_control("Сейчас на этапах")
    ui.snapshot("07-saved-analytics", expected_package=ui.PACKAGE, required_text="FixtureRecipient")
    ui.wait_for_control("FixtureComment")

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
        assert details[0]["comment"] == "FixtureComment"
    connection.close()
    shutil.rmtree(fixture)
    heavy = measure_large_workspace(schema, output, hierarchy) if stress else None
    return {
        "status": "pass", "api": api, "large_fixture": heavy, "apk_sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "preserved_queue_and_cards": True, "undo": True, "stored_manual_analytics": True,
        "saved_details_visible": True, "narrow_date_entry": True,
        "fixture": {"objects": 25, "tasks": 291}, "pss": {"objects_overview": overview_pss, "open_board": board_pss},
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--schema-json", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--stress", action="store_true")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        result = run(args.apk, args.schema_json, args.output, args.stress)
        (args.output / "workspace-result.json").write_text(json.dumps(result, indent=2) + "\n")
    finally:
        shutil.rmtree(args.output / "workspace-fixture", ignore_errors=True)
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
