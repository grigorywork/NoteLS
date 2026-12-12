"""Exercise Android fingerprint enrollment and NoteLS entry on a fresh CI emulator."""

import argparse
import hashlib
import json
import re
import shlex
import time
import uuid
import xml.etree.ElementTree as ET
from contextlib import closing
from pathlib import Path

import quick_intent_caller as caller
import release_settings_gc_probe as ui
from calendar_widget_host_probe import CalendarWidgetHost, PACKAGE as WIDGET_HOST
from live_hierarchy_probe import LiveHierarchy
from release_quick_intent_state_probe import package_uid


PIN = "7349"
FINGER = "1"
SYSTEM_UI = "com.android.systemui"
NOTE = "Fingerprint gate fixture"
BOOK = "Fingerprint fixture book"
PRIVATE_NOTE = "Protected notebook fixture"
BOOK_PASSWORD = "NotebookFixture7349"
SHARE_TITLE = "NoteLS share indicator"
SHARE_BODY = "Synthetic text shared into NoteLS"
ENTRY = "Вход в NoteLS"
FINGER_BUTTON = "Разблокировать по отпечатку"
APP_SWITCH = "Вход по отпечатку"
ENABLE_PROMPT = "Включить вход по отпечатку"
DEVICE_CONFIRMATION = "Подтвердите блокировку телефона"
DEVICE_CREDENTIAL = "PIN, графический ключ или пароль"
LEGACY_CONFIRMATION = "Системное подтверждение"
LEGACY_ENROLLMENT = "Для включения входа по отпечатку нужен Android 11 или новее."
CANCEL = "Отмена"
QUICK_INPUT = "Быстрая задача"
NOTEBOOK_ENROLL = "Включить биометрию блокнота"
NOTEBOOK_REVOKE = "Отключить вход по отпечатку"
NOTEBOOK_PASSWORD = "Пароль блокнота"
NOTEBOOK_CONFIRM_PASSWORD = "Подтвердите пароль блокнота"
NOTEBOOK_FINGER_BUTTON = "Открыть по отпечатку"
NOTEBOOK_OPEN = f"Открыть «{BOOK}»"


def visible(root, label):
    path = ui.match_path(root, label)
    return bool(path and ui.bounds(path[-1]))


def visible_fragment(root, label):
    return any(ui.bounds(node) and (label in node.get("text", "") or label in node.get("content-desc", ""))
               for node in root.iter())


def tap_node(node):
    box = ui.bounds(node)
    assert box, node.attrib
    x0, y0, x1, y1 = box
    ui.adb("shell", "input", "tap", (x0 + x1) // 2, (y0 + y1) // 2)


def button(root, label):
    path = ui.match_path(root, label) or ()
    return next((node for node in reversed(path) if node.get("clickable") == "true"
                 and node.get("enabled") == "true" and ui.bounds(node)), None)


def system_button(package, label):
    def find(root):
        return next((node for node in root.iter() if node.get("text", "").casefold() == label.casefold()
                     and node.get("clickable") == "true" and node.get("enabled") == "true" and ui.bounds(node)), None)

    root = ui.wait_for_root(package, lambda root: find(root) is not None, description=label)
    tap_node(find(root))


def fresh_launch(component, *args):
    launched = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/" + component, *args)
    assert re.search(r"(?m)^Status:\s*ok\s*$", launched), launched


def launch_main(clear_above=False):
    flags = "0x34000000" if clear_above else "0x10200000"
    fresh_launch(".launcher.GradientIcon", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                 "-f", flags)


def resolve_package(action, *args):
    result = ui.adb("shell", "cmd", "package", "resolve-activity", "--brief", "-a", action, *args)
    packages = re.findall(r"(?m)^([\w.]+)/[\w.$]+\s*$", result)
    assert len(packages) == 1, result
    return packages[0]


def field_nodes(root, password=False):
    return sorted((node for node in root.iter() if node.get("class") == "android.widget.EditText"
                   and node.get("enabled") == "true" and (node.get("password") == "true") == password
                   and ui.bounds(node)), key=lambda node: ui.bounds(node)[1])


def enter_app_field(value, index=0, password=False):
    root = ui.wait_for_root(ui.PACKAGE, lambda root: len(field_nodes(root, password)) > index,
                            description="editable fixture field")
    tap_node(field_nodes(root, password)[index])
    if password:
        ui.adb("shell", "input", "text", value.replace(" ", "%s"))
        return

    def focused_field(root):
        fields = field_nodes(root)
        return len(fields) > index and fields[index].get("focused") == "true"

    ui.wait_for_root(ui.PACKAGE, focused_field, description="focused editable fixture field")
    # Burst injection can drop a character during Compose and IME startup on a busy emulator.
    for char in value:
        ui.adb("shell", "input", "text", "%s" if char == " " else char)


def new_note(title):
    ui.tap_when_ready("Новая заметка")
    ui.wait_for_control("Заголовок")
    enter_app_field(title)
    ui.wait_for_control(title)
    ui.tap_when_ready("Назад")
    ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, "Новая заметка") and visible(root, title),
                     description="saved note visible in the list")


def protection_settings():
    ui.tap_when_ready("Действия со списком")
    ui.tap_when_ready("Настройки")
    ui.tap("Защита", scroll=True)


