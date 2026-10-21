import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[1]
VERSION = re.search(r"versionName\s+'([^']+)'", (ROOT / "app/build.gradle").read_text()).group(1)
TAG = f"v{VERSION}"
APK = f"AndroidMcp-{TAG}.apk"
