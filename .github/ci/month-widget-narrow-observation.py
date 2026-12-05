"""Measure native date glyphs in the signed widget at its minimum width and height."""
import argparse
import hashlib
import json
import subprocess
import time
import uuid
from pathlib import Path

import calendar_widget_host_probe as widget
import release_calendar_typography_probe as probe


def substitute_once(source, old, new):
    assert source.count(old) == 1, old
    return source.replace(old, new)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--expected-sha256", required=True)
    parser.add_argument("--image", required=True, type=int)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert digest == args.expected_sha256
    ui = probe.ui
    probe.OUT = ui.OUT = args.output
    ui.root_device()
    assert int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()) == args.image
    installation = ui.adb("install", "-r", args.apk)
    assert installation.strip().endswith("Success"), installation
    ui.adb("shell", "wm", "size", "960x1920")
    ui.adb("shell", "wm", "density", "480")
    ui.adb("shell", "settings", "put", "system", "font_scale", "1.0")
    widget.JAVA = substitute_once(widget.JAVA, "} else mount(component, 320, 520);", "} else mount(component, 240, 300);")
    widget.JAVA = substitute_once(widget.JAVA, "boolean correct=true,geometry=true;", "boolean correct=true,geometry=true,datesMeasured=true;")
    widget.JAVA = substitute_once(widget.JAVA, "dates++;", 'dates++;datesMeasured &= node.getInt("width")>0 && node.getInt("line_count")>0;')
    widget.JAVA = substitute_once(widget.JAVA, "correct && geometry && found && !privateLeak && textCount>=8 && completeGrid",
                                  "staticGrid && (dates==35 || dates==42) && datesMeasured && !privateLeak")
    widget.JAVA = substitute_once(widget.JAVA, 'node.put("max_lines",text.getMaxLines());',
                                  'node.put("max_lines",text.getMaxLines());'
                                  'node.put("ellipsized",layout!=null && layout.getLineCount()>0 && layout.getEllipsisCount(0)>0);')
    live = probe.LiveHierarchy()
    host = probe.CalendarWidgetHost()
    try:
        live.prepare()
        ui.tree = live.tree
        probe.open_widget_settings()
        probe.choose_font("Стандартный", "Моноширинный", "minimum")
        probe.tap("Крупный", anchor="Сбросить текст виджетов")
        probe.wait_preferences({"calendar_widget_font": "MONO", "calendar_widget_text_size": "LARGE"})
        probe.tap("35%")
        host.prepare()
        observations = []
        for scale in (1.0, 1.6, 2.0):
            ui.adb("shell", "settings", "put", "system", "font_scale", str(scale))
            nonce = uuid.uuid4().hex
            command = probe.host_launch_command("month", nonce, "monospace", 1.15, 0)
            response = ui.adb("shell", command)
            assert "Status: ok" in response and "Error:" not in response, response
            remote = f"/sdcard/Android/data/{widget.PACKAGE}/files/widget-report.json"
            deadline = time.monotonic() + 20
            report = None
            while time.monotonic() < deadline:
                try:
                    current = json.loads(ui.adb("shell", "cat", remote))
                except (ValueError, subprocess.CalledProcessError):
                    time.sleep(.2)
                    continue
                if current.get("nonce") == nonce:
                    report = current
                    break
                time.sleep(.2)
            assert report is not None and report.get("status") == "success", report
            assert report["provider"] == ui.PACKAGE + ".widget.CalendarWidgetProvider"
            assert report["width_px"] / report["density"] == 240
            assert report["height_px"] / report["density"] == 300
            assert report["background_alpha"] == 89
            assert abs(report["font_scale"] - scale) < .01, report["font_scale"]
            dates = [node for node in report["nodes"] if node["id"] == "day_number" and node["text"].isdigit()]
            assert len(dates) in (35, 42) and {int(node["text"]) for node in dates} >= set(range(1, 29))
            assert all(node["families"] == ["monospace"] for node in dates)
            def damaged(node):
                return (node["line_count"] != 1 or node["ellipsized"] or not node["native_lines_fit"]
                        or not node["fully_visible"] or not node["contained_in_parent"])
            failures = [node["text"] for node in dates if damaged(node)]
            captions = [node for node in report["nodes"] if node["id"] == "widget_month_title" or
                        node["id"].startswith("widget_weekday_")]
            assert len(captions) == 8
            failures += [node["id"] for node in captions if not node["text"] or damaged(node)]
            stem = f"font-{int(scale * 100)}"
            (args.output / f"{stem}-host.json").write_text(json.dumps(report, indent=2) + "\n")
            ui.snapshot(stem, expected_package=widget.PACKAGE, expected_nonce=nonce)
            observations.append({"system_font_scale": scale, "dates": len(dates), "damaged_dates": failures,
                                 "all_dates_fit": not failures})
        report = {"apk_sha256": digest, "api": args.image, "width_dp": 240, "height_dp": 300,
                  "observations": observations}
        (args.output / "narrow-widget-result.json").write_text(json.dumps(report, indent=2) + "\n")
        print(json.dumps(report))
        assert all(item["all_dates_fit"] for item in observations), observations
    finally:
        host.close()
        if live.temporary:
            live.temporary.cleanup()


if __name__ == "__main__":
    main()
