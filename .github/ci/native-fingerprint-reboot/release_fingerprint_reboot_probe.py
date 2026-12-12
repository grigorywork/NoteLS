"""Verify signed NoteLS's actual API 35 startup gate after a disposable emulator reboot."""

import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
import uuid
import xml.etree.ElementTree as ET

PACKAGE = "com.notessync.app"
SYSTEM_UI = "com.android.systemui"
PIN = "7349"
NOTE = "Reboot gate fixture"
GATE = "Вход в NoteLS"
FINGERPRINT = "Разблокировать по отпечатку"
CREDENTIAL = "PIN, графический ключ или пароль"
OPT_IN = "Подтвердите блокировку телефона"
EXPECTED_INSTALLER_CERT = "c94bdfcf4d5a4ce0cfa51809707bf94f9034b1a1a47cd89a2a13e9577845661c"
LOCK_PREF = f"/data/user/0/{PACKAGE}/shared_prefs/application_lock.xml"
LIVE_SCRIPTS = (
    "release_fingerprint_probe.py", "release_settings_gc_probe.py",
    "live_hierarchy_probe.py", "release_running_task_probe.py",
    "release_quick_intent_state_probe.py", "quick_intent_caller.py",
)


def sha(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def adb_boot(*args, timeout=8):
    return subprocess.check_output(["adb", *args], text=True, stderr=subprocess.STDOUT,
                                   timeout=timeout).strip()


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def bind_inputs(args):
    evidence = args.evidence.resolve()
    private = args.private_input.resolve()
    assert not private.is_relative_to(evidence) and not evidence.is_relative_to(private)
    bound = json.loads((evidence / "input.json").read_text(encoding="utf-8"))
    assert bound["status"] == "independent_input_verified_NOT_runtime_pass"
    assert bound["package"] == PACKAGE and bound["non_debuggable"] is True and bound["room_version"] == 26
    assert bound["certificate_sha256"] == EXPECTED_INSTALLER_CERT
    assert all(int(bound[key]) > 0 for key in ("signed_run_id", "artifact_id", "full_run_id"))
    assert re.fullmatch(r"[0-9a-f]{40}", bound["source"])
    assert re.fullmatch(r"[0-9a-f]{32}", bound["room_identity"])
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True, cwd=args.repository).strip()
    assert bound["source"] == head
    assert Path(bound["apk"]).name == bound["apk"]
    apk = private / "checked" / bound["apk"]
    assert sha(apk) == bound["apk_sha256"]
    schema = private / "checked" / "room-schema.json"
    assert sha(schema) == bound["room_schema_sha256"]
    assert json.loads(schema.read_text(encoding="utf-8"))["database"]["identityHash"] == bound["room_identity"]
    scripts = args.repository.resolve() / "scripts"
    script_hashes = {}
    for name in LIVE_SCRIPTS:
        tracked = subprocess.check_output(["git", "show", f"HEAD:scripts/{name}"], cwd=args.repository)
        assert (scripts / name).read_bytes() == tracked, f"Probe helper differs from release source: {name}"
        script_hashes[name] = hashlib.sha256(tracked).hexdigest()
    return bound, apk, scripts, script_hashes


def identity(ui):
    serial = ui.adb("get-serialno").strip()
    assert re.fullmatch(r"emulator-[0-9]+", serial), serial
    assert ui.adb("shell", "getprop", "ro.kernel.qemu").strip() == "1"
    assert ui.adb("shell", "getprop", "ro.build.version.sdk").strip() == "35"
    assert ui.adb("shell", "am", "get-current-user").strip() == "0"
    assert ui.adb("shell", "id", "-u").strip() == "0"
    image = ui.adb("shell", "getprop", "ro.build.fingerprint").strip()
    assert image and "sdk_gphone" in image and image.startswith("google/"), image
    return {"serial": serial, "api": 35, "android_user": 0, "uid": 0, "android_build": image}


def user_state():
    state = adb_boot("shell", "am", "get-started-user-state", "0")
    assert state in ("RUNNING_LOCKED", "RUNNING_UNLOCKING", "RUNNING_UNLOCKED"), state
    return state