def fingerprint_touch():
    assert ui.adb("emu", "finger", "touch", FINGER).strip() == "OK", "Emulator did not accept fingerprint contact"
    time.sleep(.20)
    assert ui.adb("emu", "finger", "remove").strip() == "OK", "Emulator did not release fingerprint contact"


def system_pin_field(root, package):
    field_id = "lockPassword" if package == SYSTEM_UI else "password_entry"
    return next((field for field in field_nodes(root, password=True)
                 if field.get("resource-id") == package + ":id/" + field_id), None)


def confirm_system_pin(root, package):
    field = system_pin_field(root, package)
    assert field is not None, "Missing Android device PIN field"
    tap_node(field)
    ui.adb("shell", "input", "text", PIN)
    ui.adb("shell", "input", "keyevent", "ENTER")


def api28_fingerprint_count():
    report = json.loads(ui.adb("shell", "dumpsys", "fingerprint"))
    assert report["service"] == "Fingerprint Manager", report
    count, = [user["count"] for user in report["prints"] if user["id"] == 0]
    assert type(count) is int and count in (0, 1), count
    return count


def finish_api28_sensor_contacts(budget):
    contacts = 0
    for _ in range(budget):
        if api28_fingerprint_count() == 1:
            break
        dump = ui.adb("shell", "dumpsys", "window", "windows")
        focused = re.search(r"(?m)^\s*mCurrentFocus=Window\{([0-9a-f]+ u0 com\.android\.settings/"
                            r"(?:com\.android\.settings)?\.fingerprint\.FingerprintEnroll(Enrolling|Finish))\}\s*$", dump)
        assert focused is not None, "Android 9 fingerprint enrollment no longer has focus"
        if focused.group(2) == "Finish":
            break
        header = "Window{" + focused.group(1) + "}:"
        windows = re.split(r"(?m)^[ \t]*Window #\d+ ", dump)
        window, = [entry for entry in windows if entry.startswith(header + "\n")]
        assert all(state in window for state in ("mHasSurface=true", "isReadyForDisplay()=true",
                    "mDrawState=HAS_DRAWN", "mLastHidden=false", "isOnScreen=true", "isVisible=true")), (
                        "Android 9 fingerprint enrollment is not drawn", window)
        if contacts == 0:
            (ui.OUT / "api28-enrolling-window.txt").write_text(focused.group(0).strip() + "\n" + window, encoding="utf-8")
        fingerprint_touch()
        contacts += 1
    return contacts


def enroll_in_settings(settings, api):
    # Stock English AOSP Settings. Android 9 uses its fingerprint-specific introduction button.
    done_label = "Fingerprint added"
    sensor_labels = ("Touch the sensor", "Lift, then touch again", "Touch & hold the fingerprint sensor")

    def consent(root):
        if api == 28:
            return next((node for node in root.iter() if node.get("resource-id") == settings + ":id/fingerprint_next_button"
                         and node.get("clickable") == "true" and node.get("enabled") == "true" and ui.bounds(node)), None)
        candidate = button(root, "I agree")
        return candidate if candidate is not None else button(root, "I AGREE")

    def stage(root):
        if visible(root, done_label):
            return "done"
        if system_pin_field(root, settings) is not None:
            return "pin"
        pixel_imprint_intro = visible(root, "Set up Pixel Imprint") or any(
            node.get("resource-id") == settings + ":id/footer_message_2" and "Pixel Imprint" in node.get("text", "")
            for node in root.iter()
        )
        if api == 35 and pixel_imprint_intro and button(root, "MORE") is not None:
            return "more"
        if consent(root) is not None:
            return "consent"
        if any(visible(root, label) for label in sensor_labels):
            return "contact"
        return None

    previous = None
    contacts = 0
    observed_api28_find_sensor = False
    if api == 28:
        assert api28_fingerprint_count() == 0, "The Android 9 fixture must start without enrolled fingerprints"
    for _ in range(24):
        unrecognized = False

        def ready(root):
            nonlocal unrecognized
            current = stage(root)
            if current is None:
                unrecognized = True
                ET.ElementTree(root).write(ui.OUT / "enrollment-unrecognized.xml", encoding="utf-8")
            return current is not None and (current in ("contact", "more") or current != previous)

        description = "official fingerprint enrollment state after " + (previous or "launch")
        try:
            root = ui.wait_for_root(settings, ready, description=description)
        except AssertionError as error:
            if not (observed_api28_find_sensor and not unrecognized and previous == "contact" and
                    str(error).startswith(f"Fresh live control missing: {settings}: {description} (")):
                raise
            # Android 9 can lose accessibility here while Settings Enrolling stays focused and drawn.
            contacts += finish_api28_sensor_contacts(24 - contacts)
            root = ui.wait_for_control(done_label, package=settings)
        previous = stage(root)
        if previous == "done":
            if api == 28:
                assert api28_fingerprint_count() == 1, "Android 9 did not enroll exactly one fingerprint"
            ui.snapshot("01-system-fingerprint-enrolled", expected_package=settings, required_text=done_label)
            system_button(settings, "Done")
            return contacts
        if previous == "pin":
            confirm_system_pin(root, settings)
        elif previous == "more":
            tap_node(button(root, "MORE"))
        elif previous == "consent":
            tap_node(consent(root))
        else:
            if api == 28 and contacts == 0:
                observed_api28_find_sensor = visible(root, "Touch the sensor")
            fingerprint_touch()
            contacts += 1
    raise AssertionError("Android Settings did not complete fingerprint enrollment")


