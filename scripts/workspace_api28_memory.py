"""Capture the memory format and finish the stage APK scenario on Android 9."""

import re
from statistics import median

import release_settings_gc_probe as ui
import release_workspace_probe as workspace

samples = 0


def pss_kib():
    global samples
    samples += 1
    readings = []
    for index in range(3):
        value = ui.adb("shell", "dumpsys", "meminfo", "-s", ui.PACKAGE)
        (ui.OUT / f"pss-{samples}-{index + 1}.txt").write_text(value)
        total = re.search(r"TOTAL PSS:\s*([0-9,]+)", value) or re.search(r"(?m)^\s*TOTAL:?\s+([0-9,]+)", value)
        assert total is not None, "No process PSS in the Android memory summary"
        readings.append(int(total.group(1).replace(",", "")))
    assert min(readings) > 0
    return {"readings_kib": readings, "median_kib": int(median(readings))}


if __name__ == "__main__":
    ui.pss_kib = pss_kib
    workspace.main()