def boot_id():
    raw = adb_boot("shell", "cat", "/proc/sys/kernel/random/boot_id")
    value = uuid.UUID(raw)
    assert value.int != 0 and str(value) == raw, raw
    return raw


def wait_for_emulated_storage():
    # FBE state can change before the emulated storage mount becomes visible to the live helper.
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        result = subprocess.run(["adb", "shell", "test", "-d", "/storage/emulated/0/Android/data"],
                                capture_output=True, text=True, timeout=8)
        if result.returncode == 0:
            return
        assert result.returncode == 1 and not result.stderr, result.stderr
        time.sleep(.2)
    raise AssertionError("Credential-encrypted emulated storage is unavailable after system first unlock")


def await_reboot(ui, previous_boot, original_device):
    ui.adb("reboot")
    deadline = time.monotonic() + 180  # Separate from the existing 15s live UI transition budget.
    while time.monotonic() < deadline:
        try:
            same = boot_id() == previous_boot
            if not same and adb_boot("shell", "getprop", "sys.boot_completed") == "1":
                break
        except subprocess.CalledProcessError as error:
            # adbd can disconnect between two adjacent reads during a real kernel reboot.
            if not re.search(r"device offline|device .* not found|no devices/emulators found|closed|connection reset",
                             error.output, re.I):
                raise
        except subprocess.TimeoutExpired:
            pass
        time.sleep(1)
    else:
        raise AssertionError("No different kernel boot ID and completed framework boot within 180 seconds")
    ui.root_device()
    assert identity(ui) == original_device, "ADB returned a different emulator after reboot"
    current = boot_id()
    assert current != previous_boot
    assert user_state() == "RUNNING_LOCKED", "Device user must require first unlock after this reboot"
    return current


def installed_apk_identity(ui, expected_digest, expected_size):
    installed = ui.adb("shell", "pm", "path", "--user", "0", PACKAGE).strip()
    match = re.fullmatch(r"package:(/data/app/[A-Za-z0-9._~+=/-]+/base\.apk)", installed)
    assert match, installed
    path = match.group(1)
    checksum = ui.adb("shell", "/system/bin/toybox", "sha256sum", path).strip()
    match = re.fullmatch(r"([0-9a-f]{64})  " + re.escape(path), checksum)
    assert match, f"Invalid installed APK checksum output: {checksum!r}"
    digest = match.group(1)
    raw_size = ui.adb("shell", "/system/bin/toybox", "stat", "-c", "%s", path).strip()
    assert re.fullmatch(r"[1-9][0-9]*", raw_size), f"Invalid installed APK size: {raw_size!r}"
    size = int(raw_size)
    assert digest == expected_digest and size == expected_size, (
        f"Installed APK identity {digest} ({size} bytes) differs from verified input "
        f"{expected_digest} ({expected_size} bytes)")
    return digest, size


def enabled_on_disk(ui):
    prefs = ET.fromstring(ui.adb("shell", "cat", LOCK_PREF))
    flags = prefs.findall("./boolean[@name='enabled']")
    assert len(flags) == 1 and flags[0].get("value") == "true", "App lock was not durably enabled"


def has_resource(root, ui, name, *, clickable=False):
    nodes = [node for node in root.iter("node") if node.get("package") == SYSTEM_UI
             and node.get("resource-id") == f"{SYSTEM_UI}:id/{name}" and ui.bounds(node)
             and (not clickable or (node.get("clickable") == node.get("enabled") == "true"))]
    assert len(nodes) <= 1, f"Ambiguous SystemUI resource: {name}"
    return nodes[0] if nodes else None


def direct_credential(fingerprint, ui, title):
    def ready(root):
        if root.get("root-package") != SYSTEM_UI:
            return False
        assert has_resource(root, ui, "button_use_credential") is None, "Credential button presented a biometric chooser"
        return (fingerprint.visible(root, title) and fingerprint.system_pin_field(root, SYSTEM_UI) is not None)
    return ui.wait_for_root(None, ready, description="direct SystemUI PIN field for " + title)


