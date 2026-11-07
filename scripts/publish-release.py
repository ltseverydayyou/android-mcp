import json
import os
import pathlib
import urllib.error
import urllib.parse
import urllib.request
from release_info import VERSION, TAG

root = pathlib.Path(__file__).resolve().parents[1]
api = os.environ["CI_API_V4_URL"]
project = os.environ["CI_PROJECT_ID"]
token = os.environ["CI_JOB_TOKEN"]
version = VERSION
base = f"{api}/projects/{project}"
package = f"{base}/packages/generic/android-mcp/{version}"

def request(method, url, data=None, mime="application/json"):
    req = urllib.request.Request(url, data=data, method=method, headers={"JOB-TOKEN": token, "Content-Type": mime})
    with urllib.request.urlopen(req, timeout=120) as response:
        return response.read()

for name in [f"AndroidMcp-v{version}.apk", "SHA256SUMS"]:
    request("PUT", f"{package}/{name}", (root / "release" / name).read_bytes(), "application/octet-stream")
links = [{"name": "Android MCP APK · ARM64", "url": f"{package}/AndroidMcp-v{version}.apk", "direct_asset_path": f"/AndroidMcp-v{version}.apk", "link_type": "package"}, {"name": "SHA-256 checksums", "url": f"{package}/SHA256SUMS", "direct_asset_path": "/SHA256SUMS", "link_type": "other"}]
description = """Fixes repeated Termux setup errors.

- The Termux card now shows Connected only after command access has been verified.
- If Termux blocks external commands, the app explains the missing setup step and pauses further requests instead of repeatedly opening error reports.
- Added Check again after setup to retry once the copied setup command has been run inside Termux.
- Connection and API tests now prevent duplicate queued requests while a check is running.

Update over v1.0.2 or v1.1.0 to keep your settings and workspace. Termux still requires its command permission and allow-external-apps setting; installing Termux:API does not enable this separate setting. Open Setup → Termux for the required steps.

Install the ARM64 APK on Android 8 or newer. Termux remains optional.
"""
body = {"name": f"Android MCP {TAG}", "tag_name": TAG, "ref": os.environ["CI_COMMIT_SHA"], "description": description, "assets": {"links": links}}
try:
    raw = request("POST", f"{base}/releases", json.dumps(body).encode())
except urllib.error.HTTPError as error:
    if error.code != 409:
        raise
    raw = request("PUT", f"{base}/releases/{TAG}", json.dumps({"name": body["name"], "description": description}).encode())
print("Release published: " + os.environ["CI_PROJECT_URL"] + "/-/releases/" + TAG)
