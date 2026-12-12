"""Verify note backgrounds and app palettes through the installed Android APK."""

import argparse
from collections import Counter
from contextlib import closing
import hashlib
import json
from pathlib import Path
import re
import struct
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET
import zlib

from live_hierarchy_probe import LiveHierarchy
from release_fingerprint_probe import enter_app_field, launch_main, new_note, visible
import release_running_task_probe as running
import release_settings_gc_probe as ui


MINT = "Mint probe"
PLAIN = "Plain probe"
TASK = "Task background probe"
PALETTE = "Фон заметки"
BY_THEME = "По теме"
SWATCHES = ("Мята", "Лён", "Пион", "Небо", "Олива", "Лаванда", "Абрикос", "Океан", "Какао", "Оникс")
LIGHT_MINT = (220, 230, 222)
DARK_MINT = (50, 63, 58)
APP_PRESETS = {
    "Тёплый лён": ("WARM_LINEN", (237, 233, 227)),
    "Сливовый вечер": ("PLUM_EVENING", (36, 32, 40)),
    "Мятный туман": ("MINT_MIST", (18, 37, 34)),
}


def capture_screen(raw):
    width, height, pixel_format = struct.unpack_from("<III", raw)
    assert width > 0 and height > 0 and pixel_format in (1, 2), (width, height, pixel_format)
    # Android screencap emits tightly packed RGBA/RGBX after a 12- or 16-byte header.
    header = len(raw) - width * height * 4
    assert header in (12, 16), (width, height, len(raw))
    rgba = raw[header:]
    rgb = bytearray(width * height * 3)
    for channel in range(3):
        rgb[channel::3] = rgba[channel::4]
    return width, height, rgb


def save_screen(path, screen):
    width, height, rgb = screen

    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))

    stride = width * 3
    pixels = b"".join(b"\0" + rgb[start:start + stride] for start in range(0, len(rgb), stride))
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b""))


def sample_fill(screen, box):
    width, height, pixels = screen
    left, top, right, bottom = box
    assert 0 <= left < right <= width and 0 <= top < bottom <= height, (width, height, box)
    counts = Counter()
    for i in range(1, 6):
        for j in range(1, 6):
            x = left + (right - left) * i // 6
            y = top + (bottom - top) * j // 6
            offset = 3 * (y * width + x)
            counts[tuple(pixels[offset:offset + 3])] += 1
    (rgb, uniform_pixels), = counts.most_common(1)
    return rgb, uniform_pixels


def inset(box, left, top, right, bottom):
    x, y, x2, y2 = box
    width, height = x2 - x, y2 - y
    return x + int(width * left), y + int(height * top), x + int(width * right), y + int(height * bottom)


def editor_areas(root, title, label="Текст заметки"):
    if not visible(root, title) or visible(root, BY_THEME):
        return None
    body = ui.match_path(root, label)
    field = next((ui.bounds(node) for node in reversed(body or ()) if node.get("class") == "android.widget.EditText"), None)
    if field is not None:
        return {"editor": inset(field, .65, .26, .84, .60)}
    return None


def home_areas(root):
    if not visible(root, "Новая заметка"):
        return None
    cards = {}
    for title in (MINT, PLAIN):
        path = ui.match_path(root, title)
        card = next((ui.bounds(node) for node in reversed(path or ()) if node.get("clickable") == "true"), None)
        if card is None:
            return None
        cards[title] = card
    assert cards[MINT] != cards[PLAIN], "Two independent note cards are required"
    left, _, right, bottom = ui.bounds(root[0])
    blank_top = max(card[3] for card in cards.values())
    return {"mint_card": inset(cards[MINT], .58, .34, .72, .64),
            "plain_card": inset(cards[PLAIN], .58, .34, .72, .64),
            "home": inset((left, blank_top, right, bottom), .43, .26, .57, .52)}


def prove_fill(name, locate, expected=None):
    output = {}
    expected = expected or {}

    def ready(root):
        areas = locate(root)
        if areas is None:
            return False
        screen = capture_screen(ui.adb("exec-out", "screencap", binary=True))
        output.update(root=root, screen=screen, areas=areas,
                      samples={part: sample_fill(screen, box) for part, box in areas.items()})
        return all(count >= 21 and (part not in expected or rgb == expected[part])
                   for part, (rgb, count) in output["samples"].items())

    try:
        ui.wait_for_root(ui.PACKAGE, ready, description=f"uniform screenshot regions for {name} ({expected})")
    finally:
        if output:
            ET.ElementTree(output["root"]).write(ui.OUT / (name + ".xml"), encoding="utf-8")
            save_screen(ui.OUT / (name + ".png"), output["screen"])
    return {part: {"rgb": rgb, "uniform_pixels": count, "region": output["areas"][part]}
            for part, (rgb, count) in output["samples"].items()}