def wait_choice(fingerprint, ui):
    def ready(root):
        if root.get("root-package") == SYSTEM_UI:
            assert not fingerprint.visible(root, GATE), "NoteLS automatically opened a system authentication prompt"
        if root.get("root-package") != PACKAGE or not fingerprint.visible(root, GATE):
            return False
        assert not fingerprint.visible_fragment(root, NOTE) and not fingerprint.field_nodes(root), "Locked NoteLS exposed the fixture"
        return all(fingerprint.button(root, label) is not None for label in (FINGERPRINT, CREDENTIAL))
    return ui.wait_for_root(None, ready, description="NoteLS presents both manual choices and conceals the fixture")


def wait_for_keyguard_hierarchy(ui, output, phase, ready):
    # The usual live helper uses credential-encrypted storage. The shell dump writes a fresh
    # file under /data/local/tmp, and Android's dump command can report idle/null-root errors with exit 0.
    transient = {"ERROR: could not get idle state.", "ERROR: null root node returned by UiTestAutomationBridge."}
    deadline = time.monotonic() + 15
    last_message = ""
    last_root = None
    try:
        while (remaining := deadline - time.monotonic()) > 0:
            remote = f"/data/local/tmp/notels-keyguard-{uuid.uuid4().hex}.xml"
            try:
                last_message = adb_boot("shell", "uiautomator", "dump", remote, timeout=remaining)
                if last_message not in transient:
                    assert f"UI hierchary dumped to: {remote}" in last_message.splitlines(), last_message
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        break
                    root = ET.fromstring(adb_boot("shell", "cat", remote, timeout=min(8, remaining)))
                    assert root.tag == "hierarchy" and len(root) == 1 and root[0].tag == "node", (
                        "Invalid fresh pre-unlock hierarchy")
                    last_root = root
                    if root[0].get("package") == SYSTEM_UI and ready(root):
                        return root
            finally:
                ui.adb("shell", "rm", "-f", remote)
            time.sleep(.2)
        raise AssertionError(f"Keyguard {phase} did not become ready within 15 seconds")
    except (AssertionError, ET.ParseError, subprocess.SubprocessError) as error:
        (output / f"failure-keyguard-{phase}-capture.txt").write_text(
            f"{error}\n{last_message}\n", encoding="utf-8")
        if last_root is not None:
            ET.ElementTree(last_root).write(output / f"failure-keyguard-{phase}.xml", encoding="utf-8")
        raise


def locked_screen(root, ui):
    screen = has_resource(root, ui, "keyguard_root_view")
    if screen is None:
        return False
    icon = has_resource(screen, ui, "device_entry_icon_view")
    if icon is None:
        return False
    image = has_resource(icon, ui, "device_entry_icon_fg")
    return image is not None and image.get("content-desc") == "Device locked"


def keyguard_keypad(root, ui):
    entry = has_resource(root, ui, "pinEntry")
    if entry is None or entry.get("enabled") != "true":
        return None
    keys = {digit: has_resource(root, ui, "key" + digit, clickable=True) for digit in "0123456789"}
    confirm = has_resource(root, ui, "key_enter", clickable=True)
    if confirm is None or any(node is None for node in keys.values()):
        return None
    return keys, confirm


