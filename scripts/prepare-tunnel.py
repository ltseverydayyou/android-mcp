import hashlib
import pathlib
import urllib.request
import zipfile

root = pathlib.Path(__file__).resolve().parents[1]
cache = root / ".cache"
cache.mkdir(exist_ok=True)
archive = cache / "tunnel-client-v0.0.12-linux-arm64.zip"
url = "https://github.com/openai/tunnel-client/releases/download/v0.0.12/tunnel-client-v0.0.12-linux-arm64.zip"
digest = "6813878a3edb82ebebb32fe5a859bc6327a81cce5bc7b635a2313174d26365d6"
if not archive.is_file():
    urllib.request.urlretrieve(url, archive)
if hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
    raise SystemExit("Tunnel archive SHA-256 mismatch")
with zipfile.ZipFile(archive) as pack:
    dest = root / "app/src/main/jniLibs/arm64-v8a/libtunnel-client.so"
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(pack.read("tunnel-client"))
    licenses = root / "app/src/main/assets/licenses/openai-tunnel-client"
    licenses.mkdir(parents=True, exist_ok=True)
    for name in pack.namelist():
        if name != "tunnel-client" and not name.endswith("/"):
            (licenses / pathlib.Path(name).name).write_bytes(pack.read(name))
print("Verified OpenAI tunnel-client 0.0.12 prepared for ARM64")
