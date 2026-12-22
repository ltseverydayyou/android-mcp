import hashlib
import re
from pathlib import Path
from github_release import publish_github

root = Path(__file__).resolve().parents[1]
from release_info import TAG
if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", TAG):
    raise SystemExit("Set the release tag to vX.Y.Z")
asset = root / "release" / ("AndroidMcp-" + TAG + ".apk")
checksum = root / "release/SHA256SUMS"
if hashlib.sha256(asset.read_bytes()).hexdigest() != checksum.read_text(encoding="utf-8-sig").split()[0]:
    raise SystemExit("Package checksum mismatch")
notes = root / "docs" / ("release-notes-" + TAG + ".md")
title = "Android-MCP " + TAG
publish_github("ltseverydayyou/android-mcp", TAG, title, notes.read_text(encoding="utf-8") if notes.is_file() else title, [asset, checksum])