def first_system_unlock(fingerprint, ui, output):
    def keypad_ready(tree):
        return keyguard_keypad(tree, ui) is not None

    def awake(tree):
        if has_resource(tree, ui, "pinEntry") is not None:
            return keypad_ready(tree)
        return locked_screen(tree, ui)

    assert user_state() == "RUNNING_LOCKED"
    ui.adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    root = wait_for_keyguard_hierarchy(ui, output, "wake", awake)
    requested_challenge = not keypad_ready(root)
    if requested_challenge:
        before_request = user_state()
        assert before_request == "RUNNING_LOCKED"
        ET.ElementTree(root).write(output / "00-system-lockscreen-before-challenge.xml", encoding="utf-8")
        # Android 15 WindowManagerShellCommand documents this as requesting authentication when required.
        result = ui.adb("shell", "wm", "dismiss-keyguard").strip()
        assert not result, result
        after_request = user_state()
        write_json(output / "00-system-keyguard-challenge.json", {
            "request": "wm dismiss-keyguard", "user_before_request": before_request,
            "user_after_request": after_request,
        })
        assert after_request == "RUNNING_LOCKED", "Keyguard request must leave the user locked"
        root = wait_for_keyguard_hierarchy(ui, output, "keypad", keypad_ready)

    keys, confirm = keyguard_keypad(root, ui)
    assert user_state() == "RUNNING_LOCKED"
    ET.ElementTree(root).write(output / "01-system-first-unlock-before-pin.xml", encoding="utf-8")
    (output / "01-system-first-unlock-before-pin.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
    # Real onscreen keypad only. The fixture PIN is never recorded as an app setting or passed to a shell unlock command here.
    assert user_state() == "RUNNING_LOCKED", "System PIN must be entered while the user is still locked"
    for key in PIN:
        fingerprint.tap_node(keys[key])
    fingerprint.tap_node(confirm)
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        if user_state() == "RUNNING_UNLOCKED":
            return requested_challenge
        time.sleep(.2)
    raise AssertionError("The user's credential-protected storage did not unlock from the real keyguard keypad")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repository", type=Path, required=True)
    parser.add_argument("--private-input", type=Path, required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()
    bound, apk, scripts, script_hashes = bind_inputs(args)
    os.environ.pop("GH_TOKEN", None)
    sys.path.insert(0, str(scripts))
    import release_fingerprint_probe as fingerprint
    import release_settings_gc_probe as ui
    import release_running_task_probe as running
    from live_hierarchy_probe import LiveHierarchy

    ui.OUT = args.evidence.resolve() / "reboot-probe"
    ui.OUT.mkdir()
    ui.root_device()
    device = identity(ui)
    assert user_state() == "RUNNING_UNLOCKED"
    assert f"package:{PACKAGE}" not in ui.adb("shell", "pm", "list", "packages", "--user", "0", PACKAGE).splitlines()
    assert "android.hardware.fingerprint" in ui.adb("shell", "pm", "list", "features")
    apk_size = apk.stat().st_size
    assert ui.adb("install", apk).strip().endswith("Success")
    installed_before_digest, installed_before_size = installed_apk_identity(ui, bound["apk_sha256"], apk_size)
    proof = {**device, "source": bound["source"], "signed_run_id": bound["signed_run_id"],
             "artifact_id": bound["artifact_id"], "full_run_id": bound["full_run_id"],
             "certificate_sha256": bound["certificate_sha256"], "apk_sha256": bound["apk_sha256"],
             "apk_size_bytes": apk_size, "installed_before_sha256": installed_before_digest,
             "installed_before_size_bytes": installed_before_size, "helper_source_sha256": script_hashes,
             "probe_sha256": sha(Path(__file__)), "boot_id_before": boot_id()}
    write_json(ui.OUT / "run-intent.json", {**proof, "status": "attempt_not_completed"})
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    assert PIN == fingerprint.PIN
    assert "Pin set to" in ui.adb("shell", "locksettings", "set-pin", "--user", "0", PIN)
    try:
        settings = fingerprint.resolve_package("android.settings.BIOMETRIC_ENROLL")
        home = fingerprint.resolve_package("android.intent.action.MAIN", "-c", "android.intent.category.HOME")
        assert settings == "com.android.settings" and home not in (PACKAGE, settings, SYSTEM_UI)
        fingerprint.launch_main()
        fingerprint.new_note(NOTE)
        fingerprint.protection_settings()
        ui.tap_when_ready("Настроить отпечаток")
        proof["enrollment_contacts"] = fingerprint.enroll_in_settings(settings, 35)
        assert proof["enrollment_contacts"] > 0
        fingerprint.close_optional_face_setup(settings)
        root = ui.wait_for_root(PACKAGE, lambda root: fingerprint.app_switch(root, False) is not None,
                                description="enrolled fingerprint with NoteLS protection disabled")
        fingerprint.tap_node(fingerprint.app_switch(root, False))
        pin_screen = direct_credential(fingerprint, ui, OPT_IN)
        fingerprint.confirm_system_pin(pin_screen, SYSTEM_UI)
        ui.wait_for_root(PACKAGE, lambda root: fingerprint.app_switch(root, True) is not None,
                         description="lock enabled through credential-only opt-in")
        enabled_on_disk(ui)
        ui.tap_when_ready("Назад")  # Protection section.
        ui.tap_when_ready("Назад")  # Settings.
        ui.wait_for_control(NOTE)

        proof["boot_id_after"] = await_reboot(ui, proof["boot_id_before"], device)
        proof["post_boot_before_pin"] = user_state()
        write_json(ui.OUT / "reboot-observed.json", proof)
        proof["system_pin_prompt_requested_via_window_manager"] = first_system_unlock(fingerprint, ui, ui.OUT)
        proof["post_boot_after_pin"] = user_state()
        write_json(ui.OUT / "system-first-unlock-observed.json", proof)
        # Wait for launcher and credential-encrypted external app storage before resuming the normal live helper.
        wait_for_emulated_storage()
        ui.wait_for_root(home, lambda root: True, description="launcher after genuine system first unlock")
        assert boot_id() == proof["boot_id_after"]
        installed_after_digest, installed_after_size = installed_apk_identity(ui, bound["apk_sha256"], apk_size)
        proof.update(installed_after_sha256=installed_after_digest, installed_after_size_bytes=installed_after_size)
        enabled_on_disk(ui)

        fingerprint.launch_main()
        choice = wait_choice(fingerprint, ui)
        ui.snapshot("02-notels-manual-choice", expected_package=PACKAGE, required_text=GATE)
        fingerprint.tap_node(fingerprint.button(choice, CREDENTIAL))
        pin_screen, _ = fingerprint.device_pin_prompt(35, settings, GATE, "03-notels-direct-device-pin")
        fingerprint.cancel_system_pin(pin_screen, GATE, lambda root: fingerprint.visible(root, GATE),
                                      "NoteLS lock gate after cancelling device PIN")
        choice = wait_choice(fingerprint, ui)
        ui.snapshot("04-notels-still-locked-after-cancel", expected_package=PACKAGE, required_text=GATE)
        fingerprint.tap_node(fingerprint.button(choice, CREDENTIAL))
        fingerprint.confirm_system_pin(direct_credential(fingerprint, ui, GATE), SYSTEM_UI)
        ui.snapshot("05-notels-note-after-device-pin", expected_package=PACKAGE, required_text=NOTE)
        assert boot_id() == proof["boot_id_after"]

        ui.adb("shell", "am", "force-stop", PACKAGE)
        with TemporaryDirectory(prefix="notels-fingerprint-reboot-db-") as scratch:
            connection, _, _ = running.copy_database(Path(scratch))
            with closing(connection):
                assert connection.execute("PRAGMA user_version").fetchone() == (26,)
                assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (bound["room_identity"],)
                assert connection.execute("SELECT COUNT(*) FROM notes WHERE title=?", (NOTE,)).fetchone() == (1,)
        assert "Lock credential cleared" in ui.adb("shell", "locksettings", "clear", "--user", "0", "--old", PIN)
    except Exception:
        # Only this disposable run's diagnostics are captured. Never log input text or dump app data.
        try:
            (ui.OUT / "failure-window.txt").write_text(ui.adb("shell", "dumpsys", "window", "windows"), encoding="utf-8")
            (ui.OUT / "failure-display.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
        except (subprocess.SubprocessError, OSError):
            pass
        raise
    proof.update(status="exact_signed_api35_first_boot_credential_verified", runtime_room_version=26,
                 runtime_room_identity=bound["room_identity"], notels_credential_cancel_kept_lock=True,
                 notels_credential_success_revealed_fixture=True)
    write_json(ui.OUT / "fingerprint-reboot-proof.json", proof)


if __name__ == "__main__":
    main()