def enabled_target(root, label):
    path = ui.match_path(root, label)
    for node in reversed(path or ()):
        if node.get("clickable") == "true" and node.get("enabled") == "true" and (box := ui.bounds(node)):
            return tuple(box)
    return None


def checked_target(root, label):
    path = ui.match_path(root, label)
    for node in reversed(path or ()):
        if (node.get("checked") == "true" or node.get("selected") == "true") and node.get("enabled") == "true":
            if box := ui.bounds(node):
                return tuple(box)
    return None


def swatch_targets(root, selected=None):
    boxes = []
    for label in SWATCHES:
        # Compose exposes an already selected radio as checked without a click action.
        target = checked_target(root, label) if label == selected else enabled_target(root, label)
        if target is None:
            return None
        boxes.append(target)
    return len(set(boxes)) == len(SWATCHES)


def picker_ready(root, resetting):
    if not (visible(root, PALETTE) and enabled_target(root, "Закрыть") and visible(root, BY_THEME)):
        return False
    if resetting:
        return enabled_target(root, BY_THEME) is not None and swatch_targets(root, selected="Мята")
    return swatch_targets(root)


def show_picker(evidence, *, resetting=False):
    last_root = None

    def ready(root):
        nonlocal last_root
        last_root = root
        return picker_ready(root, resetting)

    try:
        ui.tap_when_ready("Цвет заметки")
        ui.wait_for_root(ui.PACKAGE, ready, description="note background chooser with enabled reset" if resetting
                         else "note background chooser with ten distinct swatches")
    finally:
        if last_root is not None:
            ET.ElementTree(last_root).write(ui.OUT / (evidence + ".xml"), encoding="utf-8")
        (ui.OUT / (evidence + ".png")).write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))


def settings_appearance():
    ui.tap_when_ready("Действия со списком")
    ui.tap_when_ready("Настройки")
    ui.tap("Внешний вид", scroll=True)


def leave_appearance():
    ui.tap_when_ready("Назад")
    ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, "Настройки") and not visible(root, "Светлая")
                     and not visible(root, "Стиль интерфейса"),
                     description="collapsed appearance settings")
    ui.tap_when_ready("Назад")
    ui.wait_for_control("Новая заметка")


def enter_note(title):
    ui.tap_when_ready(title)
    ui.wait_for_root(ui.PACKAGE, lambda root: editor_areas(root, title) is not None,
                     description=f"editor for {title}")


def leave_note():
    ui.tap_when_ready("Назад")
    ui.wait_for_root(ui.PACKAGE, lambda root: home_areas(root) is not None, description="both notes on the main screen")


def note_rows():
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    running.wait(lambda: not running.process_id(), "The fixture process did not stop")
    with TemporaryDirectory(prefix="notels-theme-proof-") as folder:
        connection, _, _ = running.copy_database(Path(folder))
        with closing(connection):
            rows = connection.execute("""SELECT title, syncId, noteColor FROM notes
                WHERE title IN (?, ?) AND isTask=0 AND isDeleted=0 AND isPurged=0""", (MINT, PLAIN)).fetchall()
    assert len(rows) == 2 and {row[0] for row in rows} == {MINT, PLAIN}, rows
    return {title: (sync_id, key) for title, sync_id, key in rows}


def require_color(rows, selected_key):
    assert rows[MINT][1] == selected_key and rows[PLAIN][1] == "", rows


def verify_app_presets():
    proofs = {}
    for index, (label, (key, rgb)) in enumerate(APP_PRESETS.items(), start=1):
        settings_appearance()
        ui.tap(label, scroll=True)
        running.wait(lambda: any(node.get("name") == "app_color_preset" and node.text == key for node in
                                 ET.fromstring(ui.adb("shell", "cat", f"/data/user/0/{ui.PACKAGE}/shared_prefs/settings.xml"))),
                     f"persisted app palette {key}")
        root, _, _ = ui.find("Матовое стекло", scroll=True)
        assert visible(root, "Классика"), "Both interface styles should be available for each app palette"
        assert not visible(root, "Режим экрана") and not visible(root, "Акцент")
        ui.snapshot(f"06-{index}-theme-settings", expected_package=ui.PACKAGE, required_text="Матовое стекло")
        leave_appearance()
        expected = {"home": rgb, "mint_card": LIGHT_MINT if key == "WARM_LINEN" else DARK_MINT}
        proofs[key] = prove_fill(f"06-{index}-app-palette", home_areas, expected)
    enter_note(MINT)
    proofs["dark_editor"] = prove_fill("07-mint-editor-dark", lambda root: editor_areas(root, MINT), {"editor": DARK_MINT})
    leave_note()
    return proofs


