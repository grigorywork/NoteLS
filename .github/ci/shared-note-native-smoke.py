"""Verify both native text-import entry points in a fresh NoteLS emulator."""
import argparse
import hashlib
import json
import shlex
import tempfile
from pathlib import Path

import release_calendar_typography_probe as probe

SEND = "android.intent.action.SEND"
PROCESS = "android.intent.action.PROCESS_TEXT"
SUBJECT = "Shared calendar article"
SHARED = "Текст из другого приложения\nhttps://example.test/страница"
SELECTION = "Отдельное выделение 😀"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--expected-sha256")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    if args.expected_sha256:
        assert digest == args.expected_sha256
    ui = probe.ui
    probe.OUT = ui.OUT = args.output
    ui.root_device()
    installed = ui.adb("install", "-r", args.apk)
    assert installed.strip().endswith("Success"), installed
    ui.adb("shell", "wm", "size", "960x1920")
    ui.adb("shell", "wm", "density", "480")
    ui.adb("shell", "settings", "put", "system", "font_scale", "1.0")

    def intent(action):
        return ["-a", action, "-c", "android.intent.category.DEFAULT", "-t", "text/plain", "-p", ui.PACKAGE]

    def deliver(action, *extra, warm=False):
        command = ["am", "start", "-W"]
        if warm:
            command.append("--activity-single-top")
        output = ui.adb("shell", shlex.join(command + intent(action) + list(extra)))
        assert "Status: ok" in output and "Error:" not in output, output

    live = probe.LiveHierarchy()
    try:
        live.prepare()
        ui.tree = live.tree
        supported = {ui.PACKAGE + "/.MainActivity", ui.PACKAGE + "/" + ui.PACKAGE + ".MainActivity"}
        for action in (SEND, PROCESS):
            resolution = ui.adb("shell", "cmd", "package", "resolve-activity", "--brief", *intent(action))
            assert any(line.strip() in supported for line in resolution.splitlines()), resolution

        deliver(SEND, "--es", "android.intent.extra.TEXT", SHARED, "--es", "android.intent.extra.SUBJECT", SUBJECT)
        ui.wait_for_control(SUBJECT)
        ui.snapshot("share-editor", expected_package=ui.PACKAGE, required_text="https://example.test/страница")
        deliver(PROCESS, "--es", "android.intent.extra.PROCESS_TEXT", SELECTION,
                "--ez", "android.intent.extra.PROCESS_TEXT_READONLY", "true", warm=True)
        ui.snapshot("selection-editor", expected_package=ui.PACKAGE, required_text=SELECTION)
        ui.tap_when_ready("Назад")
        ui.snapshot("previous-editor-restored", expected_package=ui.PACKAGE, required_text=SUBJECT)
        ui.tap_when_ready("Назад")
        ui.wait_for_control("Строка поиска")
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)

        with tempfile.TemporaryDirectory(prefix="notels-shared-text-db-") as private:
            database, _, _ = probe.running.copy_database(Path(private))
            try:
                written = database.execute("SELECT id, title, content, isTask, notebookId FROM notes ORDER BY id").fetchall()
                assert len(written) == 2, written
                assert len({row[0] for row in written}) == 2
                assert {row[1:] for row in written} == {(SUBJECT, SHARED, 0, None), ("", SELECTION, 0, None)}, written
            finally:
                database.close()
        report = {"apk_sha256": digest, "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()),
                  "share_target": True, "selection_target": True, "independent_saved_notes": len(written)}
        (args.output / "shared-note-result.json").write_text(json.dumps(report, indent=2) + "\n")
        print(json.dumps(report))
    except Exception:
        (args.output / "diagnostic-failure.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
        raise
    finally:
        if live.temporary:
            live.temporary.cleanup()


if __name__ == "__main__":
    main()
