"""Compare settled home-screen PSS using two exact signed APKs on the same emulator."""

import argparse
import json
from pathlib import Path
import statistics
import tempfile
import time

from audit_android_sync_budget import ANDROID_MARKER, seed, sha256
from drawing_input_probe import DrawingInput
from release_notebook_board_probe import start_notes
import release_settings_gc_probe as ui


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--previous", required=True, type=Path)
    parser.add_argument("--candidate", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    ui.OUT = args.output.resolve()
    ui.OUT.mkdir(exist_ok=True, parents=True)
    ui.root_device()
    assert ui.adb("shell", "getprop", "ro.build.version.sdk").strip() == "35"
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    cases = {"previous": args.previous, "candidate": args.candidate}
    samples = []
    ui.adb("uninstall", ui.PACKAGE)
    for sequence, name in enumerate(("previous", "candidate", "candidate", "previous")):
        ui.adb("install", "-g", cases[name])
        with tempfile.TemporaryDirectory(prefix="notels-idle-pss-") as temp:
            seed(Path(temp), 0, marker=True)
        for iteration in range(3):
            ui.adb("shell", "am", "force-stop", ui.PACKAGE)
            start_notes()
            ui.wait_for_control(ANDROID_MARKER)
            immediate = ui.pss_kib()
            time.sleep(5)
            settled = ui.pss_kib()
            samples.append({"package": name, "install_sequence": sequence, "iteration": iteration,
                            "immediate": immediate, "settled": settled})
        ui.adb("uninstall", ui.PACKAGE)
    report = {"api": 35, "fixture": "one synthetic note", "apks": {key: sha256(value) for key, value in cases.items()},
        "settled_medians_kib": {key: statistics.median(row["settled"]["median_kib"] for row in samples if row["package"] == key)
                               for key in cases}, "samples": samples}
    (ui.OUT / "home-pss-abba.json").write_text(json.dumps(report, indent=2) + "\n")


if __name__ == "__main__":
    main()