def biometric_prompt(title):
    return ui.wait_for_root(SYSTEM_UI, lambda root: visible(root, title), description="system biometric prompt: " + title)


def close_optional_face_setup(settings):
    def enrollment_returned(root):
        package = root.get("root-package")
        return (package == ui.PACKAGE and visible(root, APP_SWITCH)) or (
            package == settings and visible(root, "Set up Face Unlock")
        )

    root = ui.wait_for_root(None, enrollment_returned, description="NoteLS or optional Pixel face setup after enrollment")
    if root.get("root-package") == settings:
        ui.snapshot("20-optional-face-setup-skipped", expected_package=settings, required_text="Set up Face Unlock")
        # Pixel returns from Face Unlock to the fingerprint introduction on Back. Fingerprint enrollment is complete.
        launch_main(clear_above=True)


def app_switch(root, checked, enabled=True):
    path = ui.match_path(root, APP_SWITCH) or ()
    return next((node for node in reversed(path) if node.get("checkable") == "true"
                 and node.get("checked") == str(checked).lower()
                 and node.get("enabled") == str(enabled).lower()
                 and (not enabled or node.get("clickable") == "true") and ui.bounds(node)), None)


def device_pin_prompt(api, settings, title, artifact):
    def ready(root):
        package = root.get("root-package")
        if api == 35:
            if package != SYSTEM_UI or not visible(root, title):
                return False
            assert not any(node.get("resource-id") == SYSTEM_UI + ":id/button_use_credential" and ui.bounds(node)
                           for node in root.iter()), "Android 15 opened a combined biometric prompt instead of direct PIN"
        elif package not in (settings, SYSTEM_UI):
            return False
        return system_pin_field(root, package) is not None

    root = ui.wait_for_root(None, ready, description="direct Android device PIN field: " + title)
    package = root.get("root-package")
    ui.snapshot(artifact, expected_package=package, required_text=title if api == 35 else None)
    recorded = ET.parse(ui.OUT / (artifact + ".xml")).getroot()
    assert ready(recorded), "Recorded system prompt must still show the PIN field"
    return recorded, package


def pin_keyboard_visible():
    windows = re.split(r"(?m)^  Window #\d+ Window\{", ui.adb("shell", "dumpsys", "window", "windows"))[1:]
    keyboards = [window for window in windows if window.splitlines()[0].endswith(" InputMethod}:")
                 and re.search(r"(?m)^    mDisplayId=0\b", window)]
    assert len(keyboards) <= 1, "Ambiguous default-display input method window"
    if not keyboards:
        return False
    shown, = re.findall(r"(?m)^    isVisible=(true|false)$", keyboards[0])
    return shown == "true"


def cancel_system_pin(root, title, accepts, description):
    def same_prompt(current):
        return (current.get("root-package") == SYSTEM_UI and visible(current, title)
                and system_pin_field(current, SYSTEM_UI) is not None)

    assert same_prompt(root), "Cancellation requires the verified PIN prompt"
    keyboard_was_visible = pin_keyboard_visible()
    back_sent_to_prompt = False
    # The credential view disables its backdrop click handler. Back goes to the IME first.
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")

    def cancelled(current):
        nonlocal back_sent_to_prompt
        if current.get("root-package") == ui.PACKAGE:
            return accepts(current)
        if keyboard_was_visible and not back_sent_to_prompt and same_prompt(current) and not pin_keyboard_visible():
            back_sent_to_prompt = True
            ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
        return False

    return ui.wait_for_root(None, cancelled, description=description)


def enable_app_lock(settings):
    def enabled_switch(checked):
        return ui.wait_for_root(ui.PACKAGE, lambda root: app_switch(root, checked) is not None,
                                description=f"application protection switch checked={checked}")

    for cancel, artifact in ((True, "21-app-lock-credential-before-cancel"), (False, "02-app-lock-enabling")):
        root = enabled_switch(False)
        tap_node(app_switch(root, False))
        pin, package = device_pin_prompt(35, settings, DEVICE_CONFIRMATION, artifact)
        if cancel:
            cancel_system_pin(pin, DEVICE_CONFIRMATION, lambda current: app_switch(current, False) is not None,
                              "application protection switch stays disabled after cancelling device PIN")
            ui.snapshot("22-cancelled-app-lock-still-disabled", expected_package=ui.PACKAGE, required_text=APP_SWITCH)
            recorded = ET.parse(ui.OUT / "22-cancelled-app-lock-still-disabled.xml").getroot()
            assert app_switch(recorded, False) is not None, "Cancelled confirmation must leave protection disabled"
        else:
            confirm_system_pin(pin, package)
            enabled_switch(True)
            ui.snapshot("23-app-lock-enabled-by-device-pin", expected_package=ui.PACKAGE, required_text=APP_SWITCH)
            recorded = ET.parse(ui.OUT / "23-app-lock-enabled-by-device-pin.xml").getroot()
            assert app_switch(recorded, True) is not None, "Verified device PIN must enable protection"


