import base64
import hashlib
import os
import pathlib
import re
import shutil
import subprocess
from release_info import APK

root = pathlib.Path(__file__).resolve().parents[1]
os.chdir(root)
env = dict(os.environ)
keys = root / ".keys"
keys.mkdir(mode=0o700, exist_ok=True)
if env.get("ANDROID_KEYSTORE_B64"):
    key = keys / "release.jks"
    key.write_bytes(base64.b64decode(env.pop("ANDROID_KEYSTORE_B64"), validate=True))
    key.chmod(0o600)
    env["ANDROID_KEYSTORE"] = str(key)
if not all(env.get(name) for name in ["ANDROID_KEYSTORE", "ANDROID_STORE_PASS", "ANDROID_KEY_PASS"]):
    raise SystemExit("Release requires the private Android MCP signing keystore and passwords")
wrapper = "gradlew.bat" if os.name == "nt" else "./gradlew"
subprocess.run([wrapper, "--no-daemon", ":app:testDebugUnitTest", ":app:lintRelease", ":app:assembleRelease"], env=env, check=True)
release = root / "release"
release.mkdir(exist_ok=True)
target = release / APK
shutil.copyfile(root / "app/build/outputs/apk/release/app-release.apk", target)
sdk = pathlib.Path(env["ANDROID_HOME"])
signer = sdk / "build-tools/35.0.0" / ("apksigner.bat" if os.name == "nt" else "apksigner")
subprocess.run([str(signer), "verify", "--verbose", str(target)], check=True)
expected = env.get("ANDROID_EXPECTED_CERT_SHA256", "2854eca20706f980e300ba50ac795e4b56fce4c55cf5d51422abb48b01397c14").lower()
if expected:
    report = subprocess.check_output([str(signer), "verify", "--print-certs", str(target)], text=True)
    certs = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)", report)
    if expected not in [cert.lower() for cert in certs]:
        raise SystemExit("Release signing certificate does not match the previous APK; publishing stopped")
(release / "SHA256SUMS").write_text(hashlib.sha256(target.read_bytes()).hexdigest() + "  " + target.name + "\n")
print("Signed release and checksums prepared")
