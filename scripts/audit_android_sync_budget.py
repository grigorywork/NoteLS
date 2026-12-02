"""Measure the published Android APK sending a large library to the exact Windows core."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
from threading import Event
import time

import jpype

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import start_notes
from release_subtasks_probe import replace_database
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_workspace_probe import new_id
from windows_port_phone_probe import tap_field


MARKER = "SyncBudgetPeerMarker"
ANDROID_MARKER = "SyncBudgetAndroidMarker"
TITLE_PREFIX = "SyncBudgetNote "
BODY_SIZE = 200_000
BODY = "z" * BODY_SIZE
SUBMIT = "Начать синхронизацию"


def seed(folder, notes, marker=False):
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    start_notes()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    db, remote, target = running.copy_database(folder)
    assert db.execute("PRAGMA user_version").fetchone() == (23,)
    updated = int(time.time() * 1000)
    for index in range(notes):
        running.insert(db, "notes", {"syncId": new_id(), "title": f"{TITLE_PREFIX}{index}",
            "content": BODY, "createdAt": updated, "updatedAt": updated + index})
    if marker:
        running.insert(db, "notes", {"syncId": new_id(), "title": ANDROID_MARKER,
            "content": "Small reverse direction", "createdAt": updated, "updatedAt": updated})
    replace_database(db, target, remote)
    start_notes()


def submit_phone(secret):
    ui.tap_when_ready("Синхронизация")
    ui.tap_when_ready("Ввести код вручную")
    tap_field(ui.wait_for_control(SUBMIT), 0)
    ui.adb("shell", "input", "text", "10.0.2.2")
    form = ui.wait_for_root(ui.PACKAGE, lambda root: any(
        node.get("text") == "10.0.2.2" and ui.bounds(node) for node in root.iter()
    ), description="address entered")
    tap_field(form, 1)
    entered = subprocess.run(["adb", "shell", "input", "text", secret], capture_output=True, timeout=40)
    assert entered.returncode == 0, "Could not enter the fixture pairing key"
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    def enabled(root):
        path = ui.match_path(root, SUBMIT)
        return path and any(node.get("clickable") == "true" and node.get("enabled") == "true"
                            and ui.bounds(node) for node in path)
    ui.wait_for_root(ui.PACKAGE, enabled, description="visible and enabled sync submit button")
    ui.tap_when_ready(SUBMIT)


def exchange(store, listener, secret, accepted):
    load = jpype.JClass
    coroutine = load("kotlinx.coroutines.BuildersKt")
    context = load("kotlin.coroutines.EmptyCoroutineContext").INSTANCE
    function = load("kotlin.jvm.functions.Function2")
    sync = load("com.notessync.desktop.DesktopSyncKt")
    try:
        sock = listener.accept()
    except jpype.JException as error:
        return {"listener_error_type": str(error.getClass().getName())}
    accepted.set()
    try:
        action = jpype.JProxy(function, dict(invoke=lambda _, cont: sync.exchange(store, sock, secret, False, None, None, cont)))
        result = coroutine.runBlocking(context, action)
        return {"received_notes": result.getReceivedNotes(), "received_wire_bytes": result.getBytesReceived()}
    except jpype.JException as error:
        cause = error.getCause()
        return {"peer_error_type": str((cause if cause is not None else error).getClass().getName())}
    finally:
        sock.close()


def crash_details():
    crash = ui.adb("shell", "logcat", "-b", "crash", "-d", "-v", "raw")
    failures = re.split(r"(?m)^FATAL EXCEPTION: .*$", crash)
    matches = [failure for failure in failures if f"Process: {ui.PACKAGE}," in failure]
    if not matches:
        return False, []
    frames = [line.strip() for line in matches[-1].splitlines() if re.fullmatch(
        r"\s*at [\w.$<>]+\([\w.$ :]+\)", line)]
    detail = next((line for line in matches[-1].splitlines()
                  if line.startswith("java.lang.OutOfMemoryError: Failed to allocate ")), None)
    return True, ([detail] + frames[:16]) if detail is not None else []


def verify_storage(folder):
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    db, _, _ = running.copy_database(folder / "verified")
    try:
        return {
            "android_stored_notes": db.execute("SELECT count(*) FROM notes WHERE title LIKE ? AND content=?",
                (TITLE_PREFIX + "%", BODY)).fetchone()[0],
            "android_accepted_reverse_note": db.execute("SELECT count(*) FROM notes WHERE title=?", (MARKER,)).fetchone() == (1,),
            "android_integrity": db.execute("PRAGMA quick_check").fetchone()[0],
        }
    finally:
        db.close()


def measure(pool, folder, count, expect_oom=False, desktop_source=False):
    seed(folder / "android", 0 if desktop_source else count, marker=desktop_source)
    load = jpype.JClass
    path = load("java.nio.file.Path").of(str(folder / "desktop"))
    store = load("com.notessync.desktop.DesktopStore")(path)
    server = None
    accepted = Event()
    peer = None
    observed = set()
    done, failed = "Готово", "Синхронизация не удалась"

    def terminal(root):
        for label in ("Синхронизация", SUBMIT, "Обмен заметками…", "Подключение…", "Меню", done, failed):
            if ui.match_path(root, label) is not None:
                observed.add(label)
        return ui.match_path(root, failed) is not None or (
            ui.match_path(root, done) is not None
            and any("NoteLS Windows" in node.get("text", "") for node in root.iter())
        )

    try:
        commands = load("com.notessync.desktop.WorkspaceCommands")(store)
        fields = load("com.notessync.desktop.EditorFields")()
        commands.saveNote(None, None, None, False, MARKER, "Small reverse direction", None, None, None, fields)
        if desktop_source:
            for index in range(count):
                commands.saveNote(None, None, None, False, f"{TITLE_PREFIX}{index}", BODY, None, None, None, fields)
        address = load("java.net.InetAddress").getByName("127.0.0.1")
        server = load("java.net.ServerSocket")(47383, 1, address)
        server.setSoTimeout(90_000)
        secret = load("com.notessync.app.sync.crypto.PairingSecret").INSTANCE.generate()
        peer = pool.submit(exchange, store, server, secret, accepted)
        submit_phone(secret)
        completion = ui.wait_for_root(ui.PACKAGE, terminal, seconds=90, description="terminal sync result")
        label = failed if ui.match_path(completion, failed) is not None else done
        ui.snapshot(f"sync-{count}", expected_package=ui.PACKAGE, required_text=label)
        result = peer.result(timeout=25)
        stored = list(store.getCurrent().getNotes().values())
        result.update({"phone_result": "error" if label == failed else "completed", "offered_notes": count,
            "windows_stored_notes": sum(note.getTitle().startswith(TITLE_PREFIX) and note.getContent() == BODY for note in stored),
            "windows_received_android_marker": any(note.getTitle() == ANDROID_MARKER for note in stored)})
    except Exception:
        crash_record, details = crash_details()
        diagnosis = {"offered_notes": count, "observed_controls": sorted(observed), "accepted_socket": accepted.is_set(),
            "app_has_process": bool(running.process_id()), "app_crash_record": crash_record, "out_of_memory": details}
        if peer is not None and peer.done():
            diagnosis["peer"] = peer.result()
        (ui.OUT / f"diagnosis-{count}.json").write_text(json.dumps(diagnosis, ensure_ascii=False, indent=2) + "\n")
        if not (expect_oom and accepted.is_set() and details and not diagnosis["app_has_process"]):
            raise
        result = {**diagnosis, "phone_result": "out_of_memory", "windows_stored_notes": store.getCurrent().getNotes().size() - 1}
    finally:
        if server is not None:
            server.close()
        store.close()
    result.update(verify_storage(folder))
    return result


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--memory", action="store_true", help="Reproduce and record the previously observed Android 15 crash")
    parser.add_argument("--optimized", action="store_true", help="Require a successful 170-note sync in both directions")
    parser.add_argument("--driver", type=Path, help="Same-version Linux SQLite driver resources for the Windows package")
    args = parser.parse_args()
    ui.OUT = args.output.resolve()
    ui.OUT.mkdir(exist_ok=True, parents=True)
    desktop_app = Path("published/portable/app")
    desktop_jar, = desktop_app.glob("NoteLS-Desktop-*.jar")
    jars = list(map(str, desktop_app.glob("*.jar")))
    if args.driver:
        jars.append(str(args.driver))
    jpype.startJVM(classpath=jars, convertStrings=True)
    ui.root_device()
    ui.adb("install", "-g", args.apk)
    ui.adb("shell", "logcat", "-b", "crash", "-c")
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    report = {"apk_sha256": sha256(args.apk), "windows_core_sha256": sha256(desktop_jar),
        "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk")), "body_bytes_per_note": BODY_SIZE,
        "heap_growth_limit": ui.adb("shell", "getprop", "dalvik.vm.heapgrowthlimit").strip(),
        "source": "Android client", "cases": []}
    assert not args.memory or report["api"] == 35
    assert not (args.memory and args.optimized)
    if args.optimized:
        with tempfile.TemporaryDirectory(prefix="notels-sync-optimized-") as temp, ThreadPoolExecutor(1) as pool:
            for from_desktop in (False, True):
                source = "windows" if from_desktop else "android"
                ui.OUT = args.output.resolve() / source
                ui.OUT.mkdir(exist_ok=True, parents=True)
                case = measure(pool, Path(temp) / source, 170, desktop_source=from_desktop)
                report["cases"].append({"source": source, **case})
                (args.output / "result.json").write_text(json.dumps(report, indent=2) + "\n")
                assert case["phone_result"] == "completed" and case["android_integrity"] == "ok", case
                assert case["android_stored_notes"] == case["windows_stored_notes"] == 170, case
                assert case["android_accepted_reverse_note"], case
                assert not from_desktop or case["windows_received_android_marker"], case
        return
    counts = (80, 166) if args.memory else (166, 170)
    with tempfile.TemporaryDirectory(prefix="notels-sync-budget-") as temp, ThreadPoolExecutor(1) as pool:
        for count in counts:
            report["cases"].append(measure(pool, Path(temp) / str(count), count, expect_oom=args.memory and count == 166))
            (ui.OUT / "result.json").write_text(json.dumps(report, indent=2) + "\n")
    under, over = report["cases"]
    assert under["phone_result"] == "completed" and under["windows_stored_notes"] == counts[0], under
    expected_error = "out_of_memory" if args.memory else "error"
    assert over["phone_result"] == expected_error and over["windows_stored_notes"] == 0, over
    for result in report["cases"]:
        assert result["android_integrity"] == "ok" and result["android_accepted_reverse_note"], result
        assert result["android_stored_notes"] == result["offered_notes"], result


if __name__ == "__main__":
    main()
