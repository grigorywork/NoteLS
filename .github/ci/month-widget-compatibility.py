"""Verify the shipped APK and its month widget on one disposable Android system image."""

import argparse
import datetime
import hashlib
import json
import tempfile
import uuid
from pathlib import Path
from zoneinfo import ZoneInfo

import release_calendar_typography_probe as probe


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--source", required=True)
    parser.add_argument("--expected-sha256", required=True)
    parser.add_argument("--system-image", required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    ui = probe.ui
    probe.OUT = ui.OUT = args.output
    apk_sha256 = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert apk_sha256 == args.expected_sha256
    ui.root_device()
    ui.adb("logcat", "-b", "main", "-b", "system", "-G", "16M")
    sdk = ui.adb("shell", "getprop", "ro.build.version.sdk").strip()
    sdk_minor = ui.adb("shell", "getprop", "ro.build.version.sdk_minor").strip()
    release = ui.adb("shell", "getprop", "ro.build.version.release").strip()
    fingerprint = ui.adb("shell", "getprop", "ro.build.fingerprint").strip()
    major, _, minor = args.system_image.partition(".")
    assert sdk == major and fingerprint
    if minor:
        assert int(sdk_minor or "0") == int(minor), (sdk, sdk_minor, args.system_image)

    installed = ui.adb("install", "-r", args.apk)
    assert installed.strip().endswith("Success"), installed
    ui.adb("shell", "wm", "size", "960x1920")
    ui.adb("shell", "wm", "density", "480")
    ui.adb("shell", "settings", "put", "system", "font_scale", "1.0")
    hierarchy = probe.LiveHierarchy()
    widget_host = probe.CalendarWidgetHost()
    try:
        hierarchy.prepare()
        ui.tree = hierarchy.tree
        launch = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
        (args.output / "launch.txt").write_text(launch)
        assert "Status: ok" in launch and "Error:" not in launch, launch
        ui.wait_for_control("Строка поиска")
        ui.snapshot("launch", expected_package=ui.PACKAGE)
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)

        with tempfile.TemporaryDirectory(prefix="notels-compatibility-") as private:
            connection, remote, destination = probe.running.copy_database(Path(private))
            assert connection.execute("PRAGMA user_version").fetchone() == (24,)
            zone = ZoneInfo(ui.adb("shell", "getprop", "persist.sys.timezone").strip() or "UTC")
            timestamp = int(ui.adb("shell", "date", "+%s").strip())
            today = datetime.datetime.fromtimestamp(timestamp, zone).date()
            first = today.replace(day=1)
            week_start = first - datetime.timedelta(days=first.weekday())
            probe.FIXTURE_POSITION = (today - week_start).days
            day = (today - datetime.date(1970, 1, 1)).days
            for title, protected in (("Typography visible", 0), ("PRIVATE_CALENDAR_SECRET", 1)):
                probe.running.insert(connection, "notes", {
                    "syncId": uuid.uuid4().hex, "title": title, "dayKey": day,
                    "createdAt": timestamp * 1000, "updatedAt": timestamp * 1000,
                    "isTask": 1, "isCompleted": 1, "isProtected": protected, "taskColor": "mint",
                })
            probe.replace_database(connection, destination, remote)

        probe.open_widget_settings()
        probe.tap("Зелёные и зачёркнутые")
        probe.tap("35%")
        widget_host.prepare()
        mounted = probe.host_snapshot("month", "default", 1.0, "month-mounted", True, alpha=89)
        pid_command = f"pidof {ui.PACKAGE} || true"
        pids = ui.adb("shell", pid_command).split()
        assert len(pids) == 1 and pids[0].isdigit(), pids
        ui.adb("shell", "kill", "-KILL", pids[0])
        probe.running.wait(lambda: not ui.adb("shell", pid_command).strip(), "NoteLS process still alive")
        retained = probe.host_snapshot("month", "default", 1.0, "month-retained", True, retained=True, alpha=89)
        assert retained["widget_id"] == mounted["widget_id"]
        assert not ui.adb("shell", pid_command).strip()
        result = {
            "status": "success", "source": args.source, "apk_sha256": apk_sha256,
            "image": args.system_image, "sdk": int(sdk), "sdk_minor": int(sdk_minor or "0"),
            "android_release": release, "build_fingerprint": fingerprint,
            "cold_launch": True, "mounted": mounted, "retained": retained,
        }
        (args.output / "compatibility-result.json").write_text(json.dumps(result, indent=2) + "\n")
        print(json.dumps(result, ensure_ascii=False))
    except Exception as error:
        (args.output / "failure.json").write_text(json.dumps({
            "type": type(error).__name__, "message": str(error),
            "image": args.system_image, "apk_sha256": apk_sha256,
        }, ensure_ascii=False, indent=2) + "\n")
        try:
            (args.output / "failure.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
            (args.output / "failure-crash.txt").write_text(ui.adb("logcat", "-b", "crash", "-d"))
        except Exception:
            pass
        for label, command in {
            "appwidget": ("shell", "dumpsys", "appwidget"),
            "broadcasts": ("shell", "dumpsys", "activity", "broadcasts"),
            "package": ("shell", "dumpsys", "package", ui.PACKAGE),
            "widget-logcat": ("logcat", "-d", "-b", "main", "-b", "system", "-s", "AppWidgetServiceImpl",
                              "AppWidgetHostView", "RemoteViews", "AndroidRuntime", "CalendarWidget", "ActivityManager"),
        }.items():
            try:
                (args.output / f"failure-{label}.txt").write_text(ui.adb(*command))
            except Exception as diagnostic_error:
                print(f"Could not collect {label}: {diagnostic_error}")
        if (args.output / "month-mounted.json").exists() and not (args.output / "month-mounted.png").exists():
            initial = json.loads((args.output / "month-mounted.json").read_text())
            if initial.get("dates") == 0:
                try:
                    delayed = probe.host_snapshot("month", "default", 1.0, "diagnostic-delayed", True,
                                                  retained=True, alpha=89)
                    assert delayed["widget_id"] == initial["widget_id"]
                    print("The same widget became ready after the initial bind threshold")
                except Exception as diagnostic_error:
                    print(f"Post-failure observation: {diagnostic_error}")
        raise
    finally:
        widget_host.close()
        if hierarchy.temporary:
            hierarchy.temporary.cleanup()


if __name__ == "__main__":
    main()
