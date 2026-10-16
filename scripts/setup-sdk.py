import os
import pathlib
import shutil
import subprocess
import urllib.request
import zipfile

sdk = pathlib.Path(os.environ.get("ANDROID_HOME", "/opt/android-sdk"))
tool = sdk / "cmdline-tools/latest/bin/sdkmanager"
if not tool.exists():
    archive = pathlib.Path("/tmp/android-cli.zip")
    urllib.request.urlretrieve("https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip", archive)
    with zipfile.ZipFile(archive) as pack:
        pack.extractall(sdk / "cmdline-tools")
    (sdk / "cmdline-tools/cmdline-tools").rename(sdk / "cmdline-tools/latest")
    for path in tool.parent.iterdir():
        path.chmod(0o755)
subprocess.run([str(tool), f"--sdk_root={sdk}", "--licenses"], input="y\n" * 60, text=True, check=True, stdout=subprocess.DEVNULL)
subprocess.run([str(tool), f"--sdk_root={sdk}", "platforms;android-35", "build-tools;35.0.0", "build-tools;34.0.0", "platform-tools"], check=True)
