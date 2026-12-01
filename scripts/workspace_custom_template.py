"""Use the custom template editor and map a populated column on the same APK."""

import argparse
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

TEMPLATE = "PipelineAudit"
FIRST = "ReviewAudit"
SECOND = "TransferAudit"


def closes_keyboard():
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")


def controls(root, *, text=None, description=None, kind=None):
    return [node for node in root.iter() if
            (text is None or node.get("text") == text) and
            (description is None or node.get("content-desc") == description) and
            (kind is None or node.get("class") == kind) and ui.bounds(node)]


def position(node):
    left, top, right, bottom = ui.bounds(node)
    return ((left + right) // 2, (top + bottom) // 2)


def button_with_label(root, label):
    def paths(node, ancestors=()):
        for item in node:
            lineage = (*ancestors, item)
            if item.get("text") == label:
                yield lineage
            yield from paths(item, lineage)

    for path in paths(root):
        for node in reversed(path):
            if node.get("clickable") == "true" and ui.bounds(node) and not controls(node, kind="android.widget.EditText"):
                return node
    raise AssertionError(f"Clickable button absent: {label}")


def fill_empty_column(value):
    root = ui.wait_for_root(ui.PACKAGE, lambda root: len(controls(root, kind="android.widget.EditText")) >= 2,
                            description="template edit fields")
    fields = controls(root, kind="android.widget.EditText")
    field = max(fields, key=lambda node: ui.bounds(node)[1])
    click(field)
    ui.adb("shell", "input", "text", value)
    ui.wait_for_control(value)
    closes_keyboard()


def run(apk, schema, output):
    ui.OUT = output
    ui.root_device()
    ui.adb("install", "-r", apk)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    helper = DrawingInput()
    helper.prepare()
    ui.tree = helper.tree
    set_screen(540, 1040, 200)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "fixture"
    object_id, members, original = workspace.seed(schema, fixture)

    start_notes()
    ui.tap_when_ready("Меню")
    ui.tap_when_ready(workspace.NOTEBOOK)
    ui.tap_when_ready(workspace.OBJECT)
    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Шаблоны")
    ui.tap_when_ready("Новый шаблон")
    enter_text("Название", TEMPLATE)
    closes_keyboard()
    fill_empty_column(FIRST)
    root = ui.wait_for_control("Сохранить шаблон")
    ui.snapshot("00-first-stage-editor", ui.PACKAGE, required_text=FIRST)
    click(button_with_label(root, "Колонка"))
    fill_empty_column(SECOND)
    root = ui.wait_for_root(
        ui.PACKAGE,
        lambda tree: len(controls(tree, text="Обычная колонка")) == 2,
        description="both stage-kind controls",
    )
    click(max(controls(root, text="Обычная колонка"), key=lambda node: position(node)[1]))
    ui.tap_when_ready("Сдача")
    ui.snapshot("01-template-two-stages", ui.PACKAGE, required_text="Сдача")
    root = ui.wait_for_root(
        ui.PACKAGE,
        lambda tree: len(controls(tree, description="Порядок колонок")) == 2,
        description="both template reorder handles",
    )
    top_handle, bottom_handle = sorted(controls(root, description="Порядок колонок"), key=lambda node: ui.bounds(node)[1])
    x, y = position(top_handle)
    end_y = position(bottom_handle)[1]
    helper.drag("finger", (x, y, x, end_y + 16), hold=675)
    ui.snapshot("02-template-existing-order", ui.PACKAGE, required_text=FIRST)
    ui.tap_when_ready("Сохранить шаблон")
    ui.snapshot("02-template-list-saved", ui.PACKAGE, required_text=TEMPLATE)
    tree = ui.wait_for_control(TEMPLATE)
    path = ui.match_path(tree, TEMPLATE)
    assert any(node.get("clickable") == "true" for node in path)
    click(path[-1])
    ui.tap_when_ready("Применить к доске")
    ui.snapshot("03-explicit-mapping", ui.PACKAGE, required_text="Перенос карточек")
    ui.tap_when_ready("Выбрать колонку")
    ui.tap_when_ready(SECOND)
    ui.tap_when_ready("Применить к доске")
    ui.wait_for_control(SECOND)
    ui.snapshot("04-board-after-mapping", ui.PACKAGE, required_text=SECOND)
    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Аналитика")
    ui.tap_when_ready("Внести данные")
    ui.wait_for_control("Дата сдачи")
    ui.snapshot("05-custom-handover-fields", ui.PACKAGE, required_text="Кому передали")

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    connection, _, _ = running.copy_database(fixture)
    try:
        board_raw = connection.execute("SELECT boardPayload FROM notebook_objects WHERE id=?", (object_id,)).fetchone()[0]
        template_raw = connection.execute("SELECT payload FROM board_templates").fetchone()[0]
    finally:
        connection.close()
        shutil.rmtree(fixture)
    board = json.loads(board_raw)["board"]
    template = json.loads(template_raw)
    stages = sorted((stage for stage in board["columns"].values() if not stage["deleted"]),
                    key=lambda stage: stage["position"])
    active = {stage["name"]: stage["id"] for stage in stages}
    assert set(active) == {FIRST, SECOND}
    assert set(board["placements"]) == members
    assert {row["columnId"] for row in board["placements"].values()} == {active[SECOND]}
    assert board["columns"][original]["deleted"] is True
    assert [stage["name"] for stage in template["columns"]] == [stage["name"] for stage in stages] == [SECOND, FIRST]
    assert template["columns"][0]["role"] == stages[0]["role"] == "HANDOVER"
    return {
        "status": "pass", "apk_sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "resulting_stage_order": [stage["name"] for stage in stages], "whole_template_row_selectable": True,
        "custom_handover_fields": True,
        "three_existing_cards_mapped_explicitly": True,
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
        ui.adb("shell", "wm", "size", "reset")
        ui.adb("shell", "wm", "density", "reset")


if __name__ == "__main__":
    main()