def verify_legacy_app_enrollment_blocked():
    def disabled(root):
        return visible(root, LEGACY_ENROLLMENT) and app_switch(root, False, enabled=False) is not None

    root = ui.wait_for_root(ui.PACKAGE, disabled, description="new application protection disabled on Android 9")
    tap_node(app_switch(root, False, enabled=False))
    ui.snapshot("21-legacy-app-enrollment-blocked", expected_package=ui.PACKAGE, required_text=LEGACY_ENROLLMENT)
    recorded = ET.parse(ui.OUT / "21-legacy-app-enrollment-blocked.xml").getroot()
    assert disabled(recorded), "Android 9 unexpectedly allowed new application fingerprint protection"


def seed_legacy_app_lock(api):
    # Reproduce the single persisted flag from a prior version on this freshly cleared emulator.
    assert api == 28 and ui.PACKAGE == "com.notessync.app"
    assert ui.adb("shell", "getprop", "ro.kernel.qemu").strip() == "1"
    assert ui.adb("shell", "id", "-u").strip() == "0"
    assert ui.adb("shell", "am", "get-current-user").strip() == "0"
    assert api28_fingerprint_count() == 1, "Seeded legacy app lock requires actual Android fingerprint enrollment"
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    assert ui.adb("shell", f"if pidof {ui.PACKAGE} >/dev/null; then exit 1; fi").strip() == ""
    uid = package_uid(ui.adb("shell", "pm", "list", "packages", "-U", ui.PACKAGE), ui.PACKAGE)
    app = f"/data/user/0/{ui.PACKAGE}"
    owner = ui.adb("shell", "stat", "-c", "%u:%g", app).strip()
    assert re.fullmatch(rf"{uid}:\d+", owner), owner
    prefs = app + "/shared_prefs"
    target = prefs + "/application_lock.xml"
    legacy = '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><boolean name="enabled" value="true" /></map>'
    ui.adb("shell", f"set -eu; test ! -e {target}; "
           f"if test ! -d {prefs}; then mkdir -m 700 {prefs}; chown {owner} {prefs}; fi; "
           f"umask 077; printf '%s\\n' {shlex.quote(legacy)} > {target}; "
           f"chown {owner} {target}; restorecon {prefs} {target}")
    written = ET.fromstring(ui.adb("shell", "cat", target))
    assert written.tag == "map" and len(written) == 1 and written[0].tag == "boolean"
    assert written[0].attrib == {"name": "enabled", "value": "true"}


def credential_button(api):
    return DEVICE_CREDENTIAL if api == 35 else LEGACY_CONFIRMATION


def gate_without_auth(artifact, hidden, api):
    def entry_window(root):
        if not visible(root, ENTRY):
            return False
        package = root.get("root-package")
        assert package != SYSTEM_UI, "Locked NoteLS started an unsolicited system authentication prompt"
        return package == ui.PACKAGE and button(root, FINGER_BUTTON) is not None and (
            button(root, credential_button(api)) is not None)

    root = ui.wait_for_root(None, entry_window, description="locked NoteLS with two explicit authentication actions")
    assert all(not visible_fragment(root, label) for label in hidden), "Locked NoteLS exposed content before authentication"
    assert not field_nodes(root), "Locked NoteLS exposed an editor before authentication"
    ui.snapshot(artifact, expected_package=ui.PACKAGE, required_text=ENTRY)
    recorded = ET.parse(ui.OUT / (artifact + ".xml")).getroot()
    assert entry_window(recorded), "Recorded gate was not ready for explicit authentication"
    assert all(not visible_fragment(recorded, label) for label in hidden) and not field_nodes(recorded), "Recorded gate exposed content"


def background_to_launcher(home):
    ui.adb("shell", "input", "keyevent", "HOME")
    ui.wait_for_root(home, lambda root: True, description="Android launcher is in the foreground")


def unlock_gate_with_pin(api, settings, artifact):
    ui.tap_when_ready(credential_button(api))
    pin, package = device_pin_prompt(api, settings, ENTRY, artifact)
    confirm_system_pin(pin, package)


