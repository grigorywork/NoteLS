#!/usr/bin/env python3
"""Verify an in-place Android update using two permanently signed NoteLS APKs."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

from live_hierarchy_probe import LiveHierarchy
import release_settings_gc_probe as ui
from sign_apk import certificate_digest


TITLE = "UpgradeProbeNote"
BODY = "UpgradeProbeBody"


def inspect_apk(folder, code, pin, expected_digest=None):
    apk, = folder.glob("*.apk")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    if expected_digest:
        assert digest == expected_digest, f"Unexpected SHA-256 for the verified code {code} APK"
    assert (folder / "SHA256SUMS").read_text().strip() == f"{digest}  {apk.name}"
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "35.0.0"
    signature = subprocess.check_output(
        [tools / "apksigner", "verify", "--verbose", "--print-certs", apk], text=True
    )
    assert certificate_digest(signature) == pin
    for scheme in (2, 3):
        assert re.search(rf"(?m)^Verified using v{scheme} scheme .*: true$", signature)
    badging = subprocess.check_output([tools / "aapt2", "dump", "badging", apk], text=True)
    assert f"package: name='{ui.PACKAGE}' versionCode='{code}'" in badging
    assert "application-debuggable" not in badging
    return apk, digest


def launch():
    status = ui.adb("shell", "am", "start", "-W", "-n", f"{ui.PACKAGE}/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", status), status
    ui.wait_for_control("Новая заметка")


def enter_text(label, value):
    root = ui.wait_for_control(label)
    fields = [node for node in ui.match_path(root, label) if node.get("class") == "android.widget.EditText"]
    box = ui.bounds(fields[-1]) if fields else ui.bounds(ui.match_path(root, label)[-1])
    assert box, f"Missing bounds for {label}"
    x1, y1, x2, y2 = box
    ui.adb("shell", "input", "tap", (x1 + x2) // 2, (y1 + y2) // 2)
    ui.adb("shell", "input", "text", value)
    ui.wait_for_control(value)


def require_installed_code(code):
    package_info = ui.adb("shell", "dumpsys", "package", ui.PACKAGE)
    assert re.search(rf"(?m)^\s+versionCode={code}\b", package_info), (
        f"Android package manager did not report versionCode={code}"
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--previous-code", type=int, required=True)
    parser.add_argument("--candidate-code", type=int, required=True)
    parser.add_argument("--previous-apk-sha256")
    parser.add_argument("--candidate-apk-sha256")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    assert args.previous_code < args.candidate_code
    pin = Path(".github/signing-certificate.sha256").read_text().strip()
    previous, previous_hash = inspect_apk(
        Path("previous-signed-apk"), args.previous_code, pin, args.previous_apk_sha256
    )
    candidate, candidate_hash = inspect_apk(
        Path("signed-release-apk"), args.candidate_code, pin, args.candidate_apk_sha256
    )

    args.output.mkdir(parents=True, exist_ok=True)
    ui.OUT = args.output
    ui.root_device()
    assert ui.adb("shell", "pm", "list", "packages", ui.PACKAGE).strip() == "", (
        "The upgrade must start on a fresh emulator"
    )
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree

    assert ui.adb("install", previous).strip().endswith("Success")
    require_installed_code(args.previous_code)
    launch()
    ui.tap_when_ready("Новая заметка")
    enter_text("Заголовок", TITLE)
    enter_text("Текст заметки", BODY)
    ui.tap_when_ready("Назад")
    ui.wait_for_control("Новая заметка")
    ui.wait_for_control(TITLE)

    ui.open_settings()
    ui.tap_when_ready("Тёмная")
    ui.wait_pref("theme_mode", "DARK")
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    launch()
    ui.wait_for_control(TITLE)
    ui.snapshot("before", expected_package=ui.PACKAGE, required_text=TITLE)
    previous_pss = ui.pss_kib()
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)

    install = ui.adb("install", "-r", candidate)
    assert install.strip().endswith("Success"), install
    require_installed_code(args.candidate_code)
    launch()
    ui.wait_for_control(TITLE)
    candidate_pss = ui.pss_kib()
    ui.tap_when_ready(TITLE)
    ui.wait_for_control(BODY)
    assert ui.prefs().get("theme_mode") == "DARK"
    ui.snapshot("after", expected_package=ui.PACKAGE, required_text=BODY)

    result = {
        "status": "success",
        "api": int(ui.adb("shell", "getprop", "ro.build.version.sdk").strip()),
        "package": ui.PACKAGE,
        "certificate_sha256": pin,
        "previous": {"version_code": args.previous_code, "apk_sha256": previous_hash,
                     "original_artifact": bool(args.previous_apk_sha256)},
        "candidate": {"version_code": args.candidate_code, "apk_sha256": candidate_hash},
        "note_preserved": True,
        "appearance_preserved": True,
        "home_pss": {
            "previous": previous_pss, "candidate": candidate_pss,
            "difference_kib": candidate_pss["median_kib"] - previous_pss["median_kib"],
        },
    }
    (args.output / "upgrade-result.json").write_text(json.dumps(result, indent=2) + "\n")


if __name__ == "__main__":
    main()
