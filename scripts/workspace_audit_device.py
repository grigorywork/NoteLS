"""Reproduce the NoteLS navigation and queue observations on the stage APK."""

import argparse
import hashlib
import json
import shutil
import uuid
from pathlib import Path

import drawing_input_probe as drawing
import live_hierarchy_probe as live
import release_running_task_probe as running
import release_settings_gc_probe as ui
import release_workspace_probe as workspace
from release_notebook_board_probe import center, set_screen, start_notes
from release_subtasks_probe import replace_database

LEGACY = "Legacy board fixtures"
QUEUE_FIRST = "Fixture act"
QUEUE_SECOND = "Fixture register"
QUEUE_THIRD = "Fixture drawings"


class EdgeDrag(drawing.DrawingInput):
    def prepare(self):
        original = drawing.JAVA
        directive = "if(index<10)SystemClock.sleep(index == 0 ? 16 + hold : 16);"
        assert original.count(directive) == 1
        drawing.JAVA = original.replace(directive, """if(index<10)SystemClock.sleep(index == 0 ? 16 + hold :
            index == 9 ? 16 + Integer.parseInt(arguments.getString("linger", "0")) : 16);""").replace(
            "coords.x=x1+(x2-x1)*index/10f; coords.y=y1+(y2-y1)*index/10f;",
            """float fraction = arguments.getString("linger") == null ? index/10f : Math.min(index, 9)/9f;
                coords.x=x1+(x2-x1)*fraction; coords.y=y1+(y2-y1)*fraction;"""
        )
        try:
            super().prepare()
        finally:
            drawing.JAVA = original

    def linger(self, box):
        nonce = uuid.uuid4().hex
        args = ['-e', 'nonce', nonce, '-e', 'operation', 'stroke', '-e', 'tool', 'finger',
                '-e', 'ending', 'up', '-e', 'linger', '1450']
        for name, value in zip(('x1', 'y1', 'x2', 'y2'), box):
            args.extend(('-e', name, str(value)))
        result = ui.adb('shell', 'am', 'instrument', '-w', *args, live.PACKAGE + '/.ProbeInstrumentation')
        assert 'INSTRUMENTATION_CODE: -1' in result and 'status=success' in result and 'nonce=' + nonce in result, result


def selection(label, content):
    path = ui.match_path(ui.wait_for_control(label), label)
    for ancestor in reversed(path):
        targets = [node for node in ancestor.iter() if node.get("content-desc") == content and ui.bounds(node)]
        if len(targets) == 1:
            left, top, right, bottom = ui.bounds(targets[0])
            return (left + right) // 2, (top + bottom) // 2
    raise AssertionError(f"{label} lacks an isolated {content}")


def queue_rank(root, label):
    path = ui.match_path(root, label)
    if path is None:
        return None
    for ancestor in reversed(path):
        handles = [node for node in ancestor.iter() if node.get("content-desc") == "Место в очереди"]
        labels = [node.get("text") for node in ancestor.iter() if node.get("text", "").isdecimal()]
        if len(handles) == 1 and len(labels) == 1:
            return int(labels[0])
    return None


def queue_scroll_edge(root, label):
    path = ui.match_path(root, label)
    for ancestor in reversed(path):
        if ancestor.get("scrollable") == "true" and ui.bounds(ancestor):
            left, top, right, bottom = ui.bounds(ancestor)
            assert bottom - top > 300 and right - left < 440, "Expected the vertical queue viewport"
            return bottom - 14
    raise AssertionError("Queue list bounds are missing")


def has_control(root, label):
    path = ui.match_path(root, label)
    return bool(path and ui.bounds(path[-1]))


def open_work_via_drawer():
    ui.tap_when_ready("Меню")
    ui.adb("shell", "input", "swipe", 203, 680, 203, 420, 320)
    ui.tap_when_ready(workspace.NOTEBOOK)


def current_board(fixture, object_id):
    connection, _, _ = running.copy_database(fixture)
    try:
        raw = connection.execute("SELECT boardPayload FROM notebook_objects WHERE id=?", (object_id,)).fetchone()[0]
        return json.loads(raw)["board"]
    finally:
        connection.close()
        shutil.rmtree(fixture)


def extend_queue(fixture, object_id, queue):
    connection, remote, destination = running.copy_database(fixture)
    owner, raw, replica = connection.execute(
        "SELECT notebookId,boardPayload,revisionReplicaId FROM notebook_objects WHERE id=?", (object_id,)
    ).fetchone()
    document = json.loads(raw)
    tasks = document["board"]["placements"]
    for index in range(3, 55):
        note = workspace.new_id()
        name = f"Queue task {index + 1:02d}"
        workspace.insert_task(connection, owner, object_id, replica, note, name)
        tasks[note] = {
            "noteId": note, "columnId": queue, "position": index * 1024,
            "revision": {"counter": 1, "replicaId": replica},
        }
    legacy = running.insert(connection, "notebooks", {"syncId": workspace.new_id(), "name": LEGACY})
    running.insert(connection, "notes", {"syncId": workspace.new_id(), "notebookId": legacy, "title": "Legacy fixture note"})
    first_id = connection.execute("SELECT syncId FROM notes WHERE title=?", (QUEUE_FIRST,)).fetchone()[0]
    connection.execute("UPDATE notebook_objects SET boardPayload=? WHERE id=?", (json.dumps(document), object_id))
    replace_database(connection, destination, remote)
    shutil.rmtree(fixture)
    return first_id


