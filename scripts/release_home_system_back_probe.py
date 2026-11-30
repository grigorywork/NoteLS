"""Verify the actual Android system edge Back gesture on a disposable emulator."""

import argparse
import hashlib
import json
import re
import time
from pathlib import Path

from live_hierarchy_probe import LiveHierarchy
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_note_drawing_probe import horizontal_gesture_regions


def current_navigation_mode():
    return ui.adb("shell", "settings", "get", "secure", "navigation_mode").strip()


def at_notes(root):
    return ui.match_path(root, "Поиск заметок") is not None and ui.match_path(root, "Блокноты") is None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    ui.OUT = args.output
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    assert api >= 29, "Stock Android edge Back requires Android 10 or later"

    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    ui.adb("install", "-r", args.apk)
    ui.adb("shell", "cmd", "overlay", "enable-exclusive", "--user", "0", "--category",
           "com.android.internal.systemui.navbar.gestural")
    running.wait(lambda: current_navigation_mode() == "2", "Android did not enable gesture navigation")
    home_resolution = ui.adb("shell", "cmd", "package", "resolve-activity", "--brief",
                             "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
    home = re.findall(r"([\w.]+)/[\w.$]+", home_resolution)[-1]
    assert home != ui.PACKAGE
    ui.adb("shell", "input", "keyevent", "HOME")
    ui.wait_for_root(home, lambda root: True, description="launcher before NoteLS")
    launch = ui.adb("shell", "am", "start", "-W", "-f", "0x10008000", "-n", ui.PACKAGE + "/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", launch), launch
    ui.wait_for_root(ui.PACKAGE, at_notes, description="NoteLS home")
    width, height = map(int, re.findall(r"(\d+)x(\d+)", ui.adb("shell", "wm", "size"))[-1])
    window = ui.adb("shell", "dumpsys", "window")
    regions = horizontal_gesture_regions(window, width, api, current_navigation_mode())
    assert regions["left"] > 2 and regions["right"] < width - 2
    y = height // 2
    left = (2, y, width // 3, y, 250)
    right = (width - 3, y, width * 2 // 3, y, 250)

    ui.tap("Меню")
    ui.wait_for_control("Блокноты")
    ui.adb("shell", "input", "swipe", *left)
    ui.wait_for_root(ui.PACKAGE, at_notes, description="edge Back closes the drawer first")
    ui.snapshot("drawer-closed-by-edge", expected_package=ui.PACKAGE)
    ui.adb("shell", "input", "swipe", *left)
    ui.wait_for_root(ui.PACKAGE, at_notes, description="first exit gesture keeps NoteLS open")
    ui.snapshot("first-edge-keeps-notels-open", expected_package=ui.PACKAGE)

    # Explicitly expire the previous pair window so that the next swipes form a new pair.
    time.sleep(2.15)
    commands = ["input swipe " + " ".join(map(str, gesture)) for gesture in (left, right)]
    ui.adb("shell", " && ".join(commands))
    ui.wait_for_root(home, lambda root: True, description="the second edge gesture returns to launcher")
    ui.snapshot("second-edge-returns-to-launcher", expected_package=home)
    (args.output / "home-system-back-result.json").write_text(json.dumps({
        "status": "success",
        "api": api,
        "package": ui.PACKAGE,
        "launcher": home,
        "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        "navigation_mode": 2,
        "system_edge_regions": regions,
        "left_input_swipe": left,
        "right_input_swipe": right,
        "first_edge_closes_drawer": True,
        "single_exit_gesture_keeps_home_open": True,
        "two_exit_gestures_return_to_launcher": True
    }, indent=2) + "\n")


if __name__ == "__main__":
    main()
