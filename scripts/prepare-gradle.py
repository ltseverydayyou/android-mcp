import hashlib
import pathlib
import urllib.request

root = pathlib.Path(__file__).resolve().parents[1]
target = root / "gradle/wrapper/gradle-wrapper.jar"
digest = "498495120a03b9a6ab5d155f5de3c8f0d986a449153702fb80fc80e134484f17"
if not target.is_file() or hashlib.sha256(target.read_bytes()).hexdigest() != digest:
    url = "https://raw.githubusercontent.com/gradle/gradle/v8.9.0/gradle/wrapper/gradle-wrapper.jar"
    with urllib.request.urlopen(url, timeout=30) as response:
        data = response.read(100000)
    if hashlib.sha256(data).hexdigest() != digest:
        raise SystemExit("Gradle wrapper SHA-256 mismatch")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)