def run(apk, schema, output):
    ui.OUT = output
    ui.root_device()
    ui.adb("install", "-r", apk)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    input_helper = EdgeDrag()
    input_helper.prepare()
    ui.tree = input_helper.tree
    set_screen(480, 960, 240)
    start_notes()
    ui.tap_when_ready("Действия со списком")
    ui.tap_when_ready("Настройки")
    ui.tap_when_ready("Внешний вид")
    ui.tap_when_ready("Тёмная")
    ui.wait_pref("theme_mode", "DARK")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "fixture"
    object_id, _, queue = workspace.seed(schema, fixture)
    first_id = extend_queue(fixture, object_id, queue)

    start_notes()
    ui.tap_when_ready("Меню")
    ui.snapshot("01-compact-drawer-dark-320dp", ui.PACKAGE, required_text="Невыполненные")
    ui.tap_when_ready("Разделы заметок")
    ui.snapshot("02-compact-sections-dark-320dp", ui.PACKAGE, required_text="Избранное")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready(workspace.NOTEBOOK)
    root = ui.wait_for_control(workspace.OBJECT)
    all_tasks_visible = has_control(root, "Все задачи блокнота")
    ui.snapshot("03-object-index-dark-320dp", ui.PACKAGE, required_text=workspace.OBJECT)

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    start_notes()
    ui.tap_when_ready("Доска")
    ui.tap_when_ready("Выбрать блокнот")
    ui.tap_when_ready(LEGACY)
    ui.wait_for_control("Legacy fixture note")
    open_work_via_drawer()
    ui.snapshot("04-work-selected-from-legacy-board", ui.PACKAGE)
    root = ui.wait_for_root(
        ui.PACKAGE,
        lambda root: has_control(root, workspace.OBJECT) or has_control(root, "Queue task 55"),
        description="selected object notebook settles from an open legacy board",
    )
    opens_objects_from_legacy = has_control(root, workspace.OBJECT)

    if not opens_objects_from_legacy:
        ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.snapshot("05-object-index-after-board", ui.PACKAGE, required_text=workspace.OBJECT)
    ui.tap_when_ready(workspace.OBJECT)
    initial = [QUEUE_FIRST, QUEUE_SECOND, QUEUE_THIRD]
    workspace.order(initial)
    root = ui.wait_for_control(QUEUE_THIRD)
    first_center = selection(QUEUE_FIRST, "Место в очереди")
    third_center = center(root, QUEUE_THIRD)
    short_drag_path = (*first_center, first_center[0], third_center[1] + 28)
    ui.snapshot("06-direct-handle-before-drag-dark-320dp", ui.PACKAGE, required_text=QUEUE_FIRST)
    input_helper.drag("finger", short_drag_path)
    root = ui.wait_for_control(workspace.STAGES[0])
    ui.snapshot("07-direct-handle-after-drag-dark-320dp", ui.PACKAGE, required_text=workspace.STAGES[0])
    after_short_order = sorted((key for key in initial if has_control(root, key)), key=lambda key: center(root, key)[1])
    short_rank = queue_rank(root, QUEUE_FIRST)
    short_snackbar = has_control(root, "Порядок очереди изменён")
    if short_snackbar:
        ui.tap_when_ready("Отменить")
    elif not has_control(root, QUEUE_FIRST):
        ui.adb("shell", "input", "swipe", 180, 400, 180, 850, 300)
    workspace.order(initial)

    first_center = selection(QUEUE_FIRST, "Место в очереди")
    initial_root = ui.wait_for_control(QUEUE_FIRST)
    oldest_visible_tail = max((queue_rank(initial_root, f"Queue task {position:02d}") or 0)
                              for position in range(4, 56))
    edge_y = queue_scroll_edge(initial_root, QUEUE_FIRST)
    # Keep the down pointer inside the measured scroll viewport near its lower edge.
    input_helper.linger((*first_center, first_center[0], edge_y))
    root = ui.wait_for_root(ui.PACKAGE, lambda root: has_control(root, workspace.STAGES[0]), description="queue after edge drag")
    ui.snapshot("08-direct-handle-edge-drop-dark-320dp", ui.PACKAGE, required_text=workspace.STAGES[0])
    after_edge_snackbar = has_control(root, "Порядок очереди изменён")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    board = current_board(fixture, object_id)
    placement = board["placements"][first_id]
    return {
        "apk_sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "all_tasks_visible_at_top": all_tasks_visible,
        "opens_objects_from_legacy_board": opens_objects_from_legacy,
        "direct_handle_coordinates": short_drag_path,
        "direct_handle_first_to_third": short_rank == 3,
        "direct_handle_visible_rank": short_rank,
        "direct_handle_visible_order": after_short_order,
        "direct_handle_snackbar": short_snackbar,
        "edge_drop_completed": after_edge_snackbar,
        "edge_drag_y": edge_y,
        "initial_queue_last_visible": oldest_visible_tail,
        "dragged_card_persistent_position": placement["position"],
        "edge_drop_card_predecessors": sum(
            other["position"] < placement["position"] for other in board["placements"].values()),
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--schema-json", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    options = parser.parse_args()
    options.output.mkdir(parents=True, exist_ok=True)
    try:
        result = run(options.apk, options.schema_json, options.output)
        (options.output / "result.json").write_text(json.dumps(result, indent=2) + "\n")
    finally:
        shutil.rmtree(options.output / "fixture", ignore_errors=True)
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
