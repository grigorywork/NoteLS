"""Synthetic legacy photo and note background proof on a disposable emulator."""

import hashlib
import re
import struct
import tempfile
import uuid
import zlib
from pathlib import Path

import release_running_task_probe as running
import release_settings_gc_probe as ui
from corrective_release_binding import require_schema
from release_subtasks_probe import replace_database


def fixture_png():
    width, height = 480, 300

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))

    rows = bytearray()
    for y in range(height):
        rows.append(0)
        for x in range(width):
            if (x - 340) ** 2 + (y - 85) ** 2 < 36 ** 2:
                color = (251, 201, 111)
            elif y > 178 + abs(x - 125) // 3 and y > 147 + abs(x - 350) // 4:
                color = (31 + y // 24, 92 + x // 16, 95 + y // 32)
            else:
                color = (42 + y // 4, 104 + y // 6, 166 + y // 5)
            rows.extend(color)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">2I5B", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def seed_photo(title, expected_room=24):
    assert ui.adb("shell", "getprop", "ro.kernel.qemu").strip() == "1"
    assert ui.adb("shell", "id", "-u").strip() == "0"
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    sync_id = str(uuid.uuid4())
    files = f"/data/user/0/{ui.PACKAGE}/files"
    directory = files + "/attachments"
    remote_photo = directory + "/" + sync_id
    contents = fixture_png()
    with tempfile.TemporaryDirectory(prefix="notels-inline-fixture-") as temp:
        local = Path(temp) / "fixture.png"
        local.write_bytes(contents)
        upload = "/data/local/tmp/notels-inline-" + sync_id
        ui.adb("push", local, upload)
        owner = ui.adb("shell", "stat", "-c", "%u:%g", files).strip()
        assert re.fullmatch(r"\d+:\d+", owner), owner
        ui.adb("shell", "mkdir", "-p", directory)
        ui.adb("shell", f"cat {upload} > {remote_photo}")
        ui.adb("shell", "chown", owner, directory, remote_photo)
        ui.adb("shell", "chmod", "600", remote_photo)
        ui.adb("shell", "restorecon", "-R", directory)
        ui.adb("shell", "rm", "-f", upload)
        connection, remote_db, target = running.copy_database(Path(temp) / "room")
        with connection:
            require_schema(connection, expected_room)
            parent, = connection.execute("SELECT id FROM notes WHERE title=? AND isDeleted=0", (title,)).fetchall()
            running.insert(connection, "attachments", {
                "noteId": parent[0], "syncId": sync_id, "filePath": remote_photo, "mimeType": "image/png",
                "sizeBytes": len(contents), "createdAt": 1,
            })
        replace_database(connection, target, remote_db)
    return sync_id, remote_photo, hashlib.sha256(contents).hexdigest()


def displayed_photo(title):
    def bounds(root):
        photo = ui.match_path(root, "Фото заметки")
        heading = ui.match_path(root, title)
        return (ui.bounds(photo[-1]), ui.bounds(heading[-1])) if photo and heading else (None, None)

    root = ui.wait_for_root(ui.PACKAGE, lambda root: all(bounds(root)), description="decoded photo and note title")
    photo, heading = bounds(root)
    assert photo[3] <= heading[1], (photo, heading)
    return photo


def photo_width(box):
    return box[2] - box[0]


def assert_photo_bytes(fixture):
    _, path, expected_digest = fixture
    assert hashlib.sha256(ui.adb("exec-out", "cat", path, binary=True)).hexdigest() == expected_digest


def verify_inline_photo_and_background(title, expected_room, named_backgrounds):
    fixture = seed_photo(title, expected_room)
    status = ui.adb("shell", "am", "start", "-W", "-n", f"{ui.PACKAGE}/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status
    ui.wait_for_control("Новая заметка")
    ui.wait_for_control(title)
    ui.snapshot("background-home-before", expected_package=ui.PACKAGE, required_text=title)
    ui.tap_when_ready(title)
    initial = displayed_photo(title)
    ui.snapshot("photo-inline-before", expected_package=ui.PACKAGE, required_text=title)
    ui.tap_when_ready("Размеры фото")
    ui.tap_when_ready("Уменьшить ширину")
    ui.wait_for_control("Ширина 90%")
    reduced = displayed_photo(title)
    assert abs(photo_width(reduced) - .9 * photo_width(initial)) < 3, (initial, reduced)
    ui.snapshot("photo-inline-size", expected_package=ui.PACKAGE, required_text="Ширина 90%")
    ui.tap_when_ready("Готово")
    if named_backgrounds:
        ui.tap_when_ready("Цвет заметки")
        ui.tap_when_ready("Обычные цвета")
    else:
        ui.tap_when_ready("Действия")
        ui.tap_when_ready("Фон заметки")
    ui.tap_when_ready("Мятный")
    ui.wait_for_control(title)
    ui.snapshot("background-editor-mint", expected_package=ui.PACKAGE, required_text=title)
    ui.tap_when_ready("Назад")
    ui.wait_for_control("Новая заметка")
    ui.snapshot("background-home-mint", expected_package=ui.PACKAGE, required_text=title)
    ui.tap_when_ready(title)
    reopened = displayed_photo(title)
    assert abs(photo_width(reopened) - photo_width(reduced)) < 3, (reduced, reopened)
    ui.snapshot("photo-inline-reopened", expected_package=ui.PACKAGE, required_text=title)
    ui.tap_when_ready("Назад")
    ui.wait_for_control("Новая заметка")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    with tempfile.TemporaryDirectory(prefix="notels-inline-verify-") as temp:
        connection, _, _ = running.copy_database(Path(temp))
        try:
            require_schema(connection, expected_room)
            geometry = connection.execute("SELECT displayWidthDp,displayHeightDp FROM attachments WHERE syncId=?",
                                          (fixture[0],)).fetchone()
            color = connection.execute("SELECT noteColor FROM notes WHERE title=? AND isDeleted=0", (title,)).fetchone()
            assert geometry == (216, 162) and color == ("mint",), (geometry, color)
        finally:
            connection.close()
    assert_photo_bytes(fixture)
    return {"photo_widths_px": [photo_width(box) for box in (initial, reduced, reopened)],
            "persisted_photo_dp": list(geometry), "original_photo_unchanged": True, "note_color": color[0]}
