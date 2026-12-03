#!/usr/bin/env python3
"""Verify vendored source bytes against the pinned upstream Git blob hashes."""
import hashlib
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
manifest = json.loads((root / "third_party/manifest.json").read_text())
for entry in manifest["files"]:
    data = (root / "third_party/gigadevice" / entry["path"]).read_bytes()
    digest = hashlib.sha1(b"blob " + str(len(data)).encode() + b"\0" + data).hexdigest()
    if digest != entry["git_blob_sha1"]:
        raise SystemExit(f"Vendor source modified: {entry['path']}")
print(f"PASS: {len(manifest['files'])} vendor files match {manifest['commit']}")
