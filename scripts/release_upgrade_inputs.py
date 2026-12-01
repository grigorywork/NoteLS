#!/usr/bin/env python3
"""Select the previous verified release and use its original APK when available."""

import argparse
import json
import os
from pathlib import Path
import subprocess


def available_artifact(release):
    repo = os.environ["GITHUB_REPOSITORY"]
    response = subprocess.run(
        ["gh", "api", "--include", f"repos/{repo}/actions/artifacts/{release['artifact']}"],
        text=True,
        capture_output=True,
        check=False,
    )
    status = response.stdout.splitlines()[0].split()[1] if response.stdout else ""
    if status in {"404", "410"}:
        return False
    response.check_returncode()
    _, body = response.stdout.split("\n\n", 1)
    artifact = json.loads(body)
    name = f"NoteLS-permanent-signature-{release['source']}"
    assert artifact["name"] == name and artifact["workflow_run"]["id"] == release["signed_run"]
    if artifact["expired"]:
        return False
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--metadata", type=Path)
    mode.add_argument("--verify-existing", action="store_true")
    args = parser.parse_args()
    releases = json.loads(Path(".github/upgrade-baselines.json").read_text())
    codes = [release["version_code"] for release in releases]
    assert codes == sorted(set(codes)) and len(codes) >= 2
    if args.verify_existing:
        latest = releases[-1]
        candidate_code = latest["version_code"]
        assert available_artifact(latest), "The candidate archive has expired"
    else:
        candidate_code = json.loads(args.metadata.read_text())["elements"][0]["versionCode"]
        assert candidate_code >= codes[-1], "The candidate would downgrade a verified release"

    previous = max((release for release in releases if release["version_code"] < candidate_code),
                   key=lambda release: release["version_code"], default=None)
    assert previous is not None, "A release needs a verified predecessor with a lower version code"
    original = available_artifact(previous)
    assert original or not args.verify_existing, "The predecessor archive has expired"
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        print(f"previous_source={previous['source']}", file=output)
        print(f"previous_run={previous['signed_run']}", file=output)
        print(f"previous_code={previous['version_code']}", file=output)
        print(f"candidate_code={candidate_code}", file=output)
        print(f"previous_apk_sha256={previous['apk_sha256'] if original else ''}", file=output)
        print(f"rebuild_previous={str(not original).lower()}", file=output)
        if args.verify_existing:
            print(f"candidate_source={latest['source']}", file=output)
            print(f"candidate_run={latest['signed_run']}", file=output)
            print(f"candidate_apk_sha256={latest['apk_sha256']}", file=output)


if __name__ == "__main__":
    main()
