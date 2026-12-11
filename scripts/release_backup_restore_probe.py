"""Use normal backup and restore controls with a disposable emulator library."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

from live_hierarchy_probe import LiveHierarchy
from release_fingerprint_probe import button, field_nodes, launch_main, new_note, tap_node, visible
import release_running_task_probe as running
import release_settings_gc_probe as ui


PASSWORD = "fixture-backup-2026"
BEFORE = "Before backup fixture"
AFTER = "After backup fixture"
APP_DATA = f"/data/user/0/{ui.PACKAGE}"
BACKUP_FILE = re.compile(r"notels-auto-[0-9]+-[0-9a-f-]{36}\.nlsbackup")


def preferences():
    path = f"{APP_DATA}/shared_prefs/settings.xml"
    raw = ui.adb("shell", f"if test -f {path}; then cat {path}; fi")
    return {node.get("name"): node.get("value", node.text) for node in ET.fromstring(raw)} if raw else {}


def backup_names():
    names = ui.adb("shell", f"if test -d {APP_DATA}/files/backups; then ls -1 {APP_DATA}/files/backups; fi")
    return [name for name in names.splitlines() if BACKUP_FILE.fullmatch(name)]


def tap_ready(label, scroll=False):
    if scroll:
        ui.find(label, scroll=True)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: button(root, label) is not None,
                            description=f"enabled backup control {label}")
    tap_node(button(root, label))


def enter_password(index):
    def target(root):
        fields = field_nodes(root, password=True)
        return fields[index] if len(fields) > index else None

    root = ui.wait_for_root(ui.PACKAGE, lambda root: target(root) is not None, description="password field")
    if index == 0:
        tap_node(target(root))
    else:
        ui.adb("shell", "input", "keyevent", "KEYCODE_TAB")
    try:
        ui.wait_for_root(ui.PACKAGE, lambda root: target(root) is not None and target(root).get("focused") == "true",
                         description=f"focused password field {index + 1}")
    except AssertionError:
        capture_password_dialog_failure()
        raise
    for character in PASSWORD:
        ui.adb("shell", "input", "text", character)


def finish_password_dialog(label, title):
    try:
        root = ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, title) and button(root, label) is not None,
                               description=f"enabled backup control {label}")
        if label == "Сохранить":
            (ui.OUT / "password-setup-action.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
        tap_node(button(root, label))
    except AssertionError:
        capture_password_dialog_failure()
        raise


def capture_password_dialog_failure():
    try:
        root = ui.wait_for_root(ui.PACKAGE, lambda root: True)
        for node in root.iter():
            if node.get("password") == "true":
                node.set("text", "")
        ET.ElementTree(root).write(ui.OUT / "password-dialog-failure.xml", encoding="utf-8")
        (ui.OUT / "password-dialog-failure.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
    except (AssertionError, subprocess.CalledProcessError):
        pass


def backup_settings():
    ui.tap_when_ready("Действия со списком")
    ui.tap_when_ready("Настройки")
    tap_ready("Резервное копирование", scroll=True)
    ui.find("Защита резервной копии", scroll=True)


def return_home():
    ui.tap_when_ready("Назад")
    ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, "Настройки") and not visible(root, "Защита резервной копии"),
                     description="collapsed backup settings")
    ui.tap_when_ready("Назад")
    ui.wait_for_control("Новая заметка")


def frequency_control(root):
    title = "Автоматические копии"
    rows = [node for node in root.iter("node") if node.get("clickable") == "true" and node.get("enabled") == "true"
            and ui.bounds(node)
            and any(title in node.get(attr, "").splitlines() for attr in ("text", "content-desc"))]
    assert len(rows) <= 1, "Backup frequency row is ambiguous"
    return rows[0] if rows else button(root, title)


def capture_settings_state(stem, root=None, screenshot=False):
    try:
        if root is None:
            root = ui.wait_for_root(ui.PACKAGE, lambda root: True, description="backup settings diagnostics")
        safe = ET.fromstring(ET.tostring(root))
        may_show_password = any(node.get("password") == "true" for node in safe.iter("node"))
        for node in safe.iter("node"):
            for attr in ("text", "content-desc"):
                value = node.get(attr, "")
                if node.get("password") == "true":
                    node.set(attr, "")
                elif PASSWORD in value:
                    may_show_password = True
                    node.set(attr, value.replace(PASSWORD, "[redacted]"))
        ET.ElementTree(safe).write(ui.OUT / f"{stem}.xml", encoding="utf-8")
        if screenshot and not may_show_password:
            (ui.OUT / f"{stem}.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
    except (AssertionError, subprocess.CalledProcessError):
        # Evidence collection must never replace the failing assertion.
        pass


def set_frequency(label, value):
    stem = f"frequency-{value.lower()}"
    try:
        root, row = centered_settings_control(frequency_control, "Automatic backup frequency control")
        capture_settings_state(f"{stem}-anchor", root)
        tap_node(row)
        popup = ui.wait_for_root(ui.PACKAGE,
            lambda candidate: button(candidate, label) is not None and visible(candidate, "Раз в день"),
            description=f"open backup frequency popup with enabled {label}")
        capture_settings_state(f"{stem}-menu", popup)
        tap_node(button(popup, label))
        running.wait(lambda: preferences().get("backup_frequency") == value, f"persisted backup frequency {value}")
    except AssertionError:
        capture_settings_state(f"{stem}-failure", screenshot=True)
        raise


def centered_settings_control(find_row, description):
    width, height = [int(x) for x in re.findall(r"\d+", ui.adb("shell", "wm", "size"))][-2:]
    for attempt in range(9):
        root = ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, "Настройки") and not field_nodes(root, password=True),
                                description="backup controls outside the password dialog")
        row = find_row(root)
        direction = 1
        if row is not None:
            _, top, _, bottom = ui.bounds(row)
            center = (top + bottom) // 2
            if height * .22 <= center <= height * .78:
                return root, row
            if center < height * .22:
                direction = -1
        if attempt < 8:
            start, end = int(height * .72), int(height * .42)
            if direction < 0:
                start, end = end, start
            ui.adb("shell", "input", "swipe", width // 2, start, width // 2, end, 350)
    raise AssertionError(f"{description} is not visible")


def open_local_copies():
    label = "Копии на этом устройстве"
    try:
        root, row = centered_settings_control(lambda node: button(node, label), label)
        capture_settings_state("local-copies-anchor", root, screenshot=True)
        tap_node(row)
        dialog = ui.wait_for_root(ui.PACKAGE, lambda candidate: visible(candidate, "Копии на устройстве")
                                  and visible(candidate, "Зашифрованная копия"),
                                  description="local copies dialog with the encrypted archive")
        capture_settings_state("local-copies-dialog", dialog, screenshot=True)
    except AssertionError:
        capture_settings_state("local-copies-failure", screenshot=True)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    assert api in (28, 35), api
    assert ui.adb("install", "-r", args.apk).strip().endswith("Success")
    assert ui.adb("shell", "pm", "clear", ui.PACKAGE).strip() == "Success"
    discarded = f"{APP_DATA}/cache/snapshot-00000000-0000-0000-0000-000000000123"
    preserved = f"{APP_DATA}/cache/snapshot-unrelated-control"
    owner = ui.adb("shell", "stat", "-c", "%u:%g", APP_DATA).strip()
    assert re.fullmatch(r"[0-9]+:[0-9]+", owner), owner
    cache = f"{APP_DATA}/cache"
    ui.adb("shell", "mkdir", "-p", cache)
    ui.adb("shell", "chown", owner, cache)
    for directory in (discarded, preserved):
        fixture = directory + "/fixture"
        ui.adb("shell", "mkdir", directory)
        ui.adb("shell", "touch", fixture)
        ui.adb("shell", "chown", owner, directory, fixture)
        ui.adb("shell", "chmod", "700", directory)
        ui.adb("shell", "chmod", "600", fixture)
    ui.adb("shell", "restorecon", "-R", cache)
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    launch_main()
    ui.wait_for_control("Новая заметка")
    running.wait(lambda: "abandoned-absent" in ui.adb("shell", f"if test ! -e {discarded}; then echo abandoned-absent; fi"),
                 "abandoned staging was cleared on application launch")
    assert ui.adb("shell", f"test -f {preserved}/fixture && echo control-present").strip() == "control-present"

    backup_settings()
    tap_ready("Задать пароль копий", scroll=True)
    ui.wait_for_control("Пароль резервных копий")
    enter_password(0)
    enter_password(1)
    finish_password_dialog("Сохранить", "Пароль резервных копий")
    ui.wait_for_root(ui.PACKAGE, lambda root: button(root, "Изменить пароль копий") is not None,
                     description="backup password configured and controls enabled")
    set_frequency("После каждой заметки", "AFTER_NOTE")
    return_home()
    new_note(BEFORE)
    running.wait(lambda: len(backup_names()) == 1, "one automatic backup was created after the note")
    filename, = backup_names()
    assert ui.adb("exec-out", "head", "-c", "8", f"{APP_DATA}/files/backups/{filename}", binary=True) == b"NoteLSB1"

    backup_settings()
    set_frequency("Только вручную", "MANUAL")
    return_home()
    new_note(AFTER)
    assert preferences().get("auto_sync", "true") == "true" and backup_names() == [filename]
    backup_settings()
    open_local_copies()
    tap_ready("Восстановить")
    ui.wait_for_control("Открыть зашифрованную копию")
    enter_password(0)
    finish_password_dialog("Продолжить", "Открыть зашифрованную копию")
    ui.snapshot("restore-confirmation", expected_package=ui.PACKAGE, required_text="Восстановить резервную копию?")
    tap_ready("Восстановить")
    running.wait(lambda: preferences().get("auto_sync") == "false", "restore durably stopped automatic sync")
    ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, "Данные восстановлены. Автообмен приостановлен."),
                     description="successful backup restore")
    return_home()
    ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, BEFORE) and not visible(root, AFTER),
                     description="source note restored and post-backup note absent")
    ui.snapshot("restored-library", expected_package=ui.PACKAGE, required_text=BEFORE)
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    launch_main()
    ui.wait_for_control(BEFORE)
    assert preferences().get("auto_sync") == "false"
    (ui.OUT / "backup-restore-proof.json").write_text(json.dumps({
        "api": api, "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        "startup_staging_cleanup": True, "unrelated_cache_retained": True,
        "encrypted_automatic_backup": True, "synthetic_note_restored": True,
        "automatic_sync_off_on_disk_after_relaunch": True,
    }, indent=2) + "\n")


if __name__ == "__main__":
    main()
