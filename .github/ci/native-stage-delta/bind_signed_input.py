"""Bind a run to the exact already-signed NoteLS release and its generated Room 26 schema."""

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
from zipfile import ZipFile


REPOSITORY = "grigorywork/NoteLS"
SCHEMA_PATH = "app/schemas/com.notessync.app.data.local.AppDatabase/26.json"
ROOM_IDENTITY = "b71981405a3349c561335e713f65fae7"
ROOM_SCHEMA_SHA = "4ebbe9a55f1071f173994b769e3edb2d0926dbdd4f13a124bf1823cf0075f3ba"


def api_path(path):
    return f"repos/{REPOSITORY}/actions/{path}"


def api_json(path):
    return json.loads(subprocess.check_output(["gh", "api", api_path(path)], timeout=45))


def matching_run(run_id, source, workflow, event):
    run = api_json(f"runs/{run_id}")
    assert run["id"] == run_id and run["path"] == workflow
    assert run["status"] == "completed" and run["conclusion"] == "success"
    assert run["head_sha"] == source and run["head_branch"] == "main"
    assert run["event"] in event
    assert run["repository"]["full_name"] == run["head_repository"]["full_name"] == REPOSITORY
    assert run["repository"]["id"] == run["head_repository"]["id"]
    return run


def verify_signed_job(run):
    assert run["display_title"] != "Verify shipped NoteLS upgrade"
    jobs = api_json(f"runs/{run['id']}/jobs?per_page=100")
    assert jobs["total_count"] == len(jobs["jobs"])
    release, = [job for job in jobs["jobs"] if job["name"] == "release"]
    assert release["status"] == "completed" and release["conclusion"] == "success"
    for name in (
        "Build and lint release",
        "Verify signing guards with disposable test keys",
        "Sign with the existing permanent key and verify its identity",
    ):
        step, = [value for value in release["steps"] if value["name"] == name]
        assert step["status"] == "completed" and step["conclusion"] == "success", name
    return release["id"]


def fetch_archive(artifact_id, run, name, destination):
    artifact = api_json(f"artifacts/{artifact_id}")
    owner = artifact["workflow_run"]
    assert artifact["id"] == artifact_id and artifact["name"] == name and not artifact["expired"]
    assert owner["id"] == run["id"] and owner["head_sha"] == run["head_sha"] and owner["head_branch"] == "main"
    assert owner["repository_id"] == owner["head_repository_id"] == run["repository"]["id"]
    assert re.fullmatch(r"sha256:[0-9a-f]{64}", artifact["digest"])
    with destination.open("xb") as archive:
        subprocess.run(["gh", "api", api_path(f"artifacts/{artifact_id}/zip")], stdout=archive, check=True, timeout=120)
    assert destination.stat().st_size == artifact["size_in_bytes"]
    assert "sha256:" + hashlib.sha256(destination.read_bytes()).hexdigest() == artifact["digest"]
    return artifact


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", required=True)
    parser.add_argument("--full-run", type=int, required=True)
    parser.add_argument("--signed-run", type=int, required=True)
    parser.add_argument("--signed-artifact", type=int, required=True)
    parser.add_argument("--repository", type=Path, required=True)
    parser.add_argument("--private-input", type=Path, required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()
    assert os.environ["GITHUB_REPOSITORY"] == REPOSITORY
    assert re.fullmatch(r"[0-9a-f]{40}", args.source)
    assert all(value > 0 for value in (args.full_run, args.signed_run, args.signed_artifact))
    assert subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=args.repository, text=True).strip() == args.source
    gradle = subprocess.check_output(["git", "show", f"{args.source}:app/build.gradle.kts"], cwd=args.repository, text=True)
    assert re.search(r"isMinifyEnabled\s*=\s*true", gradle) and re.search(r"isShrinkResources\s*=\s*true", gradle)

    private = args.private_input.resolve()
    evidence = args.evidence.resolve()
    assert not private.is_relative_to(evidence) and not evidence.is_relative_to(private)
    private.mkdir(parents=True)
    evidence.mkdir(parents=True, exist_ok=True)
    full = matching_run(args.full_run, args.source, ".github/workflows/android.yml", ("push",))
    signed = matching_run(args.signed_run, args.source, ".github/workflows/signed-release.yml",
                          ("workflow_run", "workflow_dispatch"))
    signed_job = verify_signed_job(signed)
    signed_zip = private / "signed.zip"
    signed_meta = fetch_archive(args.signed_artifact, signed, f"NoteLS-permanent-signature-{args.source}", signed_zip)
    metadata = private / "signed-artifact.json"
    metadata.write_text(json.dumps(signed_meta), encoding="utf-8")

    inventory = api_json(f"runs/{args.full_run}/artifacts?per_page=100")
    assert inventory["total_count"] == len(inventory["artifacts"])
    schemas, = [artifact for artifact in inventory["artifacts"] if artifact["name"] == "room-schemas"]
    schema_zip = private / "room-schemas.zip"
    schema_meta = fetch_archive(schemas["id"], full, "room-schemas", schema_zip)
    with ZipFile(schema_zip) as archive:
        schema_member, = [name for name in archive.namelist()
                          if PurePosixPath(name).parts[-2:] == ("com.notessync.app.data.local.AppDatabase", "26.json")]
        generated = archive.read(schema_member)
    tracked = subprocess.check_output(["git", "show", f"{args.source}:{SCHEMA_PATH}"], cwd=args.repository)
    assert generated == tracked, "FULL Room schema differs from the tracked release source"
    assert hashlib.sha256(tracked).hexdigest() == ROOM_SCHEMA_SHA
    room = json.loads(tracked)["database"]
    assert room["version"] == 26 and room["identityHash"] == ROOM_IDENTITY

    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "35.0.0"
    assert all((tools / name).is_file() for name in ("apksigner", "aapt2"))
    checked = private / "checked"
    subprocess.run([sys.executable, Path(__file__).with_name("inspect-signed.py"), signed_zip, metadata,
                    args.source, str(args.signed_run), checked, "--repository", args.repository.resolve(),
                    "--room-version", "26", "--tools", tools], check=True)
    bound = json.loads((checked / "input.json").read_text(encoding="utf-8"))
    assert bound["room_identity"] == ROOM_IDENTITY and bound["room_schema_sha256"] == ROOM_SCHEMA_SHA
    bound.update(full_run_id=args.full_run, full_room_artifact_id=schema_meta["id"],
                 full_room_archive_sha256=schema_meta["digest"], signed_job_id=signed_job)
    assert (checked / "room-schema.json").read_bytes() == generated
    for name in ("apksigner.txt", "badging.txt", "manifest.txt", "resources.txt"):
        shutil.copyfile(checked / name, evidence / name)
    (evidence / "input.json").write_text(json.dumps(bound, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
