"""Exercise the signed Android APK with the Windows package's exact JVM classes."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile

import release_settings_gc_probe as ui
from windows_port_phone_probe import phone_roundtrip, wait_invite


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    root = args.output.resolve()
    root.mkdir(exist_ok=True, parents=True)
    ui.OUT = root
    ui.root_device()
    assert ui.adb("shell", "getprop", "ro.build.version.sdk").strip() == "35"
    ui.adb("install", "-g", str(args.apk))
    ui.adb("shell", "pm", "clear", ui.PACKAGE)
    launched = ui.adb("shell", "am", "start", "-W", "-n", ui.PACKAGE + "/.MainActivity")
    assert re.search(r"(?m)^Status:\s*ok\s*$", launched)
    with tempfile.TemporaryDirectory(prefix="notels-packaged-peer-") as temp, (root / "desktop.log").open("w") as log:
        staging = Path(temp)
        with subprocess.Popen(["java", "-cp", "peer-classes:published/portable/app/*", "ShippedDesktopPeer", temp],
                              stdout=log, stderr=subprocess.STDOUT) as process:
            try:
                phone_roundtrip(wait_invite(process, staging / "invite.txt"))
                assert process.wait(timeout=45) == 0
                assert (staging / "desktop-roundtrip.txt").read_text() == "PhoneInteropSynthetic received by desktop\n"
            finally:
                if process.poll() is None:
                    process.terminate()
                    try:
                        process.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        process.kill()
    jar, = Path("published/portable/app").glob("NoteLS-Desktop-*.jar")
    result = {"status": "pass", "apk_sha256": sha256(args.apk), "windows_core_sha256": sha256(jar),
              "android_api": 35, "windows_core_runtime": "Linux JRE", "directions": 2}
    (root / "result.json").write_text(json.dumps(result, indent=2) + "\n")


if __name__ == "__main__":
    main()
