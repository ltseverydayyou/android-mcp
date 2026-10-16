import json
import os
import pathlib
import urllib.error
import urllib.parse
import urllib.request

root = pathlib.Path(__file__).resolve().parents[1]
api = os.environ["CI_API_V4_URL"]
project = os.environ["CI_PROJECT_ID"]
token = os.environ["CI_JOB_TOKEN"]
version = "1.0.1"
base = f"{api}/projects/{project}"
package = f"{base}/packages/generic/android-mcp/{version}"

def request(method, url, data=None, mime="application/json"):
    req = urllib.request.Request(url, data=data, method=method, headers={"JOB-TOKEN": token, "Content-Type": mime})
    with urllib.request.urlopen(req, timeout=120) as response:
        return response.read()

for name in [f"AndroidMcp-v{version}.apk", "SHA256SUMS"]:
    request("PUT", f"{package}/{name}", (root / "release" / name).read_bytes(), "application/octet-stream")
links = [{"name": "Android MCP APK · ARM64", "url": f"{package}/AndroidMcp-v{version}.apk", "direct_asset_path": f"/AndroidMcp-v{version}.apk", "link_type": "package"}, {"name": "SHA-256 checksums", "url": f"{package}/SHA256SUMS", "direct_asset_path": "/SHA256SUMS", "link_type": "other"}]
description = """Full shared-storage access and prominent Accessibility settings shortcuts.

- All files access settings button and direct storage/filesystem roots.
- Shizuku and root backends for structured file operations.
- Accessibility settings shortcuts on the Server, Setup and Files pages.
- 24 device tools: screen inspection, screenshots, gestures, apps, files, notifications, clipboard, audio, diagnostics and bounded shell commands.
- Bundled official ChatGPT tunnel client with readiness monitoring and automatic reconnect.
- Optional Shizuku UserService and root support. Neither is required.
- Private connection token, owner-selected shared folders, bounded logs and a foreground Stop control.

Install the ARM64 APK on Android 8+. Screenshots require Android 11+ and Accessibility. Configure the ChatGPT tunnel in the app's Tunnel tab. Root, Shizuku, notification access, and shell commands are opt-in.

Validation: protocol/authentication unit tests, Android lint, signed release build and APK signature verification. All-files settings and privileged file operations still need device-side verification after updating.
"""
body = {"name": "Android MCP v1.0.1", "tag_name": "v1.0.1", "ref": os.environ["CI_COMMIT_SHA"], "description": description, "assets": {"links": links}}
try:
    raw = request("POST", f"{base}/releases", json.dumps(body).encode())
except urllib.error.HTTPError as error:
    if error.code != 409:
        raise
    raw = request("PUT", f"{base}/releases/v1.0.1", json.dumps({"name": body["name"], "description": description}).encode())
print("Release published: " + os.environ["CI_PROJECT_URL"] + "/-/releases/v1.0.1")
