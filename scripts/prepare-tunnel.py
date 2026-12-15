import hashlib
import pathlib
import urllib.request
import zipfile

root = pathlib.Path(__file__).resolve().parents[1]
cache = root / ".cache"
cache.mkdir(exist_ok=True)
archive = cache / "tunnel-client-v0.0.23-linux-arm64.zip"
url = "https://github.com/openai/tunnel-client/releases/download/v0.0.23/tunnel-client-v0.0.23-linux-arm64.zip"
digest = "eb2613d8d6dbcfdb6ed1babf9e7cedb031a4294e9ebddeead74b59621a06787a"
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
        if name in {"LICENSE", "NOTICE"} or name.endswith(("-licenses.txt", ".spdx.json")):
            (licenses / pathlib.Path(name).name).write_bytes(pack.read(name))
print("Verified OpenAI tunnel-client 0.0.23 prepared for ARM64")
