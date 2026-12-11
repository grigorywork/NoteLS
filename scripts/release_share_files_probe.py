"""Exercise the system file-share chooser on a disposable Android emulator."""

import argparse
import hashlib
import json
import re
import shlex
import tempfile
import uuid
import xml.etree.ElementTree as ET
from pathlib import Path

import quick_intent_caller as caller
import release_launcher_icon_probe as launcher
import release_running_task_probe as running
import release_settings_gc_probe as ui
from live_hierarchy_probe import LiveHierarchy
from release_quick_intent_state_probe import package_uid
from release_share_table_probe import tap_path


ALIAS = "GradientIcon"
TITLE = "Synthetic mixed share"
BODY = "Synthetic attachments from separate UID"
PDF = "synthetic-plan.pdf"
IMAGE = "synthetic-photo.png"
AUDIO = "synthetic-tone.wav"
BELOW = "synthetic-99999999.bin"
EXACT = "synthetic-100000000.bin"
LIMIT_ERROR = "Файл должен быть меньше 100 МБ."


def resolve_package(action, *args):
    raw = ui.adb("shell", "cmd", "package", "resolve-activity", "--brief", "-a", action, *args)
    matches = re.findall(r"([\w.]+)/[\w.$]+", raw)
    assert matches, raw
    return matches[-1]


def share_targets():
    targets = {}
    for action, mime in (("SEND_MULTIPLE", "*/*"), ("SEND", "application/octet-stream"),
                         ("SEND", "image/png"), ("SEND", "audio/wav"), ("SEND", "application/pdf")):
        raw = ui.adb("shell", "cmd", "package", "query-activities", "--brief", "-a", "android.intent.action." + action,
                     "-c", "android.intent.category.DEFAULT", "-t", shlex.quote(mime), ui.PACKAGE)
        components = re.findall(r"com\.notessync\.app/[\w.$]+", raw)
        normalized = [component.replace("/.", "/" + ui.PACKAGE + ".") for component in components]
        assert normalized == [launcher.expected(ALIAS)], raw
        targets[action + ":" + mime] = normalized[0]
    return targets


def share(mode, chooser, caller_uid):
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    ui.adb("shell", "am", "force-stop", caller.PACKAGE)
    nonce = uuid.uuid4().hex
    status = ui.adb("shell", "am", "start", "-W", "-n", caller.PACKAGE + "/.CallerActivity",
                    "--es", "proof_mode", "share-files-" + mode, "--es", "proof_nonce", nonce)
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status
    root = ui.wait_for_control("Share synthetic files", package=caller.PACKAGE)
    assert ui.match_path(root, f"Audit caller uid {caller_uid} nonce {nonce}"), "Fresh separate foreground caller required"
    ui.snapshot(mode + "-caller", expected_package=caller.PACKAGE, required_text=nonce)
    tap_path(ui.match_path(root, "Share synthetic files"))
    ui.snapshot(mode + "-chooser", expected_package=chooser, required_text="NoteLS")
    root = ui.wait_for_control("NoteLS", package=chooser)
    tap_path(ui.match_path(root, "NoteLS"))


def matching_bounds(root, label, clickable=False):
    path = ui.match_path(root, label) or ()
    if not path:
        return None
    node = next((node for node in reversed(path) if node.get("clickable") == "true"), None) if clickable else path[-1]
    return ui.bounds(node) if node is not None else None


def verify_paperclip():
    ui.tap_when_ready("Вставить")
    ui.snapshot("mixed-paperclip-order", expected_package=ui.PACKAGE, required_text="Прикрепить файл")
    root = ET.parse(ui.OUT / "mixed-paperclip-order.xml").getroot()
    drawing = matching_bounds(root, "Добавить рисунок", clickable=True)
    paperclip = matching_bounds(root, "Прикрепить файл", clickable=True)
    assert drawing and paperclip and drawing[0] == paperclip[0] and abs(drawing[3] - paperclip[1]) <= 1, (drawing, paperclip)
    ui.tap_when_ready("Прикрепить файл")
    picker = resolve_package("android.intent.action.OPEN_DOCUMENT", "-c", "android.intent.category.OPENABLE", "-t", shlex.quote("*/*"))
    assert picker != ui.PACKAGE, "The paperclip must open Android's document picker"
    ui.snapshot("mixed-system-picker", expected_package=picker)
    ui.adb("shell", "input", "keyevent", "BACK")
    ui.wait_for_control("Вставить")
    return {"drawing_px": drawing, "paperclip_px": paperclip, "picker_package": picker}


def show_document(title, name, image=False):
    if image:
        ui.wait_for_root(ui.PACKAGE, lambda root: all(matching_bounds(root, label) for label in (
            "Фото заметки", AUDIO, "Воспроизвести аудио"
        )), description="decoded inline PNG and audio playback control")
        ui.snapshot("mixed-inline-photo-and-audio", expected_package=ui.PACKAGE, required_text=AUDIO)
    root, _, _ = ui.find("Действия с файлом " + name, scroll=True)
    assert matching_bounds(root, name), name
    assert matching_bounds(root, "Открыть", clickable=True), "The inline document must expose its open action"
    ui.snapshot(title, expected_package=ui.PACKAGE, required_text=name)


