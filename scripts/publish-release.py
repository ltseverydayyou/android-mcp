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
description = """Saved runtime keys and a more comfortable phone layout.

**New signing key:** Uninstall v1.0.0 or v1.0.1 before installing this release. Android cannot update those versions in place. Uninstalling removes app settings, saved keys and the private workspace; copy anything you need first, then re-enable the required permissions after installation.

- Optional Save runtime key on this phone switch, off by default.
- Saved keys are encrypted using Android Keystore. Switching saving off deletes the saved copy.
- Reconnect using the saved key without exposing it in the interface or operation logs.
- Fixed the header overlapping Android's status bar, with cutout, navigation-bar and keyboard spacing.
- Clearer navigation icons, larger text and touch targets, improved card spacing and working theme presets.
- Show/hide control for typed keys, clearer connection buttons and tool-search results.
- Existing file access, Accessibility, Shizuku, root and ChatGPT tunnel features remain available.

Install the ARM64 APK on Android 8+. Screenshots require Android 11+ and Accessibility. Configure the ChatGPT tunnel in the app's Tunnel tab. Root, Shizuku, notification access, and shell commands are opt-in.

Validation: protocol/authentication and encrypted-key persistence unit tests, Android lint, signed release build and APK signature verification.
"""
body = {"name": f"Android MCP {TAG}", "tag_name": TAG, "ref": os.environ["CI_COMMIT_SHA"], "description": description, "assets": {"links": links}}
try:
    raw = request("POST", f"{base}/releases", json.dumps(body).encode())
except urllib.error.HTTPError as error:
    if error.code != 409:
        raise
    raw = request("PUT", f"{base}/releases/{TAG}", json.dumps({"name": body["name"], "description": description}).encode())
print("Release published: " + os.environ["CI_PROJECT_URL"] + "/-/releases/" + TAG)