def task_color_rows():
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    running.wait(lambda: not running.process_id(), "The task fixture process did not stop")
    with TemporaryDirectory(prefix="notels-task-background-") as directory:
        connection, _, _ = running.copy_database(Path(directory))
        with closing(connection):
            row, = connection.execute("""SELECT id, syncId, taskColor, noteColor FROM notes
                WHERE title=? AND isTask=1 AND isDeleted=0 AND isPurged=0""", (TASK,)).fetchall()
    return row


def task_home_area(root):
    if not visible(root, "Новая задача"):
        return None
    card = enabled_target(root, TASK)
    return {"task_card": inset(card, .62, .34, .77, .65)} if card else None


def verify_task_background(dark):
    launch_main()
    settings_appearance()
    ui.tap("Матовое стекло", scroll=True)
    ui.wait_pref("interface_style", "GLASS")
    ui.wait_for_root(ui.PACKAGE, lambda root: checked_target(root, "Матовое стекло"),
                     description="Frosted Glass selected in the still-open theme settings")
    ui.find("Настроить стекло", scroll=True)
    ui.snapshot("09-frosted-style-enabled", expected_package=ui.PACKAGE, required_text="Настроить стекло")
    leave_appearance()
    ui.tap_when_ready("Новая задача")
    ui.wait_for_control("Название задачи")
    enter_app_field(TASK)
    ui.wait_for_control(TASK)
    ui.tap_when_ready("Цвет задачи")
    root = ui.wait_for_control("Синий")
    assert visible(root, "Цвет метки") and visible(root, "Фон")
    ui.snapshot("09-task-accent-in-colour-dialog", expected_package=ui.PACKAGE, required_text="Синий")
    ui.tap_when_ready("Синий")
    ui.wait_for_control("Параметры задачи")
    ui.tap_when_ready("Цвет задачи")
    ui.tap_when_ready("Фон")
    ui.wait_for_control("Лаванда")
    ui.snapshot("09-task-background-in-colour-dialog", expected_package=ui.PACKAGE, required_text="Лаванда")
    ui.tap_when_ready("Лаванда")
    rgb = (62, 54, 70) if dark else (225, 218, 233)
    preview = prove_fill("10-task-editor-background",
                         lambda root: editor_areas(root, TASK, "Описание задачи"), {"editor": rgb})
    ui.tap_when_ready("Назад")
    home = prove_fill("10-task-background-on-home", task_home_area, {"task_card": rgb})
    saved = task_color_rows()
    assert saved[2:] == ("blue", "note_lavender")

    launch_main()
    ui.wait_pref("interface_style", "GLASS")
    ui.tap_when_ready(TASK)
    reopened = prove_fill("11-task-background-reopened",
                          lambda root: editor_areas(root, TASK, "Описание задачи"), {"editor": rgb})
    ui.tap_when_ready("Цвет задачи")
    ui.tap_when_ready("Фон")
    ui.tap_when_ready(BY_THEME)
    ui.tap_when_ready("Назад")
    ui.wait_for_control(TASK)
    cleared = task_color_rows()
    assert cleared[:3] == saved[:3] and cleared[3] == ""
    return {"interface_style": "GLASS", "accent": saved[2], "background": saved[3], "editor": preview, "home": home,
            "reopened": reopened, "reset_preserved_accent": True}


