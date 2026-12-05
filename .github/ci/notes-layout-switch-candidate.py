"""Observe the first grouped day after changing the home layout at its initial position."""
import argparse
import hashlib
import json
import subprocess
import tempfile
import uuid
from pathlib import Path
from xml.etree import ElementTree

import release_calendar_typography_probe as probe

TITLE = "Grouping audit note 00"
BODY = "Synthetic note preview 00"
TODAY = "Сегодня · "


def text_visible(ui, root, value):
    return any(value in node.get("text", "") and ui.bounds(node) for node in root.iter())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--expected-sha256", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert digest == args.expected_sha256
    ui = probe.ui
    probe.OUT = ui.OUT = args.output
    ui.root_device()
    installation = ui.adb("install", "-r", args.apk)
    assert installation.strip().endswith("Success"), installation
    ui.adb("shell", "wm", "size", "960x1920")
    ui.adb("shell", "wm", "density", "480")

    def launch():
        result = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
        assert "Status: ok" in result and "Error:" not in result, result
        ui.wait_for_control("Строка поиска")

    def choose_layout(label, value):
        ui.tap_when_ready("Вид заметок")
        ui.tap_when_ready(label)

        def layout_is_saved():
            path = f"/data/user/0/{ui.PACKAGE}/shared_prefs/settings.xml"
            result = subprocess.run(["adb", "shell", "cat", path], capture_output=True, text=True, timeout=15)
            if result.returncode == 1 and "No such file or directory" in result.stderr:
                return False
            result.check_returncode()
            return ElementTree.fromstring(result.stdout).findtext("string[@name='notes_layout']") == value

        probe.running.wait(layout_is_saved, f"Layout {value} was not saved")

    live = probe.LiveHierarchy()
    try:
        live.prepare()
        ui.tree = live.tree
        launch()
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        with tempfile.TemporaryDirectory(prefix="notels-layout-fixtures-") as private:
            database, remote, destination = probe.running.copy_database(Path(private))
            assert database.execute("PRAGMA user_version").fetchone() == (24,)
            now = int(ui.adb("shell", "date", "+%s").strip()) * 1_000
            for index in range(24):
                probe.running.insert(database, "notes", {
                    "syncId": uuid.uuid4().hex,
                    "title": f"Grouping audit note {index:02}",
                    "content": f"Synthetic note preview {index:02}",
                    "createdAt": now - index, "updatedAt": now - index,
                })
            probe.replace_database(database, destination, remote)

        launch()
        ui.snapshot("list-top", expected_package=ui.PACKAGE, required_text=TITLE)
        choose_layout("Компактный список", "COMPACT")
        compact = ui.wait_for_root(ui.PACKAGE, lambda root: text_visible(ui, root, TITLE) and
                                   not text_visible(ui, root, BODY), description="Compact list without the body preview")
        ui.snapshot("compact-top", expected_package=ui.PACKAGE, required_text=TITLE)
        viewport = probe.scroll_bounds(compact)
        assert viewport is not None, "A multi-note scrollable list is required"

        choose_layout("По дням", "BY_DAY")
        grouped = ui.wait_for_root(ui.PACKAGE, lambda root: text_visible(ui, root, TITLE) and
                                    text_visible(ui, root, BODY), description="By day list with note previews")
        visible_on_switch = text_visible(ui, grouped, TODAY)
        ui.snapshot("by-day-after-switch", expected_package=ui.PACKAGE, required_text=TITLE)
        viewport = probe.scroll_bounds(grouped)
        assert viewport is not None
        x, lower, upper = probe.swipe_points(viewport)
        ui.adb("shell", "input", "swipe", x, upper, x, lower, 380)
        ui.snapshot("by-day-after-scroll-to-top", expected_package=ui.PACKAGE, required_text=TODAY)
        assert visible_on_switch, "The first date needs to be visible immediately after the layout switch"

        def first_card(root):
            titles = [(ui.bounds(node), node.get("text", "")) for node in root.iter()
                      if node.get("text", "").startswith("Grouping audit note ") and ui.bounds(node)]
            return min(titles, key=lambda item: item[0][1])[1] if titles else None

        choose_layout("Компактный список", "COMPACT")
        compact = ui.wait_for_root(ui.PACKAGE, lambda root: first_card(root) == TITLE and
                                   not text_visible(ui, root, BODY), description="Compact list before testing a scrolled anchor")
        scroll_box = probe.scroll_bounds(compact)
        assert scroll_box is not None
        x, lower, upper = probe.swipe_points(scroll_box)
        ui.adb("shell", "input", "swipe", x, lower, x, upper, 460)
        scrolled = ui.wait_for_root(ui.PACKAGE, lambda root: first_card(root) not in (None, TITLE),
                                    description="First visible note after a real scroll")
        anchor = first_card(scrolled)
        choose_layout("По дням", "BY_DAY")
        ui.wait_for_root(ui.PACKAGE, lambda root: first_card(root) == anchor and text_visible(ui, root, "Synthetic note preview"),
                         description="Same scrolled note after grouping")
        ui.snapshot("by-day-scrolled-anchor-retained", expected_package=ui.PACKAGE, required_text=anchor)

        report = {"apk_sha256": digest, "first_date_heading_visible_after_switch": visible_on_switch,
                  "first_date_heading_visible_after_scroll_to_top": True, "scrolled_anchor_retained": True}
        (args.output / "layout-switch-result.json").write_text(json.dumps(report, indent=2) + "\n")
        print(json.dumps(report))
    except Exception:
        (args.output / "diagnostic-failure.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
        raise
    finally:
        if live.temporary:
            live.temporary.cleanup()


if __name__ == "__main__":
    main()
