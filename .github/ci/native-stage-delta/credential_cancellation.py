"""Cancel the Android 15 device-credential prompt within one readiness window."""

import re


SYSTEM_UI = "com.android.systemui"


def keyboard_visible(ui):
    dump = ui.adb("shell", "dumpsys", "window", "windows")
    windows = re.split(r"(?m)^  Window #\d+ Window\{", dump)[1:]
    keyboards = [window for window in windows if window.splitlines()[0].endswith(" InputMethod}:")
                 and re.search(r"(?m)^    mDisplayId=0\b", window)]
    assert len(keyboards) <= 1, "Ambiguous default-display input method window"
    if not keyboards:
        return False
    visible, = re.findall(r"(?m)^    isVisible=(true|false)$", keyboards[0])
    return visible == "true"


def cancel_credential(ui, root, title, pin_field, accepts, description):
    def same_prompt(current):
        return (current.get("root-package") == SYSTEM_UI and ui.match_path(current, title) is not None
                and pin_field(current, SYSTEM_UI) is not None)

    assert same_prompt(root), "Cancellation requires the verified PIN prompt"
    keyboard_was_visible = keyboard_visible(ui)
    back_sent_to_prompt = False
    # The credential view disables its backdrop click handler. Back goes to the IME first.
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")

    def cancelled(current):
        nonlocal back_sent_to_prompt
        if current.get("root-package") == ui.PACKAGE:
            return accepts(current)
        if keyboard_was_visible and not back_sent_to_prompt and same_prompt(current) and not keyboard_visible(ui):
            back_sent_to_prompt = True
            ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
        return False

    return ui.wait_for_root(None, cancelled, description=description)