def file_size(path):
    return int(ui.adb("shell", "stat", "-c", "%s", path).strip())


def verify_storage(schema_path):
    schema = json.loads(schema_path.read_bytes())["database"]
    assert schema["version"] in (25, 26) and re.fullmatch(r"[0-9a-f]{32}", schema["identityHash"])
    with tempfile.TemporaryDirectory(prefix="notels-share-files-db-") as temp:
        connection, _, _ = running.copy_database(Path(temp))
        try:
            assert connection.execute("PRAGMA user_version").fetchone() == (schema["version"],)
            identity, = connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone()
            assert identity == schema["identityHash"], (identity, schema["identityHash"])
            notes = connection.execute("SELECT title,content FROM notes WHERE isDeleted=0 ORDER BY id").fetchall()
            rows = connection.execute("""
                SELECT n.title, a.displayName, a.mimeType, a.sizeBytes, a.filePath, a.syncId
                FROM attachments a JOIN notes n ON n.id=a.noteId ORDER BY a.id
            """).fetchall()
        finally:
            connection.close()
    assert notes == [(TITLE, BODY), (BELOW, "")], notes
    assert [(title, name, mime) for title, name, mime, *_ in rows] == [
        (TITLE, PDF, "application/pdf"), (TITLE, IMAGE, "image/png"), (TITLE, AUDIO, "audio/wav"),
        (BELOW, BELOW, "application/octet-stream"),
    ], rows
    copies = []
    attachment_directory = None
    caller_directory = f"/data/user/0/{caller.PACKAGE}/cache/syntheticfiles"
    for title, name, mime, recorded, path, sync_id in rows:
        assert str(uuid.UUID(sync_id)) == sync_id
        assert re.fullmatch(rf"/data/(?:user/0|data)/{re.escape(ui.PACKAGE)}/files/attachments/{sync_id}", path), path
        assert attachment_directory is None or attachment_directory == str(Path(path).parent)
        attachment_directory = str(Path(path).parent)
        source = f"{caller_directory}/{name}"
        expected = file_size(source)
        actual = file_size(path)
        assert actual == expected == recorded and 0 < actual < 100_000_000, (name, expected, actual, recorded)
        if name == BELOW:
            assert actual == 99_999_999
        else:
            source_digest = ui.adb("shell", "sha256sum", source).split()[0]
            actual_digest = ui.adb("shell", "sha256sum", path).split()[0]
            assert actual_digest == source_digest and re.fullmatch(r"[0-9a-f]{64}", actual_digest), name
        copies.append({"note": title, "name": name, "mime": mime, "bytes_in_room": recorded, "bytes_on_disk": actual})
    assert file_size(f"{caller_directory}/{EXACT}") == 100_000_000
    assert sorted(ui.adb("shell", "ls", "-1", attachment_directory).splitlines()) == sorted(row[-1] for row in rows), (
        "Storage must have exactly the committed attachments, with no pending or rejected file"
    )
    return {"room_identity_hash": identity, "attachments": copies, "exact_limit_bytes_rejected": 100_000_000}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--schema-json", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    assert api in (28, 35), api
    assert ui.adb("install", "-r", args.apk).strip().endswith("Success")
    assert ui.adb("shell", "pm", "clear", ui.PACKAGE).strip().endswith("Success")
    hierarchy = LiveHierarchy()
    fixture = caller.CallerFixture()
    try:
        hierarchy.prepare()
        ui.tree = hierarchy.tree
        fixture.prepare()
        uid = package_uid(ui.adb("shell", "pm", "list", "packages", "-U", caller.PACKAGE), caller.PACKAGE)
        note_uid = package_uid(ui.adb("shell", "pm", "list", "packages", "-U", ui.PACKAGE), ui.PACKAGE)
        assert uid != note_uid
        launcher.wait_launcher(ALIAS)
        targets = share_targets()
        chooser = resolve_package("android.intent.action.CHOOSER")

        share("mixed", chooser, uid)
        show_document("mixed-inline-pdf", PDF, image=True)
        paperclip = verify_paperclip()
        ui.tap_when_ready("Назад")
        ui.wait_for_control("Новая заметка")

        share("below", chooser, uid)
        show_document("below-inline-document", BELOW)
        ui.tap_when_ready("Назад")
        ui.wait_for_control("Новая заметка")

        share("exact", chooser, uid)
        ui.snapshot("exact-rejected", expected_package=ui.PACKAGE, required_text=LIMIT_ERROR)
        ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        result = {
            "status": "actual_emulator_debug_success_NOT_signed_release_gate",
            "api": api,
            "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
            "room_schema_sha256": hashlib.sha256(args.schema_json.read_bytes()).hexdigest(),
            "caller_uid": uid,
            "notels_uid": note_uid,
            "chooser_package": chooser,
            "share_targets": targets,
            "paperclip": paperclip,
            **verify_storage(args.schema_json),
        }
        (ui.OUT / "result.json").write_text(json.dumps(result, indent=2) + "\n")
    except Exception:
        try:
            ui.snapshot("failure")
        except Exception:
            pass
        raise
    finally:
        if fixture.temporary:
            fixture.temporary.cleanup()
        if hierarchy.temporary:
            hierarchy.temporary.cleanup()


if __name__ == "__main__":
    main()