def verify_widget_quick_access(home, api, pid):
    hidden = (NOTE, PRIVATE_NOTE, QUICK_INPUT, "Новая заметка")
    background_to_launcher(home)
    launch_main()
    gate_without_auth("34-main-locked-before-widget", hidden, api)

    nonce = uuid.uuid4().hex
    host_marker = "fixture-host:" + nonce

    def widget_add(root):
        if not visible(root, host_marker):
            return None
        target = button(root, QUICK_INPUT)
        return target if target is not None and target.get("content-desc") == QUICK_INPUT else None

    def quick_window(root):
        package = root.get("root-package")
        if package == SYSTEM_UI:
            assert not (visible(root, ENTRY) or visible(root, DEVICE_CONFIRMATION) or system_pin_field(root, SYSTEM_UI)), (
                "Widget quick task started system authentication")
        if package != ui.PACKAGE:
            return False
        assert not (visible(root, ENTRY) or visible(root, FINGER_BUTTON)), "Widget quick task hit the NoteLS gate"
        assert not any(visible_fragment(root, label) for label in (NOTE, PRIVATE_NOTE)), "Widget exposed main or protected content"
        return True

    def quick_editor(root):
        return visible(root, QUICK_INPUT) and bool(field_nodes(root))

    def reminder_dismiss(root):
        return button(root, "Без напоминания") if visible(root, "Время напоминания") else None

    with closing(CalendarWidgetHost()) as host:
        host.prepare()
        start = ui.adb("shell", "am", "start", "-W", "-n", WIDGET_HOST + "/.HostActivity",
                       "--es", "kind", "compact-quick", "--es", "nonce", nonce)
        assert re.search(r"(?m)^Status:\s*ok\s*$", start), start
        mounted = ui.wait_for_root(WIDGET_HOST, lambda root: widget_add(root) is not None,
                                   description="live mounted Compact widget with quick task")
        host_report = json.loads(ui.adb("shell", "cat", f"/sdcard/Android/data/{WIDGET_HOST}/files/widget-report.json"))
        assert host_report["status"] == "success" and host_report["nonce"] == nonce
        assert host_report["provider"] == ui.PACKAGE + "/" + ui.PACKAGE + ".widget.CompactWidgetProvider"
        assert host_report["widget_id"] > 0
        ui.snapshot("35-compact-widget-quick-task", expected_package=WIDGET_HOST, expected_nonce=nonce)
        tap_node(widget_add(mounted))

        def quick_entry(root):
            return quick_window(root) and (reminder_dismiss(root) is not None or quick_editor(root))

        opened = ui.wait_for_root(None, quick_entry, description="widget quick task opens without authentication")
        dismiss = reminder_dismiss(opened)
        if dismiss is not None:
            tap_node(dismiss)
            ui.wait_for_root(None, lambda root: quick_window(root) and quick_editor(root),
                             description="widget quick editor after optional reminder")
        assert ui.adb("shell", "pidof", "-s", ui.PACKAGE).strip() == pid, "Widget quick task changed the NoteLS process"
        ui.snapshot("36-compact-widget-opened-quick-task", expected_package=ui.PACKAGE, required_text=QUICK_INPUT)

        title = "Widget task " + nonce[:8]
        enter_app_field(title)
        ui.wait_for_root(ui.PACKAGE, lambda root: quick_window(root) and visible(root, "Сохранено")
                         and any(node.get("text") == title for node in field_nodes(root)),
                         description="unique widget quick task saved")
        ui.tap_when_ready("Закрыть")
        ui.wait_for_root(WIDGET_HOST, lambda root: visible(root, host_marker), description="same host after closing quick task")

        launch_main()
        assert ui.adb("shell", "pidof", "-s", ui.PACKAGE).strip() == pid, "Main activity changed the NoteLS process"
        gate_without_auth("37-main-still-locked-after-widget", (*hidden, title), api)
    return {"provider": host_report["provider"], "widget_id": host_report["widget_id"], "nonce": nonce,
            "same_notels_process": True, "main_lock_preserved": True, "saved_task": title}


def verify_app_and_quick_note(home, settings, api, resume_editor):
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    launch_main()
    hidden = (NOTE, "Новая заметка")
    gate_without_auth("03-app-lock-hides-note", hidden, api)
    ui.tap_when_ready(FINGER_BUTTON)
    biometric_prompt(ENTRY)
    system_button(SYSTEM_UI, CANCEL)
    ui.wait_for_control(credential_button(api))
    gate_without_auth("24-main-gate-after-fingerprint-cancel", hidden, api)
    unlock_gate_with_pin(api, settings, "25-main-direct-system-credential")
    ui.snapshot("26-main-unlocked-with-device-pin", expected_package=ui.PACKAGE, required_text=NOTE)

    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    launch_main()
    gate_without_auth("27-main-gate-before-fingerprint", hidden, api)
    ui.tap_when_ready(FINGER_BUTTON)
    biometric_prompt(ENTRY)
    ui.snapshot("04-app-fingerprint-prompt", expected_package=SYSTEM_UI, required_text=ENTRY)
    fingerprint_touch()
    ui.snapshot("05-application-unlocked", expected_package=ui.PACKAGE, required_text=NOTE)

    pid = ui.adb("shell", "pidof", "-s", ui.PACKAGE).strip()
    assert pid.isdecimal(), pid
    if resume_editor:
        ui.tap_when_ready(NOTE)
        ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, NOTE) and visible(root, "Вставить"),
                         description="original note editor is open")
        background_to_launcher(home)
        launch_main()
        assert ui.adb("shell", "pidof", "-s", ui.PACKAGE).strip() == pid, "Editor resumed in a different process"
        gate_without_auth("12-main-editor-hidden-after-background", (NOTE, "Вставить"), api)
        ui.tap_when_ready(FINGER_BUTTON)
        biometric_prompt(ENTRY)
        fingerprint_touch()
        ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, NOTE) and visible(root, "Вставить"),
                         description="previous editor restored only after authentication")
        ui.snapshot("13-main-editor-restored-after-fingerprint", expected_package=ui.PACKAGE, required_text=NOTE)

    background_to_launcher(home)
    fresh_launch(".widget.QuickNoteActivity")
    assert ui.adb("shell", "pidof", "-s", ui.PACKAGE).strip() == pid, "Quick Note must re-lock in the same process"
    gate_without_auth("06-background-quick-note-locked", (QUICK_INPUT, "Сохранить и новая задача", NOTE), api)
    unlock_gate_with_pin(api, settings, "28-quick-note-direct-system-credential")
    ui.snapshot("07-quick-note-unlocked-by-device-pin", expected_package=ui.PACKAGE, required_text=QUICK_INPUT)
    return verify_widget_quick_access(home, api, pid)