def verify_short_note_palette():
    def override(setting):
        result = ui.adb("shell", "wm", setting)
        pattern = r"Override size: (\d+x\d+)" if setting == "size" else r"Override density: (\d+)"
        match = re.search(pattern, result)
        return match[1] if match else None

    def tap(box):
        x1, y1, x2, y2 = box
        ui.adb("shell", "input", "tap", (x1 + x2) // 2, (y1 + y2) // 2)

    def pane(toggle, swatch):
        def ready(root):
            if not visible(root, PALETTE):
                return False
            boxes = [enabled_target(root, label) for label in (swatch, toggle, "Закрыть")]
            return (all(boxes) and all(0 <= x1 < x2 <= 640 and 0 <= y1 < y2 <= 840 for x1, y1, x2, y2 in boxes)
                    and all(a[3] <= b[1] for a, b in zip(boxes, boxes[1:])))

        return ui.wait_for_root(ui.PACKAGE, ready, description=f"short palette with {swatch} and {toggle}")

    def small_editor(root):
        viewport = ui.bounds(root[0])
        return (viewport and viewport[0] == 0 and viewport[2] == 640 and viewport[3] <= 840
                and not visible(root, PALETTE) and enabled_target(root, "Цвет заметки"))

    previous_size = override("size")
    previous_density = override("density")
    previous_scale = ui.adb("shell", "settings", "get", "system", "font_scale").strip()
    try:
        ui.adb("shell", "wm", "size", "640x840")
        ui.adb("shell", "wm", "density", "320")
        ui.adb("shell", "settings", "put", "system", "font_scale", "1.6")
        assert (override("size"), override("density")) == ("640x840", "320")
        assert ui.adb("shell", "settings", "get", "system", "font_scale").strip() == "1.6"
        launch_main()
        ui.tap_when_ready(MINT)
        editor = ui.wait_for_root(ui.PACKAGE, small_editor, description="note edit controls at logical width 320 dp")
        tap(enabled_target(editor, "Цвет заметки"))
        presets = pane("Обычные цвета", "Мята")
        ET.ElementTree(presets).write(ui.OUT / "12-short-note-backgrounds.xml", encoding="utf-8")
        (ui.OUT / "12-short-note-backgrounds.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
        tap(enabled_target(presets, "Обычные цвета"))
        legacy_colors = pane("Выбрать фон", "Фиолетовый")
        ET.ElementTree(legacy_colors).write(ui.OUT / "12-short-note-ordinary-colors.xml", encoding="utf-8")
        (ui.OUT / "12-short-note-ordinary-colors.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
        tap(enabled_target(legacy_colors, "Выбрать фон"))
        tap(enabled_target(pane("Обычные цвета", "Мята"), "Закрыть"))
        ui.wait_for_root(ui.PACKAGE, small_editor, description="note editor after closing the short palette")
        return {"logical_display_dp": [320, 420], "editor_bounds_px": ui.bounds(editor[0]), "font_scale": 1.6,
                "both_note_palettes_accessible": True}
    finally:
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        ui.adb("shell", "wm", "size", previous_size or "reset")
        ui.adb("shell", "wm", "density", previous_density or "reset")
        if previous_scale == "null":
            ui.adb("shell", "settings", "delete", "system", "font_scale")
        else:
            ui.adb("shell", "settings", "put", "system", "font_scale", previous_scale)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--verify-app-presets", action="store_true")
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    assert api in (28, 35), api
    assert ui.adb("install", "-r", args.apk).strip().endswith("Success")
    assert ui.adb("shell", "pm", "clear", ui.PACKAGE).strip() == "Success"
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    launch_main()
    settings_appearance()
    ui.tap("Светлая", scroll=True)
    ui.wait_pref("theme_mode", "LIGHT")
    leave_appearance()

    new_note(PLAIN)
    new_note(MINT)
    baseline = prove_fill("01-home-defaults", home_areas)
    assert baseline["mint_card"]["rgb"] == baseline["plain_card"]["rgb"] != LIGHT_MINT, baseline

    enter_note(MINT)
    show_picker("02-ten-background-presets")
    ui.tap_when_ready("Мята")
    editor = prove_fill("03-mint-editor", lambda root: editor_areas(root, MINT), {"editor": LIGHT_MINT})
    leave_note()
    home = prove_fill("04-mint-home-and-plain-note", home_areas,
                      {"mint_card": editor["editor"]["rgb"], "plain_card": baseline["plain_card"]["rgb"]})
    saved = note_rows()
    require_color(saved, "note_mint")

    launch_main()
    enter_note(MINT)
    reopened = prove_fill("05-mint-editor-reopened", lambda root: editor_areas(root, MINT), {"editor": LIGHT_MINT})
    leave_note()
    app_presets = verify_app_presets() if args.verify_app_presets else {}
    assert note_rows() == saved, "Reopening and changing the app palette must preserve note background keys and identities"

    launch_main()
    enter_note(MINT)
    show_picker("08a-reopened-background-reset", resetting=True)
    ui.tap_when_ready(BY_THEME)
    leave_note()
    plain = (app_presets["MINT_MIST"] if app_presets else baseline)["plain_card"]["rgb"]
    cleared = prove_fill("08-note-uses-app-theme-again", home_areas, {"mint_card": plain, "plain_card": plain})
    reset = note_rows()
    require_color(reset, "")
    assert all(reset[title][0] == saved[title][0] for title in reset), "Clearing the palette changed note identities"
    task_palette = verify_task_background(dark=args.verify_app_presets)
    short_palette = verify_short_note_palette()
    assert note_rows() == reset, "Opening both palettes in the short window changed the fixture"
    assert not any(path.name.endswith((".db", ".sqlite", ".sqlite3", "-wal", "-shm")) for path in ui.OUT.rglob("*"))
    result = {"api": api, "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(), "note_preset_labels": SWATCHES,
              "persisted_note_color": saved[MINT][1], "plain_note_color": saved[PLAIN][1],
              "same_opaque_light_fill": LIGHT_MINT, "home": home, "editor": editor, "reopened": reopened,
              "app_presets": app_presets, "reset_to_app_theme": cleared, "task_palette": task_palette,
              "short_note_palette": short_palette}
    (ui.OUT / "note-theme-presets-proof.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")


if __name__ == "__main__":
    main()
