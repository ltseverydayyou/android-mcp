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
description = """Manage Termux external-app access from Android MCP.

- Added an Allow external apps in Termux switch, with Read setting and Apply setting controls.
- Direct changes use granted Shizuku with a compatible Termux build, or granted root. Other builds can use the copy enable/disable commands.
- The switch changes Termux's actual setting and preserves the rest of its configuration.
- Applying opens Termux briefly to reload the setting, then returns to Android MCP and checks access when the MCP prerequisites are granted.
- Switching external apps off blocks MCP Termux commands locally.
- Includes the v1.1.1 verified-status and repeated-error fixes.

Update over v1.0.2, v1.1.0 or v1.1.1 to keep settings and workspace. Open Setup → Termux to use the new option. Apps granted Termux command permission can run commands when external-app access is enabled.

Install the ARM64 APK on Android 8 or newer. Termux remains optional.
"""
notes = root / "docs" / f"release-notes-{TAG}.md"
if notes.is_file():
    description = notes.read_text(encoding="utf-8")
body = {"name": f"Android MCP {TAG}", "tag_name": TAG, "ref": os.environ["CI_COMMIT_SHA"], "description": description, "assets": {"links": links}}
try:
    raw = request("POST", f"{base}/releases", json.dumps(body).encode())
except urllib.error.HTTPError as error:
    if error.code != 409:
        raise
    raw = request("PUT", f"{base}/releases/{TAG}", json.dumps({"name": body["name"], "description": description}).encode())
print("Release published: " + os.environ["CI_PROJECT_URL"] + "/-/releases/" + TAG)
