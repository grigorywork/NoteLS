#!/usr/bin/env python3
"""Verify an in-place Android update using two permanently signed NoteLS APKs."""

import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import uuid
from zoneinfo import ZoneInfo

from corrective_release_binding import require_schema
from live_hierarchy_probe import LiveHierarchy
from release_inline_content_probe import assert_photo_bytes, displayed_photo, seed_photo
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database
from sign_apk import certificate_digest


TITLE = "UpgradeProbeNote"
BODY = "UpgradeProbeBody"
TABLE_TEXT = "LegacyTableCell"


def inspect_apk(folder, code, pin, expected_digest=None):
    apk, = folder.glob("*.apk")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    if expected_digest:
        assert digest == expected_digest, f"Unexpected SHA-256 for the verified code {code} APK"
    assert (folder / "SHA256SUMS").read_text().strip() == f"{digest}  {apk.name}"
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "35.0.0"
    signature = subprocess.check_output(
        [tools / "apksigner", "verify", "--verbose", "--print-certs", apk], text=True
    )
    assert certificate_digest(signature) == pin
    for scheme in (2, 3):
        assert re.search(rf"(?m)^Verified using v{scheme} scheme .*: true$", signature)
    badging = subprocess.check_output([tools / "aapt2", "dump", "badging", apk], text=True)
    assert f"package: name='{ui.PACKAGE}' versionCode='{code}'" in badging
    assert "application-debuggable" not in badging
    return apk, digest


