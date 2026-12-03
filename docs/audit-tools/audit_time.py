"""Summarize measured run segments without counting build time or overlapping wall periods."""
import argparse
from datetime import datetime
import json
from pathlib import Path
import re

MARKER = re.compile(
    r"(?P<probe>CLOUD_ROOM_AUDIT|WINDOWS_AUDIT) status=(?P<status>[\w-]+) "
    r"utc=(?P<utc>\S+) seed=(?P<seed>\d+) iterations=(?P<iterations>\d+) "
    r"cases=(?P<cases>\d+(?:,\d+)*) activeMillis=(?P<active>\d+) excludedMillis=(?P<excluded>\d+)"
)
TARGET_MS = 28_800_000


def segment(path):
    markers = []
    for line in path.read_text(errors="replace").splitlines():
        match = MARKER.search(line)
        if not match:
            continue
        row = match.groupdict()
        for key in ("seed", "iterations", "active", "excluded"):
            row[key] = int(row[key])
        row["cases"] = [int(value) for value in row["cases"].split(",")]
        row["utc"] = datetime.fromisoformat(row["utc"])
        if sum(row["cases"]) != row["iterations"]:
            raise ValueError(f"{path}: inconsistent iteration totals")
        markers.append(row)

    if not markers or markers[0]["status"] != "started":
        raise ValueError(f"{path}: no verified start marker")
    start = markers[0]
    end = markers[-1]
    if start["active"] != 0 or start["iterations"] != 0:
        raise ValueError(f"{path}: start counter was not zero")
    if any((row["seed"], row["probe"]) != (start["seed"], start["probe"]) for row in markers):
        raise ValueError(f"{path}: mixed seed or probe")
    for previous, current in zip(markers, markers[1:]):
        if any(current[key] < previous[key] for key in ("iterations", "active", "excluded", "utc")):
            raise ValueError(f"{path}: counters or UTC went backwards")
        if current["status"] == "started":
            raise ValueError(f"{path}: duplicate start")
    if end["status"] == "completed" and not all(end["cases"]):
        raise ValueError(f"{path}: missing case groups")
    if end["active"] > (end["utc"] - start["utc"]).total_seconds() * 1000 + 1000:
        raise ValueError(f"{path}: active time exceeds observed wall time")
    return {
        "platform": "android" if end["probe"] == "CLOUD_ROOM_AUDIT" else "windows",
        "log": str(path),
        "status": end["status"],
        "seed": end["seed"],
        "started_at_utc": start["utc"].isoformat(),
        "ended_at_utc": end["utc"].isoformat(),
        "active_ms": end["active"],
        "excluded_ms": end["excluded"],
        "completed_scenarios": end["iterations"],
        "case_counts": end["cases"],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="+", type=Path)
    args = parser.parse_args()
    segments = sorted(map(segment, args.logs), key=lambda row: row["started_at_utc"])
    for previous, current in zip(segments, segments[1:]):
        if datetime.fromisoformat(current["started_at_utc"]) < datetime.fromisoformat(previous["ended_at_utc"]):
            raise ValueError("Measured intervals overlap")
    if len({(row["platform"], row["seed"]) for row in segments}) != len(segments):
        raise ValueError("Duplicate seed for the same platform")
    # Keep partial workload visible. It becomes a credited interval only after reviewing the failure.
    active = sum(row["active_ms"] for row in segments if row["status"] == "completed")
    print(json.dumps({
        "target_ms": TARGET_MS,
        "confirmed_active_ms": active,
        "remaining_ms": max(0, TARGET_MS - active),
        "segments": segments,
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
