"""Verify the shipped APK and its month widget on one disposable Android system image."""

import argparse
import datetime
import hashlib
import json
import tempfile
import time
import uuid
from pathlib import Path
from zoneinfo import ZoneInfo

import release_calendar_typography_probe as probe
from release_launcher_icon_probe import text_targets as launcher_text_targets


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
    sdk = ui.adb("shell", "getprop", "ro.build.version.sdk").strip()
    sdk_minor = ui.adb("shell", "getprop", "ro.build.version.sdk_minor").strip()
    sdk_full = ui.adb("shell", "getprop", "ro.build.version.sdk_full").strip()
    if sdk_full:
        full_major, _, full_minor = sdk_full.partition(".")
        assert full_major == sdk, (sdk_full, sdk)
        if sdk_minor:
            assert int(full_minor or "0") == int(sdk_minor), (sdk_full, sdk_minor)
        sdk_minor = full_minor or "0"
    release = ui.adb("shell", "getprop", "ro.build.version.release").strip()
    fingerprint = ui.adb("shell", "getprop", "ro.build.fingerprint").strip()
    major, _, minor = args.system_image.partition(".")
    assert sdk == major and fingerprint
    if minor:
        assert int(sdk_minor or "0") == int(minor), (sdk, sdk_minor, args.system_image)

    installed = ui.adb("install", "-r", args.apk)
    assert installed.strip().endswith("Success"), installed
    text_targets = launcher_text_targets("GradientIcon")
    ui.adb("shell", "wm", "size", "960x1920")
    ui.adb("shell", "wm", "density", "480")
    ui.adb("shell", "settings", "put", "system", "font_scale", "1.0")
    hierarchy = probe.LiveHierarchy()
    widget_host = probe.CalendarWidgetHost()
    mounted_started = None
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
        mounted_started = time.monotonic()
        mounted = probe.host_snapshot("month", "default", 1.0, "month-mounted", True, alpha=89)
        pid_command = f"pidof {ui.PACKAGE} || true"
        pids = ui.adb("shell", pid_command).split()
        assert len(pids) == 1 and pids[0].isdigit(), pids
        ui.adb("shell", "kill", "-KILL", pids[0])
        probe.running.wait(lambda: not ui.adb("shell", pid_command).strip(), "NoteLS process still alive")
        retained = probe.host_snapshot("month", "default", 1.0, "month-retained", True, retained=True, alpha=89)
        assert retained["widget_id"] == mounted["widget_id"]
        after = ui.adb("shell", pid_command).split()
        (args.output / "provider-process.json").write_text(json.dumps({
            "killed_pid": pids[0], "exit_observed": True, "after_host_inspection": after,
        }, indent=2) + "\n")
        if after:
            events = ui.adb("shell", "logcat", "-b", "events", "-d")
            relevant = [entry for entry in events.splitlines() if ui.PACKAGE in entry]
            (args.output / "provider-process-events.txt").write_text("\n".join(relevant[-100:]) + "\n")
        assert not after, ("Provider restarted during host inspection", after)
        result = {
            "status": "success", "source": args.source, "apk_sha256": apk_sha256,
            "image": args.system_image, "sdk": int(sdk), "sdk_minor": int(sdk_minor or "0"),
            "android_release": release, "build_fingerprint": fingerprint, "reported_sdk_full": sdk_full,
            "cold_launch": True, "text_targets": text_targets, "mounted": mounted, "retained": retained,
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
        initial_path = args.output / "month-mounted.json"
        if mounted_started is not None and initial_path.is_file():
            initial = json.loads(initial_path.read_text())
            if initial["dates"] == 0 and initial["background_alpha"] == 255:
                details = {
                    "initial_widget_id": initial["widget_id"],
                    "initial_elapsed_ms": round((time.monotonic() - mounted_started) * 1000),
                }
                for label, command in {
                    "appwidget": ("shell", "dumpsys", "appwidget"),
                    "broadcasts": ("shell", "dumpsys", "activity", "broadcasts"),
                    "widget-logcat": ("logcat", "-d", "-b", "main", "-b", "system", "-s", "AppWidgetServiceImpl",
                                      "AppWidgetHostView", "RemoteViews", "AndroidRuntime", "CalendarWidget", "ActivityManager"),
                }.items():
                    try:
                        (args.output / f"failure-{label}.txt").write_text(ui.adb(*command))
                    except Exception as diagnostic_error:
                        print(f"Could not collect {label}: {diagnostic_error}")
                try:
                    delayed = probe.host_snapshot("month", "default", 1.0, "diagnostic-delayed", True,
                                                  retained=True, alpha=89)
                    assert delayed["widget_id"] == initial["widget_id"]
                    details.update({"same_widget_ready": True, "late_report": delayed["report"],
                                    "recovered_by_elapsed_ms": round((time.monotonic() - mounted_started) * 1000)})
                    pid_command = f"pidof {ui.PACKAGE} || true"
                    pids = ui.adb("shell", pid_command).split()
                    assert len(pids) == 1 and pids[0].isdigit(), pids
                    ui.adb("shell", "kill", "-KILL", pids[0])
                    probe.running.wait(lambda: not ui.adb("shell", pid_command).strip(), "NoteLS process still alive")
                    retained = probe.host_snapshot("month", "default", 1.0, "diagnostic-retained", True,
                                                   retained=True, alpha=89)
                    assert retained["widget_id"] == initial["widget_id"]
                    assert not ui.adb("shell", pid_command).strip()
                    details["retained_after_recovery"] = retained
                except Exception as diagnostic_error:
                    details["observation_error"] = str(diagnostic_error)
                (args.output / "late-widget-observation.json").write_text(json.dumps(details, indent=2) + "\n")
        raise
    finally:
        widget_host.close()
        if hierarchy.temporary:
            hierarchy.temporary.cleanup()


if __name__ == "__main__":
    main()