def launch():
    status = ui.adb("shell", "am", "start", "-W", "-n", f"{ui.PACKAGE}/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status
    ui.wait_for_control("Новая заметка")


def enter_text(label, value):
    root = ui.wait_for_control(label)
    fields = [node for node in ui.match_path(root, label) if node.get("class") == "android.widget.EditText"]
    box = ui.bounds(fields[-1]) if fields else ui.bounds(ui.match_path(root, label)[-1])
    assert box, f"Missing bounds for {label}"
    x1, y1, x2, y2 = box
    ui.adb("shell", "input", "tap", (x1 + x2) // 2, (y1 + y2) // 2)
    ui.adb("shell", "input", "text", value)
    ui.wait_for_control(value)


def require_installed_code(code):
    package_info = ui.adb("shell", "dumpsys", "package", ui.PACKAGE)
    assert re.search(rf"(?m)^\s+versionCode={code}\b", package_info), (
        f"Android package manager did not report versionCode={code}"
    )


def create_existing_table(inline):
    ui.tap_when_ready(TITLE)
    ui.tap_when_ready("Таблица")
    ui.tap_when_ready("Добавить")
    enter_text("Строка 1, столбец 1", TABLE_TEXT)
    if not inline:
        ui.tap_when_ready("Закрыть таблицу")
    ui.tap_when_ready("Назад")
    ui.wait_for_control("Новая заметка")


def board_projection(connection, notebook, task):
    book = connection.execute(
        "SELECT id, syncId, name, isDeleted FROM notebooks WHERE id = ?", (notebook,)
    ).fetchone()
    note = connection.execute(
        "SELECT id, syncId, notebookId, title, content, isTask FROM notes WHERE id = ?", (task,)
    ).fetchone()
    payload = connection.execute(
        "SELECT payload FROM object_boards WHERE notebookId = ?", (notebook,)
    ).fetchone()
    assert book is not None and note is not None and payload is not None
    return book, note, payload[0]


def seed_ordinary_board(connection):
    notebook_sync, task_sync, column, replica = (str(uuid.uuid4()) for _ in range(4))
    notebook = running.insert(connection, "notebooks", {
        "syncId": notebook_sync, "name": "UpgradeFixtureNotebook", "createdAt": 1, "updatedAt": 1,
    })
    task = running.insert(connection, "notes", {
        "syncId": task_sync, "title": "UpgradeFixtureTask", "content": "Сохранённая задача № 17 🏫",
        "notebookId": notebook, "createdAt": 1, "updatedAt": 1, "isTask": 1,
    })
    revision = {"counter": 1, "replicaId": replica}
    payload = json.dumps({
        "version": 1,
        "board": {
            "columns": {column: {"id": column, "name": "На подписи", "position": 0, "revision": revision}},
            "placements": {task_sync: {
                "noteId": task_sync, "columnId": column, "position": 0, "revision": revision,
            }},
        },
    }, ensure_ascii=False)
    running.insert(connection, "object_boards", {"notebookId": notebook, "payload": payload})
    return notebook, task, board_projection(connection, notebook, task)


def seed_upgrade_board():
    with tempfile.TemporaryDirectory(prefix="notels-previous-room-") as directory:
        connection, remote, target = running.copy_database(Path(directory))
        with connection:
            require_schema(connection, 22)
            fixture = seed_ordinary_board(connection)
        replace_database(connection, target, remote)
        return fixture


def verify_upgraded_board(connection, fixture):
    notebook, task, before = fixture
    require_schema(connection, 23)
    assert board_projection(connection, notebook, task) == before
    for table in ("notebook_object_modes", "notebook_objects", "notebook_object_assignments"):
        assert connection.execute(f"SELECT COUNT(*) FROM {table} WHERE notebookId = ?", (notebook,)).fetchone() == (0,)
    return {
        "previous_room": 22, "candidate_room": 23, "notebook_and_task_preserved": True,
        "board_payload_sha256": hashlib.sha256(before[2].encode()).hexdigest(),
        "object_mode_unchanged": True,
    }


def read_upgraded_board(fixture):
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    with tempfile.TemporaryDirectory(prefix="notels-candidate-room-") as directory:
        connection, _, _ = running.copy_database(Path(directory))
        try:
            return verify_upgraded_board(connection, fixture)
        finally:
            connection.close()


def inspect_installed_room(expected):
    with tempfile.TemporaryDirectory(prefix="notels-upgrade-room-") as directory:
        connection, _, _ = running.copy_database(Path(directory))
        try:
            require_schema(connection, expected)
            columns = {row[1] for row in connection.execute("PRAGMA table_info(attachments)")}
            assert ("expectedSyncSha256" in columns) == (expected >= 26)
            return expected
        finally:
            connection.close()


def install_over_existing_month(candidate, output, candidate_code, previous_static):
    """Keep the original live widget attached while replacing the APK."""
    import release_calendar_typography_probe as widget

    evidence = output / "month-upgrade"
    evidence.mkdir()
    original_output = ui.OUT
    ui.OUT = widget.OUT = evidence
    host = widget.CalendarWidgetHost()
    try:
        with tempfile.TemporaryDirectory(prefix="notels-month-upgrade-") as scratch:
            connection, remote, target = running.copy_database(Path(scratch))
            zone = ZoneInfo(ui.adb("shell", "getprop", "persist.sys.timezone").strip() or "UTC")
            now = int(ui.adb("shell", "date", "+%s").strip())
            today = datetime.datetime.fromtimestamp(now, zone).date()
            first = today.replace(day=1)
            grid_start = first - datetime.timedelta(days=first.weekday())
            widget.FIXTURE_POSITION = (today - grid_start).days
            day = (today - datetime.date(1970, 1, 1)).days
            running.insert(connection, "notes", {
                "syncId": uuid.uuid4().hex, "title": "Typography visible 😀 Кириллица",
                "dayKey": day, "isTask": 1, "isCompleted": 1, "taskColor": "mint",
                "createdAt": now * 1000, "updatedAt": now * 1000,
            })
            replace_database(connection, target, remote)
        widget.open_widget_settings()
        widget.tap("Зелёные и зачёркнутые")
        widget.tap("35%")
        host.prepare()
        before = widget.host_snapshot("month", "default", 1.0, "before", static_month=previous_static, alpha=89)
        assert before["static_grid"] is previous_static
        install = ui.adb("install", "-r", candidate)
        assert install.strip().endswith("Success"), install
        require_installed_code(candidate_code)
        after = widget.host_snapshot("month", "default", 1.0, "after", static_month=True, retained=True, alpha=89)
        assert after["widget_id"] == before["widget_id"]
        return {"same_widget_id": before["widget_id"], "alpha_preserved": 89, "before": before, "after": after}
    finally:
        host.close()
        ui.OUT = original_output


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--previous-code", type=int, required=True)
    parser.add_argument("--candidate-code", type=int, required=True)
    parser.add_argument("--previous-apk-sha256")
    parser.add_argument("--candidate-apk-sha256")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    assert args.previous_code < args.candidate_code
    pin = Path(".github/signing-certificate.sha256").read_text().strip()
    previous, previous_hash = inspect_apk(
        Path("previous-signed-apk"), args.previous_code, pin, args.previous_apk_sha256
    )
    candidate, candidate_hash = inspect_apk(
        Path("signed-release-apk"), args.candidate_code, pin, args.candidate_apk_sha256
    )

    args.output.mkdir(parents=True, exist_ok=True)
    ui.OUT = args.output
    ui.root_device()
    assert ui.adb("shell", "pm", "list", "packages", ui.PACKAGE).strip() == "", (
        "The upgrade must start on a fresh emulator"
    )
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree

    assert ui.adb("install", previous).strip().endswith("Success")
    require_installed_code(args.previous_code)
    launch()
    ui.tap_when_ready("Новая заметка")
    enter_text("Заголовок", TITLE)
    enter_text("Текст заметки", BODY)
    ui.tap_when_ready("Назад")
    ui.wait_for_control("Новая заметка")
    ui.wait_for_control(TITLE)

    pair = (args.previous_code, args.candidate_code)
    sync_digest_upgrade = pair == (113, 114)
    inline_upgrade = pair in {(109, 110), (110, 111), (111, 112), (112, 113)} or sync_digest_upgrade
    icon_upgrade = pair == (108, 109) or inline_upgrade
    if inline_upgrade:
        create_existing_table(inline=args.previous_code >= 110)
    ui.open_settings()
    ui.tap_when_ready("Тёмная")
    ui.wait_pref("theme_mode", "DARK")
    if icon_upgrade:
        import release_launcher_icon_probe as launcher
        launcher.tap_icon("Лист с галочкой")
        launcher.wait_launcher("PaperIcon")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    board_fixture = seed_upgrade_board() if pair == (97, 98) else None
    legacy_photo = seed_photo(TITLE) if inline_upgrade else None
    launch()
    ui.wait_for_control(TITLE)
    ui.snapshot("before", expected_package=ui.PACKAGE, required_text=TITLE)
    previous_pss = ui.pss_kib()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    if sync_digest_upgrade:
        previous_room = inspect_installed_room(24)

    month_upgrade = None
    if pair in {(106, 107), (107, 108), (108, 109)} or inline_upgrade:
        month_upgrade = install_over_existing_month(candidate, args.output, args.candidate_code,
                                                    previous_static=args.previous_code >= 107)
    else:
        install = ui.adb("install", "-r", candidate)
        assert install.strip().endswith("Success"), install
    require_installed_code(args.candidate_code)
    if icon_upgrade:
        launcher.wait_launcher("PaperIcon")
        upgraded_text_targets = launcher.text_targets("PaperIcon")
    launch()
    ui.wait_for_control(TITLE)
    candidate_pss = ui.pss_kib()
    ui.tap_when_ready(TITLE)
    ui.wait_for_control(BODY)
    assert ui.prefs().get("theme_mode") == "DARK"
    if legacy_photo:
        displayed_photo(TITLE)
        assert_photo_bytes(legacy_photo)
    ui.snapshot("after", expected_package=ui.PACKAGE, required_text=BODY)
    if inline_upgrade:
        ui.tap_when_ready("Таблица")
        ui.tap_when_ready("Таблица 3 × 3 · 1")
        ui.wait_for_control(TABLE_TEXT)
        ui.snapshot("legacy-table-inline", expected_package=ui.PACKAGE, required_text=TABLE_TEXT)

    result = {
        "status": "success",
        "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()),
        "package": ui.PACKAGE,
        "certificate_sha256": pin,
        "previous": {"version_code": args.previous_code, "apk_sha256": previous_hash,
                     "original_artifact": bool(args.previous_apk_sha256)},
        "candidate": {"version_code": args.candidate_code, "apk_sha256": candidate_hash},
        "note_preserved": True,
        "appearance_preserved": True,
        "home_pss": {
            "previous": previous_pss, "candidate": candidate_pss,
            "difference_kib": candidate_pss["median_kib"] - previous_pss["median_kib"],
        },
    }
    if board_fixture is not None:
        result["ordinary_board"] = read_upgraded_board(board_fixture)
    if month_upgrade is not None:
        result["ordinary_month_widget"] = month_upgrade
    if icon_upgrade:
        result["retained_text_targets"] = upgraded_text_targets
    if legacy_photo:
        result["legacy_attachment_displayed_inline"] = True
        result["legacy_table_displayed_inline"] = True
    if sync_digest_upgrade:
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        result["room_migration"] = {"previous": previous_room, "candidate": inspect_installed_room(26)}
    (args.output / "upgrade-result.json").write_text(json.dumps(result, indent=2) + "\n")


if __name__ == "__main__":
    main()