def start_notebook_enrollment(settings, artifact, cancel_device_prompt=False):
    ui.tap_when_ready(ENABLE_PROMPT)
    pin, package = device_pin_prompt(35, settings, DEVICE_CONFIRMATION, artifact)
    if cancel_device_prompt:
        cancel_system_pin(pin, DEVICE_CONFIRMATION, lambda current: visible(current, "Действия с блокнотом"),
                          "notebook actions after cancelling device PIN")
        return
    confirm_system_pin(pin, package)
    ui.wait_for_control(NOTEBOOK_CONFIRM_PASSWORD)
    ui.snapshot(artifact + "-notebook-password", expected_package=ui.PACKAGE, required_text=NOTEBOOK_CONFIRM_PASSWORD)
    enter_app_field(BOOK_PASSWORD, password=True)
    ui.tap_when_ready("Подтвердить")
    biometric_prompt(NOTEBOOK_ENROLL)


def assert_notebook_enrollment_disabled(artifact):
    ui.tap_when_ready("Действия с блокнотом")
    ui.snapshot(artifact, expected_package=ui.PACKAGE, required_text=ENABLE_PROMPT)
    recorded = ET.parse(ui.OUT / (artifact + ".xml")).getroot()
    assert button(recorded, ENABLE_PROMPT) is not None and not visible(recorded, NOTEBOOK_REVOKE), (
        "The notebook must not have a biometric binding")
    assert not visible(recorded, NOTEBOOK_CONFIRM_PASSWORD), "Enrollment opened without completing device confirmation"


def relock_notebook(enrolled):
    ui.tap_when_ready("Заблокировать")
    drawer = ui.wait_for_root(ui.PACKAGE, lambda root: button(root, BOOK) is not None,
                              description="the locked notebook row remains actionable")
    tap_node(button(drawer, BOOK))
    root = ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, NOTEBOOK_OPEN) and field_nodes(root, password=True),
                            description="locked notebook still offers its own password")
    assert not visible(root, PRIVATE_NOTE), "Locked notebook exposed its note"
    assert visible(root, NOTEBOOK_FINGER_BUTTON) == enrolled, "Unexpected notebook fingerprint availability"


def unlock_notebook_password():
    enter_app_field(BOOK_PASSWORD, password=True)
    ui.tap_when_ready("Подтвердить")
    ui.wait_for_control(PRIVATE_NOTE)


def verify_notebook(api, settings, cancel_enrollment=False):
    ui.tap_when_ready("Меню")
    ui.tap_when_ready("Новый блокнот")
    ui.wait_for_control("Название")
    enter_app_field(BOOK)
    ui.tap_when_ready("Создать")
    ui.tap_when_ready(BOOK)
    new_note(PRIVATE_NOTE)
    ui.tap_when_ready("Меню")
    ui.tap_when_ready("Все заметки")
    ui.tap_when_ready("Меню")
    ui.tap_when_ready("Действия с блокнотом")
    ui.tap_when_ready("Защитить паролем")
    ui.wait_for_control(NOTEBOOK_PASSWORD)
    enter_app_field(BOOK_PASSWORD, password=True)
    enter_app_field(BOOK_PASSWORD, index=1, password=True)
    ui.tap_when_ready("Сохранить")
    ui.tap_when_ready("Действия с блокнотом")
    if api == 28:
        ui.tap_when_ready(ENABLE_PROMPT)
        ui.snapshot("29-legacy-notebook-enrollment-blocked", expected_package=ui.PACKAGE, required_text=LEGACY_ENROLLMENT)
        ui.tap_when_ready("Меню")
        assert_notebook_enrollment_disabled("30-legacy-notebook-still-disabled")
        relock_notebook(enrolled=False)
        ui.snapshot("31-legacy-notebook-password-gate", expected_package=ui.PACKAGE, required_text=NOTEBOOK_OPEN)
        unlock_notebook_password()
        ui.snapshot("32-legacy-notebook-recovered-by-password", expected_package=ui.PACKAGE, required_text=PRIVATE_NOTE)
        return

    start_notebook_enrollment(settings, "29-notebook-device-credential-before-cancel", cancel_device_prompt=True)
    assert_notebook_enrollment_disabled("30-notebook-device-credential-cancelled")
    start_notebook_enrollment(settings, "31-notebook-device-pin-before-password")
    if cancel_enrollment:
        ui.snapshot("14-notebook-enrollment-before-cancel", expected_package=SYSTEM_UI, required_text=NOTEBOOK_ENROLL)
        system_button(SYSTEM_UI, CANCEL)
        assert_notebook_enrollment_disabled("15-notebook-enrollment-still-disabled")
        start_notebook_enrollment(settings, "32-notebook-device-pin-before-fingerprint")
    ui.snapshot("08-notebook-fingerprint-enrollment", expected_package=SYSTEM_UI, required_text=NOTEBOOK_ENROLL)
    fingerprint_touch()

    ui.tap_when_ready("Действия с блокнотом")
    ui.wait_for_control(NOTEBOOK_REVOKE)
    relock_notebook(enrolled=True)
    ui.snapshot("09-notebook-locked", expected_package=ui.PACKAGE, required_text=NOTEBOOK_FINGER_BUTTON)
    ui.tap_when_ready(NOTEBOOK_FINGER_BUTTON)
    biometric_prompt("Открыть блокнот")
    ui.snapshot("10-notebook-fingerprint-prompt", expected_package=SYSTEM_UI, required_text="Открыть блокнот")
    fingerprint_touch()
    ui.snapshot("11-notebook-unlocked", expected_package=ui.PACKAGE, required_text=PRIVATE_NOTE)

    ui.tap_when_ready("Меню")
    ui.tap_when_ready("Действия с блокнотом")
    relock_notebook(enrolled=True)
    ui.tap_when_ready(NOTEBOOK_FINGER_BUTTON)
    biometric_prompt("Открыть блокнот")
    system_button(SYSTEM_UI, NOTEBOOK_PASSWORD)
    root = ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, NOTEBOOK_OPEN) and field_nodes(root, password=True),
                            description="fingerprint fallback returns to the notebook password")
    assert not visible(root, PRIVATE_NOTE), "Notebook password fallback must keep the content locked"
    unlock_notebook_password()
    ui.snapshot("33-notebook-recovered-by-own-password", expected_package=ui.PACKAGE, required_text=PRIVATE_NOTE)


