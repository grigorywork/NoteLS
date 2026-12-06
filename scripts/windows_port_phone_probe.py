"""Exchange disposable notes with the signed Android app using its public sync screen."""

import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time

import release_settings_gc_probe as ui


def tap_field(document, field_index):
    entries = [node for node in document.iter()
               if node.get("class") == "android.widget.EditText" and ui.bounds(node)]
    assert len(entries) > field_index, "Expected an editable field"
    field = entries[field_index]
    x1, y1, x2, y2 = ui.bounds(field)
    ui.adb("shell", "input", "tap", (x1 + x2) // 2, (y1 + y2) // 2)


def phone_roundtrip(invite):
    phone_note = "PhoneInteropSynthetic"
    desktop_note = "DesktopInteropSynthetic"
    desktop_name = "NoteLS Linux" if sys.platform.startswith("linux") else "NoteLS Windows"
    ui.tap_when_ready("Новая заметка")
    editor = ui.wait_for_root(ui.PACKAGE, lambda root: any(
        node.get("class") == "android.widget.EditText" and ui.bounds(node) for node in root.iter()
    ), description="new note editor")
    tap_field(editor, 0)
    ui.adb("shell", "input", "text", phone_note)
    ui.wait_for_control(phone_note)
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready("Назад")
    ui.wait_for_control(phone_note)

    ui.tap_when_ready("Синхронизация")
    ui.tap_when_ready("Ввести код вручную")
    form = ui.wait_for_control("Начать синхронизацию")
    tap_field(form, 0)
    ui.adb("shell", "input", "text", "10.0.2.2")
    form = ui.wait_for_root(ui.PACKAGE, lambda root: any(
        node.get("text") == "10.0.2.2" and ui.bounds(node) for node in root.iter()
    ), description="address entered")
    tap_field(form, 1)
    entered = subprocess.run(["adb", "shell", "input", "text", invite], capture_output=True, timeout=40)
    assert entered.returncode == 0, "The pairing key could not be entered"
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.tap_when_ready("Начать синхронизацию")
    ui.wait_for_root(ui.PACKAGE, lambda root: (
        ui.match_path(root, "Готово") is not None
        and any(desktop_name in node.get("text", "") for node in root.iter())
    ), seconds=45, description=f"completed bidirectional exchange with {desktop_name}")
    ui.snapshot("phone-sync-complete", expected_package=ui.PACKAGE, required_text=desktop_name)
    ui.tap_when_ready("ОК")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.wait_for_control(desktop_note)
    ui.snapshot("phone-imported-desktop-task", expected_package=ui.PACKAGE, required_text=desktop_note)
    ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, "DesktopAutoSynthetic") is not None,
                     seconds=45, description="automatically imported desktop task")
    ui.snapshot("phone-imported-automatic-task", expected_package=ui.PACKAGE, required_text="DesktopAutoSynthetic")
    ui.tap_when_ready("Меню")
    ui.tap_when_ready("DesktopInteropWork")
    ui.wait_for_control("DesktopInteropObject")
    ui.tap_when_ready("DesktopInteropObject")
    ui.wait_for_control("В очереди")
    ui.wait_for_control(desktop_note)
    ui.snapshot("phone-imported-desktop-queue", expected_package=ui.PACKAGE, required_text=desktop_note)


def wait_invite(process, path):
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline and process.poll() is None:
        if path.is_file():
            secret = path.read_text().strip()
            if re.fullmatch(r"[0-9a-f]{64}", secret):
                return secret
        time.sleep(.2)
    raise RuntimeError("The desktop test did not publish an invitation")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    assert ui.adb("shell", "getprop", "ro.kernel.qemu").strip() == "1"
    ui.adb("install", "-g", str(args.apk))
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    status = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", status)
    with tempfile.TemporaryDirectory(prefix="notels-interop-") as transient, (output / "desktop-test.log").open("w") as log:
        working = Path(transient)
        with subprocess.Popen(
            ["./gradlew", "-p", "desktop", "androidPeerTest", "--console=plain", "--max-workers=2", "--no-daemon"],
            stdout=log, stderr=subprocess.STDOUT, env={**os.environ, "NOTELS_PEER_EVIDENCE": transient}
        ) as process:
            try:
                phone_roundtrip(wait_invite(process, working / "invite.txt"))
                assert process.wait(timeout=45) == 0, "The desktop peer did not verify its incoming note"
                received = (working / "desktop-roundtrip.txt").read_text()
                assert received == "PhoneInteropSynthetic received by desktop\n"
                (output / "desktop-roundtrip.txt").write_text(received)
                for name in ("trusted-pairing.txt", "automatic-roundtrip.txt"):
                    report = (working / name).read_text()
                    assert report.startswith(("The signed Android peer", "Signed Android and Windows"))
                    (output / name).write_text(report)
            finally:
                if process.poll() is None:
                    process.terminate()
                    try:
                        process.wait(timeout=15)
                    except subprocess.TimeoutExpired:
                        process.kill()


if __name__ == "__main__":
    main()
