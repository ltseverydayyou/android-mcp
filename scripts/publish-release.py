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
description = """Optional Termux support and smoother navigation.

- Run code and commands with the tools already installed in Termux, including Python and Node.
- Open new terminal sessions and check command output, exit status and background job results.
- Use Termux:API commands with the matching companion app and the termux-api command package.
- New setup checklist, permission shortcuts, matching-build checks and a battery-status test.
- Smoother page transitions, moving navigation highlights and soft tap feedback.
- Saved Cinematic, Gentle and Off animation options that respect the phone's reduced-motion setting.
- Fewer unnecessary interface updates while connection status refreshes.

**Updating from v1.0.2:** Install this APK over your existing app to keep its settings and workspace. Reconnect your ChatGPT MCP plugin after updating so the new tools appear. Versions v1.0.0 and v1.0.1 use an older signing key; back up anything you need before switching from those versions.

Termux is optional. To use its tools, open Setup, enable command tools and Termux support, grant command permission and run the copied external-app setup command. Termux:API additionally needs its companion app from the same source as Termux, pkg install termux-api, and the permissions needed by each API. Open the companion once after installation. The app's Test API button checks battery status.

Install the ARM64 APK on Android 8 or newer. Screenshots need Android 11+ and Accessibility. Root, Shizuku, notification access, command tools and Termux support are optional.

Validation: 36 passing unit tests, Android lint, a signed release build and APK signature verification. Physical Android 16 checks covered Termux code execution, stdin, working folders, timeouts, async results, terminal sessions, Termux:API battery status and navigation.
"""
body = {"name": f"Android MCP {TAG}", "tag_name": TAG, "ref": os.environ["CI_COMMIT_SHA"], "description": description, "assets": {"links": links}}
try:
    raw = request("POST", f"{base}/releases", json.dumps(body).encode())
except urllib.error.HTTPError as error:
    if error.code != 409:
        raise
    raw = request("PUT", f"{base}/releases/{TAG}", json.dumps({"name": body["name"], "description": description}).encode())
print("Release published: " + os.environ["CI_PROJECT_URL"] + "/-/releases/" + TAG)
