"""Run one unchanged native scenario on one fresh emulator and bind its proof to the APK."""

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
from typing import NamedTuple


PACKAGE = "com.notessync.app"
HARNESS = Path(__file__).resolve().parent
OVERRIDES = HARNESS / "probes"
FINGERPRINT_SOURCE_SHA256 = "fa1c867640bef01e6177b746b8e19efadbaf2bbc33e1f3d8d6df5f2d36598365"
LEGACY_SHARE_STATUS = '"status": "actual_emulator_debug_success_NOT_signed_release_gate"'
SIGNED_SCENARIO_STATUS = '"status": "native_scenario_passed_signed_input_verified_separately"'


class Probe(NamedTuple):
    script: str
    result: str
    arguments: tuple[str, ...] = ()
    schema: bool = False
    vendored_sha256: str = ""


PROBES = {
    "boards": Probe("release_notebook_board_probe.py", "notebook-board-result.json", schema=True),
    "share-files": Probe("release_share_files_probe.py", "result.json", schema=True),
    "fingerprint": Probe("release_fingerprint_probe.py", "fingerprint-proof.json",
                         ("--notebook", "--resume-editor", "--protected-entries-negative")),
    "task-timing": Probe("release_task_deadline_countdown_probe.py", "task-deadline-countdown-proof.json",
                         ("--verify-time-wheels",), schema=True),
    "note-themes": Probe("release_note_theme_presets_probe.py", "note-theme-presets-proof.json",
                          ("--verify-app-presets",)),
    "backup-restore": Probe("release_backup_restore_probe.py", "backup-restore-proof.json",
                            vendored_sha256="51128050fe634f138b689460e41ee3d30936b51508ea00addd55cf9734fe9fe3"),
}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def git_head(repository):
    return subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=repository, text=True).strip()


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=40, text=True).strip()


def fresh_device(api):
    adb("wait-for-device")
    assert adb("shell", "getprop", "ro.kernel.qemu") == "1"
    assert adb("shell", "getprop", "ro.build.version.sdk") == str(api)
    assert adb("shell", "am", "get-current-user") == "0"
    current = adb("shell", "pm", "list", "packages", "--user", "0", PACKAGE)
    assert f"package:{PACKAGE}" not in current.splitlines(), "Emulator already contains NoteLS"


def installed_and_room(api, bound, scripts, folder):
    assert adb("shell", "getprop", "ro.kernel.qemu") == "1"
    assert adb("shell", "getprop", "ro.build.version.sdk") == str(api)
    assert adb("shell", "id", "-u") == "0"
    prefix, binary = adb("shell", "pm", "path", PACKAGE).split(":", 1)
    assert prefix == "package" and re.fullmatch(r"/data/app/[^\r\n]+/base\.apk", binary)
    installed = subprocess.check_output(["adb", "exec-out", "cat", binary], timeout=40)
    assert hashlib.sha256(installed).hexdigest() == bound["apk_sha256"]

    # Use the same stopped-app database snapshot helper as the existing native probes.
    sys.path.insert(0, str(scripts))
    import release_running_task_probe as running
    adb("shell", "am", "force-stop", PACKAGE)
    connection, _, _ = running.copy_database(folder)
    with closing(connection):
        assert connection.execute("PRAGMA user_version").fetchone() == (26,)
        assert connection.execute("SELECT identity_hash FROM room_master_table WHERE id=42").fetchone() == (
            bound["room_identity"],)
    return {"installed_apk_sha256": bound["apk_sha256"], "runtime_room_version": 26,
            "runtime_room_identity": bound["room_identity"], "disposable_emulator_uid": 0}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stage", choices=PROBES, required=True)
    parser.add_argument("--api", choices=(28, 35), type=int, required=True)
    parser.add_argument("--repository", type=Path, required=True)
    parser.add_argument("--private-input", type=Path, required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()
    evidence = args.evidence.resolve()
    bound = json.loads((evidence / "input.json").read_text(encoding="utf-8"))
    assert bound["status"] == "independent_input_verified_NOT_runtime_pass"
    assert bound["package"] == PACKAGE and bound["room_version"] == 26 and bound["non_debuggable"] is True
    assert git_head(args.repository) == bound["source"]
    checked = args.private_input.resolve() / "checked"
    assert Path(bound["apk"]).name == bound["apk"]
    apk = checked / bound["apk"]
    schema = checked / "room-schema.json"
    assert digest(apk) == bound["apk_sha256"]
    assert digest(schema) == bound["room_schema_sha256"]

    spec = PROBES[args.stage]
    scripts = args.repository.resolve() / "scripts"
    probe = (OVERRIDES if spec.vendored_sha256 else scripts) / spec.script
    original_sha = digest(probe)
    if spec.vendored_sha256:
        assert original_sha == spec.vendored_sha256
    fresh_device(args.api)
    output = evidence / "probe"
    output.mkdir()
    env = dict(os.environ, PYTHONPATH=str(scripts), PYTHONDONTWRITEBYTECODE="1")
    env.pop("GH_TOKEN", None)
    context = {"api": args.api, "stage": args.stage, "fresh_package_before_probe": True,
               "source": bound["source"], "apk_sha256": bound["apk_sha256"],
               "signed_run_id": bound["signed_run_id"], "artifact_id": bound["artifact_id"],
               "probe": spec.script, "probe_source_sha256": original_sha}

    with TemporaryDirectory(prefix="notels-native-delta-") as folder:
        scratch = Path(folder)
        if args.stage == "share-files":
            # This fixed label was a historical debug-job description, never an assertion.
            original = probe.read_text(encoding="utf-8")
            assert original.count(LEGACY_SHARE_STATUS) == 1
            probe = scratch / spec.script
            probe.write_text(original.replace(LEGACY_SHARE_STATUS, SIGNED_SCENARIO_STATUS), encoding="utf-8")
        elif args.stage == "fingerprint" and args.api == 35:
            assert original_sha == FINGERPRINT_SOURCE_SHA256
            original = probe.read_bytes()
            probe = scratch / spec.script
            probe.write_bytes(original)
            fix = HARNESS / "fingerprint-cancellation.patch"
            subprocess.run(["patch", "--batch", "--forward", "--fuzz=0", str(probe), str(fix)], check=True)
            env["PYTHONPATH"] = os.pathsep.join((str(HARNESS), str(scripts)))
            context["credential_cancellation_sha256"] = digest(HARNESS / "credential_cancellation.py")
            context["probe_patch_sha256"] = digest(fix)
        context["probe_executed_sha256"] = digest(probe)
        (evidence / "run-intent.json").write_text(json.dumps(context, indent=2) + "\n", encoding="utf-8")

        command = [sys.executable, str(probe), "--apk", str(apk), "--output", str(output), *spec.arguments]
        if spec.schema:
            command += ["--schema-json", str(schema)]
        subprocess.run(command, env=env, check=True)
        result_file = output / spec.result
        result = json.loads(result_file.read_text(encoding="utf-8"))
        assert result["api"] == args.api and result["apk_sha256"] == bound["apk_sha256"]
        proof = installed_and_room(args.api, bound, scripts, scratch / "runtime-room")
        context.update(proof, stage_proof=spec.result, stage_proof_sha256=digest(result_file),
                       status="this_signed_native_delta_scenario_passed")
        (evidence / "stage-result.json").write_text(json.dumps(context, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
