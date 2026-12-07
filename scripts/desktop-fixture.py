"""Seed and verify a disposable library for installed NoteLS builds."""

import argparse
import hashlib
import json
import sqlite3
import struct
import uuid
import zlib
from pathlib import Path


TITLE = "Desktop parity note"
BODY = "This text stays below the photograph."
LEFT = (230, 15, 112)
RIGHT = (30, 204, 76)


def fixture_png():
    def chunk(name, body):
        return struct.pack(">I", len(body)) + name + body + struct.pack(">I", zlib.crc32(name + body))

    width, height = 720, 192
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    row = b"\0" + bytes(LEFT) * (width // 2) + bytes(RIGHT) * (width // 2)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(row * height)) + chunk(b"IEND", b"")


def seed(root):
    root.mkdir(exist_ok=True, parents=True)
    files = root / "attachments"
    files.mkdir()
    photo = fixture_png()
    sha = hashlib.sha256(photo).hexdigest()
    (files / sha).write_bytes(photo)
    identity = str(uuid.uuid4())
    tables = {"version": 1, "blocks": [
        {"id": "test-sheet", "cells": [["Part", "Quantity"], ["Glass", "4"]],
         "columnWidths": [240, 160], "rowHeights": [80, 80]}
    ]}
    note = {"syncId": identity, "title": TITLE, "content": BODY, "favorite": False, "deleted": False,
            "createdAt": 1796630400000, "updatedAt": 1796630400000, "noteColor": "mint",
            "attachments": [{"syncId": str(uuid.uuid4()), "noteSyncId": identity, "mimeType": "image/png",
                             "sizeBytes": len(photo), "sha256": sha, "displayWidthDp": 216, "displayHeightDp": 162}],
            "tablesData": json.dumps(tables, separators=(",", ":"))}
    settings = {"theme": "LIGHT", "language": "ENGLISH", "glassStyle": True, "animations": False, "formattingAtTop": True,
                "notifications": False, "autoSync": False}
    model = {"deviceId": str(uuid.uuid4()), "notes": {identity: note}, "preferences": settings}
    (root / "library.json").write_text(json.dumps(model), encoding="utf-8")


def verify(root, expected_width, output):
    with sqlite3.connect((root / "library.sqlite3").as_uri() + "?mode=ro", uri=True) as db:
        rows = [json.loads(payload) for payload, in db.execute("SELECT payload FROM library_rows WHERE kind=1")]
    assert len(rows) == 1
    note, = rows
    assert note["title"] == TITLE and note["content"] == BODY and note["noteColor"] == "mint"
    table, = json.loads(note["tablesData"])["blocks"]
    assert table["cells"] == [["Part", "Quantity"], ["Glass", "4"]]
    assert table["columnWidths"] == [240, 160] and table["rowHeights"] == [80, 80]
    meta, = note["attachments"]
    assert meta["noteSyncId"] == note["syncId"] and meta["displayWidthDp"] == expected_width
    assert (root / "attachments" / meta["sha256"]).read_bytes() == fixture_png()
    result = {"table_preserved": True, "note_background_preserved": True, "original_file_preserved": True,
              "display_width_dp": meta["displayWidthDp"], "display_height_dp": meta["displayHeightDp"]}
    output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--verify-width", type=int)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    root = args.root.resolve()
    if args.verify_width is None:
        seed(root)
    else:
        verify(root, args.verify_width, args.output)
