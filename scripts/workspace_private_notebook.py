"""Audit notebook-level protection of objects on the tested debug APK."""

import argparse
import hashlib
import json
import shutil
from pathlib import Path

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import click, set_screen, start_notes
import release_running_task_probe as running
import release_settings_gc_probe as ui
import release_workspace_probe as workspace
from release_subtasks_probe import replace_database

# Test-only data in a disposable emulator.
FIXTURE_PASSWORD = "notelsAuditKey41"
PRIVATE_RECIPIENT = "FixtureProtectedRecipient"


def present(root, label):
    path = ui.match_path(root, label)
    return bool(path and ui.bounds(path[-1]))


def enter_password(label):
    path = ui.match_path(ui.wait_for_control(label), label)
    field = next((node for node in reversed(path) if node.get("class") == "android.widget.EditText"), path[-1])
    click(field)
    ui.adb("shell", "input", "text", FIXTURE_PASSWORD)


def pass_dialog(setup=False):
    enter_password("Пароль")
    if setup:
        enter_password("Повторите пароль")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready("Сохранить" if setup else "Подтвердить")


def seed_fact(fixture, scope, queue):
    connection, remote, destination = running.copy_database(fixture)
    raw, replica = connection.execute(
        "SELECT boardPayload,revisionReplicaId FROM notebook_objects WHERE id=?", (scope,)
    ).fetchone()
    document = json.loads(raw)
    identity = connection.execute("SELECT syncId FROM notes WHERE title=?", (workspace.TASKS[-1],)).fetchone()[0]
    document["board"]["facts"] = {
        f"{identity}/{queue}": {"noteId": identity, "columnId": queue, "dateEpochDay": 20_797,
                               "recipient": PRIVATE_RECIPIENT, "comment": "Synthetic private text",
                               "revision": {"counter": 2, "replicaId": replica}}
    }
    connection.execute("UPDATE notebook_objects SET boardPayload=? WHERE id=?", (json.dumps(document), scope))
    replace_database(connection, destination, remote)
    shutil.rmtree(fixture)


def lock_from_drawer():
    ui.tap_when_ready("Меню")
    ui.tap_when_ready("Действия с блокнотом")
    ui.tap_when_ready("Заблокировать")


def tap_notebook_in_drawer():
    def find(root, ancestors=()):
        for node in root:
            path=(*ancestors,node)
            if node.get("text")==workspace.NOTEBOOK:
                clickable=next((it for it in reversed(path) if it.get("clickable")=="true" and ui.bounds(it)),None)
                if clickable is not None:
                    return clickable
            found=find(node,path)
            if found is not None:
                return found
        return None

    root=ui.wait_for_root(ui.PACKAGE, lambda root: find(root) is not None,
                          description="clickable Work notebook inside the drawer")
    click(find(root))


def open_with_password():
    tap_notebook_in_drawer()
    ui.wait_for_control(f"Открыть «{workspace.NOTEBOOK}»")
    pass_dialog()
    ui.wait_for_control(workspace.OBJECT)


def run(apk, schema, output):
    ui.OUT = output
    ui.root_device()
    ui.adb("install", "-r", apk)
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    helper = DrawingInput()
    helper.prepare()
    ui.tree = helper.tree
    set_screen(540, 1000, 200)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    fixture = output / "fixture"
    object_id, _, queue = workspace.seed(schema, fixture)
    seed_fact(fixture, object_id, queue)

    start_notes()
    ui.tap_when_ready("Меню")
    ui.tap_when_ready("Действия с блокнотом")
    ui.tap_when_ready("Защитить паролем")
    pass_dialog(setup=True)
    tap_notebook_in_drawer()
    ui.wait_for_control(workspace.OBJECT)
    lock_from_drawer()
    ui.snapshot("00-protected-notebook-locked", ui.PACKAGE, required_text=workspace.NOTEBOOK)
    open_with_password()
    ui.snapshot("01-protected-object-index", ui.PACKAGE, required_text=workspace.OBJECT)
    ui.tap_when_ready(workspace.OBJECT)
    ui.tap_when_ready("Действия с доской")
    ui.tap_when_ready("Аналитика")
    ui.tap_when_ready("Внести данные")
    ui.snapshot("02-authorized-fact", ui.PACKAGE, required_text=PRIVATE_RECIPIENT)
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    start_notes()
    root = ui.wait_for_control("Доска")
    assert not present(root, workspace.OBJECT) and not present(root, PRIVATE_RECIPIENT)
    assert not any(present(root, task) for task in workspace.TASKS)
    ui.tap_when_ready("Меню")
    tap_notebook_in_drawer()
    root = ui.wait_for_control(f"Открыть «{workspace.NOTEBOOK}»")
    assert not present(root, workspace.OBJECT) and not present(root, PRIVATE_RECIPIENT)
    ui.snapshot("03-auth-required-after-restart", ui.PACKAGE, required_text=f"Открыть «{workspace.NOTEBOOK}»")
    pass_dialog()
    ui.wait_for_control(workspace.OBJECT)
    return {
        "status": "pass", "apk_sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "manual_lock_password_recovers_objects": True, "cold_restart_requires_password": True,
        "closed_scope_did_not_show_object_title_task_titles_or_analytics": True,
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
