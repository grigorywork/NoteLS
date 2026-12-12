"""Verify the shipped APK and its month widget on one disposable Android system image."""

import argparse
import datetime
import hashlib
import json
import re
import subprocess
import tempfile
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
    parser.add_argument("--schema", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    ui = probe.ui
    probe.OUT = ui.OUT = args.output
    apk_sha256 = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert apk_sha256 == args.expected_sha256
    schema_bytes = args.schema.read_bytes()
    schema = json.loads(schema_bytes)["database"]
    room_version = schema["version"]
    room_identity = schema["identityHash"]
    assert isinstance(room_version, int) and room_version >= 24 and re.fullmatch(r"[0-9a-f]{32}", room_identity)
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
    package_path, = ui.adb("shell", "pm", "path", ui.PACKAGE).splitlines()
    assert re.fullmatch(r"package:/data/app/[A-Za-z0-9_.~=/+-]+/base\.apk", package_path)
    installed_path = package_path.removeprefix("package:")
    installed_bytes = int(ui.adb("shell", "/system/bin/toybox", "stat", "-c", "%s", installed_path))
    installed_sha256, hashed_path = ui.adb("shell", "/system/bin/toybox", "sha256sum", installed_path).split()
    assert installed_bytes == args.apk.stat().st_size and hashed_path == installed_path and installed_sha256 == apk_sha256
    (args.output / "installed-input.json").write_text(json.dumps({
        "source": args.source, "image": args.system_image,
        "installed_apk_sha256": installed_sha256, "installed_apk_bytes": installed_bytes,
    }, indent=2) + "\n")
    text_targets = launcher_text_targets("GradientIcon")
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
            assert connection.execute("PRAGMA user_version").fetchone() == (room_version,)
            assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (room_identity,)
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
        pids_after_retained = ui.adb("shell", pid_command).split()
        process_report = {
            "killed_pid": int(pids[0]), "process_absent_before_retained_capture": True,
            "pids_after_retained_capture": pids_after_retained,
        }
        (args.output / "process-lifecycle.json").write_text(json.dumps(process_report, indent=2) + "\n")
        try:
            events = ui.adb("logcat", "-b", "events", "-b", "system", "-d", "-v", "threadtime").splitlines()
            relevant = [line for line in events if ui.PACKAGE in line and
                        re.search(r"\b(?:am_proc_start|am_proc_died|am_kill|ActivityManager|ActivityTaskManager)\b", line)]
        except subprocess.SubprocessError as error:
            relevant = [str(error)]
        (args.output / "process-lifecycle-log.txt").write_text("\n".join(relevant) + "\n")
        assert not pids_after_retained, process_report
        result = {
            "status": "success", "source": args.source, "apk_sha256": apk_sha256,
            "installed_apk_sha256": installed_sha256, "installed_apk_bytes": installed_bytes,
            "image": args.system_image, "sdk": int(sdk), "sdk_minor": int(sdk_minor or "0"),
            "android_release": release, "build_fingerprint": fingerprint, "reported_sdk_full": sdk_full,
            "cold_launch": True, "text_targets": text_targets, "mounted": mounted, "retained": retained,
            "room_version": room_version, "room_identity": room_identity,
            "room_schema_sha256": hashlib.sha256(schema_bytes).hexdigest(),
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
        raise
    finally:
        widget_host.close()
        if hierarchy.temporary:
            hierarchy.temporary.cleanup()


if __name__ == "__main__":
    main()