def verify_locked_share(home, api):
    fixture = caller.CallerFixture()
    fixture.prepare()
    uid = package_uid(ui.adb("shell", "pm", "list", "packages", "-U", caller.PACKAGE), caller.PACKAGE)
    uid_notels = package_uid(ui.adb("shell", "pm", "list", "packages", "-U", ui.PACKAGE), ui.PACKAGE)
    assert uid != uid_notels, "The share caller must run as a separate Android app"
    targets = ui.adb("shell", "cmd", "package", "query-activities", "--brief", "-a", "android.intent.action.SEND",
                     "-c", "android.intent.category.DEFAULT", "-t", "text/plain", ui.PACKAGE)
    components = re.findall(r"com\.notessync\.app/[\w.$]+", targets)
    assert [name.replace("/.", "/" + ui.PACKAGE + ".") for name in components] == [
        ui.PACKAGE + "/" + ui.PACKAGE + ".launcher.GradientIcon"], targets
    chooser = resolve_package("android.intent.action.CHOOSER")
    assert chooser not in (ui.PACKAGE, caller.PACKAGE)

    pid = ui.adb("shell", "pidof", "-s", ui.PACKAGE).strip()
    assert pid.isdecimal(), pid
    background_to_launcher(home)
    nonce = uuid.uuid4().hex
    status = ui.adb("shell", "am", "start", "-W", "-n", caller.PACKAGE + "/.CallerActivity",
                    "--es", "proof_mode", "share", "--es", "proof_nonce", nonce)
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status
    identity = f"Audit caller uid {uid} nonce {nonce}"
    caller_root = ui.wait_for_root(caller.PACKAGE,
        lambda root: visible(root, identity) and button(root, "Share synthetic text") is not None,
        description="fresh separate-UID text share caller")
    ui.snapshot("16-locked-share-caller", expected_package=caller.PACKAGE, required_text=identity)
    tap_node(button(caller_root, "Share synthetic text"))
    chooser_root = ui.wait_for_root(chooser, lambda root: button(root, "NoteLS") is not None,
                                    description="Android chooser with the NoteLS launcher alias")
    ui.snapshot("17-locked-share-chooser", expected_package=chooser, required_text="NoteLS")
    tap_node(button(chooser_root, "NoteLS"))

    gate_without_auth("18-shared-text-hidden-before-fingerprint", (NOTE, SHARE_TITLE, SHARE_BODY, "Вставить"), api)
    assert ui.adb("shell", "pidof", "-s", ui.PACKAGE).strip() == pid, "The share must be held in the existing locked process"
    ui.tap_when_ready(FINGER_BUTTON)
    biometric_prompt(ENTRY)
    fingerprint_touch()
    ui.wait_for_root(ui.PACKAGE, lambda root: visible_fragment(root, SHARE_TITLE) and
                     visible_fragment(root, SHARE_BODY) and visible(root, "Вставить"),
                     description="shared text is delivered to the editor only after authentication")
    ui.snapshot("19-shared-text-in-editor-after-fingerprint", expected_package=ui.PACKAGE, required_text=SHARE_BODY)
    return {"caller_uid": uid, "notels_uid": uid_notels, "chooser_package": chooser}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--notebook", action="store_true",
                        help="Also verify a protected notebook with the platform-supported authentication methods")
    parser.add_argument("--resume-editor", action="store_true", help="Also restore an open editor through the launcher")
    parser.add_argument("--protected-entries-negative", action="store_true",
                        help="Check cancelled notebook enrollment and deferred external text share")
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    ui.root_device()
    api = int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip())
    assert api in (28, 35), "Stock API 28 or 35 CI emulator required"
    assert ui.adb("shell", "am", "get-current-user").strip() == "0", "Disposable primary user required"
    assert "android.hardware.fingerprint" in ui.adb("shell", "pm", "list", "features"), "No virtual fingerprint sensor"
    assert ui.adb("install", "-r", args.apk).strip().endswith("Success")
    assert ui.adb("shell", "pm", "clear", ui.PACKAGE).strip() == "Success"
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    pin_setup = ui.adb("shell", "locksettings", "set-pin", "--user", "0", PIN)
    assert "Pin set to" in pin_setup, "A fresh emulator without an existing screen credential is required"
    failed = False
    share = None
    notebook = args.notebook or args.protected_entries_negative
    try:
        action = "android.settings.BIOMETRIC_ENROLL" if api == 35 else "android.settings.FINGERPRINT_ENROLL"
        settings = resolve_package(action)
        home = resolve_package("android.intent.action.MAIN", "-c", "android.intent.category.HOME")
        assert settings == "com.android.settings" and home not in (ui.PACKAGE, settings, SYSTEM_UI)
        launch_main()
        new_note(NOTE)
        protection_settings()
        if api == 35:
            ui.tap_when_ready("Настроить отпечаток")
        else:
            launched = ui.adb("shell", "am", "start", "-W", "-a", action, "-p", settings)
            assert re.search(r"(?m)^Status:\s*ok\s*$", launched), launched
        contacts = enroll_in_settings(settings, api)
        assert contacts > 0, "Fingerprint enrollment must use the virtual sensor"
        if api == 35:
            close_optional_face_setup(settings)
            enable_app_lock(settings)
            if notebook:
                ui.tap_when_ready("Назад")  # Close the expanded protection section before leaving Settings.
                ui.tap_when_ready("Назад")
                ui.wait_for_control(NOTE)
        else:
            launch_main()
            root = ui.wait_for_root(ui.PACKAGE, lambda root: visible(root, APP_SWITCH) or
                                    visible(root, "Действия со списком"),
                                    description="NoteLS Protection settings or note list after Android enrollment")
            if not visible(root, APP_SWITCH):
                protection_settings()
            assert api28_fingerprint_count() == 1
            verify_legacy_app_enrollment_blocked()
            seed_legacy_app_lock(api)
            if notebook:
                launch_main()
                gate_without_auth("28-legacy-lock-active-before-notebook", (NOTE, "Новая заметка"), api)
                ui.tap_when_ready(FINGER_BUTTON)
                biometric_prompt(ENTRY)
                fingerprint_touch()
                ui.wait_for_control(NOTE)

        if notebook:
            verify_notebook(api, settings, args.protected_entries_negative)
        widget_quick = verify_app_and_quick_note(home, settings, api, args.resume_editor)
        if args.protected_entries_negative:
            share = verify_locked_share(home, api)
    except Exception:
        failed = True
        for name, command in (("activity", ("shell", "dumpsys", "activity", "activities")),
                              ("window", ("shell", "dumpsys", "window", "windows")),
                              ("crash", ("shell", "logcat", "-b", "crash", "-d"))):
            try:
                (ui.OUT / f"failure-{name}.txt").write_text(ui.adb(*command), encoding="utf-8")
            except Exception:
                pass
        try:
            ui.snapshot("fingerprint-failure")
        except Exception:
            pass
        raise
    finally:
        try:
            ui.adb("shell", "am", "force-stop", ui.PACKAGE)
        finally:
            try:
                cleared = ui.adb("shell", "locksettings", "clear", "--user", "0", "--old", PIN)
                assert "Lock credential cleared" in cleared, "Could not clear the disposable emulator PIN"
            except Exception as cleanup:
                if not failed:
                    raise
                (ui.OUT / "failure-cleanup.txt").write_text(str(cleanup) + "\n", encoding="utf-8")
    result = {
        "api": api,
        "apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        "enrollment_contacts": contacts,
        "system_settings_package": settings,
        "application_fingerprint_unlock": True,
        "application_contents_hidden_before_unlock": True,
        "application_startup_requires_explicit_authentication": True,
        "cancelled_fingerprint_keeps_application_locked": True,
        "main_gate_device_pin_unlock": True,
        "application_device_pin_required_before_enabling": api == 35,
        "cancelled_application_device_confirmation_stayed_disabled": api == 35,
        "modern_device_pin_without_fingerprint_detour": api == 35,
        "legacy_new_application_enrollment_blocked": api == 28,
        "legacy_existing_application_lock_fixture": api == 28,
        "quick_note_relocked_in_same_process": True,
        "quick_note_device_pin_fallback": True,
        "widget_quick_task_while_app_locked": widget_quick,
        "main_editor_restored_after_background": args.resume_editor,
        "notebook_fingerprint_enrollment_and_unlock": notebook and api == 35,
        "notebook_device_pin_required_before_enrollment": notebook and api == 35,
        "cancelled_notebook_device_confirmation_stayed_disabled": notebook and api == 35,
        "cancelled_notebook_fingerprint_enrollment_stayed_disabled": args.protected_entries_negative and api == 35,
        "legacy_new_notebook_enrollment_blocked": notebook and api == 28,
        "notebook_password_recovery": notebook,
        "notebook_checked_with_application_lock_enabled": notebook,
        "locked_text_share_delivered_after_authentication": share,
    }
    (ui.OUT / "fingerprint-proof.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
