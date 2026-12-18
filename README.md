# Android MCP

A native Android MCP server by Vyperia. Version 1.2.0 adds package inspection and deployment, app diagnostics, resumable file transfer, and accessibility selectors. The app also supports video capture and analysis, optional Termux commands, interactive terminal sessions, and Termux:API. The interface uses the shared dark layout from [Roblox MCP Bridge](https://gitlab.com/ltseverydayyou/roblox-mcp-bridge).

[Download the APK](https://gitlab.com/ltseverydayyou/android-mcp/-/releases) · [Source](https://gitlab.com/ltseverydayyou/android-mcp)

**Installing v1.0.2:** This release uses a new signing key. Uninstall v1.0.0 or v1.0.1 before installing; Android cannot update those versions in place. Uninstalling removes the app's settings, saved keys and private workspace, so copy anything you need first. Re-enable the required Android permissions after installation. Keep the new signing key for subsequent updates.

## Requirements

- Android 8.0 or newer on an ARM64 device.
- No PC, Termux, root, or Shizuku required for the basic server.
- Enable Accessibility for screen inspection, gestures, navigation and text entry. Accessibility screenshots need Android 11 or newer. Android's secure-screen restrictions still apply.
- Shizuku and root are separate optional command backends. Start and authorize Shizuku, or request root in the app. Enable the shell tool separately.

## Optional Termux support

Open **Setup → Termux** to connect an existing Termux installation. The basic Android MCP server still works without it.

1. Install and open Termux once so its environment can finish setting up.
2. Enable **command tools** and **Termux support** in Android MCP. Termux support is off by default and the choice is saved.
3. Tap **Grant Termux permission** and allow Android MCP to run commands. If the prompt is unavailable, open Android MCP's system **App settings → Permissions → Additional permissions**.
4. Use **Allow external apps in Termux → Apply setting**. Direct changes use an already granted Shizuku session with a compatible Termux build, or granted root. The app reads the actual setting, preserves other configuration, briefly opens Termux to reload its cached properties, then returns to Android MCP. If direct access is unavailable, use **Copy enable command** or **Copy disable command** and run it inside Termux. The switch is not an app-only preference; an unknown value must be read before it can be changed. Disabling it also blocks MCP Termux commands locally.
5. Return to Android MCP and tap **Check connection**. This runs a small test command. The app only shows **Connected** after Termux accepts execution. If Termux reports that external commands are disabled, the app pauses further requests and explains the missing setup step. Run the copied setup command inside Termux, then tap **Check again after setup**. Repeated taps cannot queue multiple connection tests.
6. Reconnect the ChatGPT plugin after updating so the new tool schemas are loaded.

| Tool | What it does |
| --- | --- |
| `get_termux_status` | Reports installed Termux/Termux:API versions, permission, owner toggles and setup commands; does not execute code |
| `run_termux` | Runs a shell command or multiline script in Termux with output and exit status; accepts `workdir`, `stdin`, `timeout`, `limit`, and `wait` |
| `open_termux_session` | Requests a new terminal session (tab), with optional startup `command`, `workdir`, `title` (command label) and `focus`; leaves an interactive shell open |
| `termux_api` | Executes a `termux-*` CLI command with literal `args` and optional `stdin`, `timeout`, `limit` and `wait` |
| `get_termux_job` | Reads a job by `jobId`, optionally waiting with `waitMs` |

For example, call `run_termux` with `{"command":"python -c 'print(2 + 2)'"}` if Python is installed. Other installed tools such as Node, Git and package CLIs work through the same command interface. Use `run_shell` with `mode: "termux"` to explicitly choose Termux from the existing shell tool. Automatic shell selection continues to use the existing app/Shizuku/root backends.

Background commands use Termux's `RUN_COMMAND` service and a bounded `timeout` process, with a maximum runtime of 30 seconds plus a two-second forced-stop grace period. `wait: false` returns a tracking ID immediately. Poll `get_termux_job` for `stdout`, `stderr`, `exitCode`, `timedOut` and `truncated`. Output shares a maximum 64000-byte budget. Nonzero exits are reported as failures. A missing callback is reported as **unconfirmed**, not as successful execution or confirmed cancellation; inspect before retrying. Completed results stay in memory for 15 minutes, with at most 48 tracked jobs and 12 active jobs.

Interactive sessions have no background-command timeout. `focus: false` requests creation without opening Termux over the current app; Android and Termux can still impose foreground-activity restrictions. A returned tracking ID confirms that a request was submitted, not that a visible session opened. Results arrive when the session is closed, including pressing Enter if Termux shows its completed-process prompt. Close a terminal inside Termux when finished. **Stop all** detaches tracking and cancels callback tokens; interactive Termux sessions stay open, while bounded background commands retain their timeout. Session tracking expires after 24 hours. The app never reads Termux's private files through Android permissions.

For Android APIs, install the **Termux:API companion app from the same installation source as Termux**, then run `pkg install termux-api` inside Termux. Open the companion once after installation, then grant the permissions needed by each feature. Interactive APIs may also need Display over other apps. If commands hang after an app crash, reopen the companion and check its battery restrictions. **Setup → Termux:API** lists both installation requirements, checks matching signing keys, opens the companion and its Android permission settings, and provides a **Test API** button that reads battery status. Examples include `termux-battery-status`, `termux-wifi-connectioninfo`, `termux-clipboard-get`, `termux-volume` and `termux-tts-speak`. The companion is optional for ordinary code execution and terminal sessions. Android restrictions, API permissions and missing packages are returned as errors. Nothing is installed automatically.

In **Setup → Appearance → Animations**, choose **Cinematic**, **Gentle** or **Off**. This setting saves immediately. Android's reduced-motion preference takes priority. Page transitions use opacity and transforms, stop when the app is hidden, and cancel previous transitions when you switch pages quickly. Status refreshes update capability cards only when their values change.

## Full file access

Open **Files → Grant all files access**, then enable Android's permission for Android MCP. This uses Android's special all-files settings page and does not ask the document picker to select the storage root. There are also Accessibility settings buttons on the **Server**, **Setup**, and **Files** pages.

| File root | Paths and permissions |
| --- | --- |
| `workspace` | App-private workspace; relative paths |
| `shared` | An optional folder selected with Android's document picker; relative paths |
| `storage` | Shared storage such as Downloads, DCIM, Documents and the storage root; relative or absolute paths |
| `filesystem` | Absolute paths such as `/storage/emulated/0`, `/data`, or `/system`; access depends on the selected backend |

For privileged paths, grant Shizuku or root, then enable **Files → Enable privileged file access** and choose a backend. `auto` uses ordinary Android permissions for shared storage where available, and a granted root/Shizuku backend for other paths or access failures. File tools also accept `backend: "app"`, `"shizuku"`, `"root"`, or `"auto"`. Structured file operations do not need the arbitrary-shell toggle.

All-files permission does not grant access to other apps' private data, and some `Android/data` locations remain restricted. Shizuku runs with shell permissions, while root can reach more protected locations subject to Android and SELinux restrictions. Call `get_file_access` to inspect actual grants and roots. Reconnect the ChatGPT plugin after updating to refresh its tool schemas.

## Connect with ChatGPT

1. Open Android MCP and go to **ChatGPT Tunnel**.
2. Create a tunnel in [OpenAI Platform](https://platform.openai.com/settings/organization/tunnels) and enter its `tunnel_…` ID.
3. Tap **Start server & tunnel**.
4. Wait for **Connected**. The client must be ready and have a successful control-plane poll without subsequent failures.
5. In ChatGPT, create a custom MCP plugin using **Tunnel**, select that same tunnel, and use **No Auth**. Review the capabilities and connect it.

Android MCP reuses previously saved credentials. For a fresh install or to replace a credential, paste a restricted runtime API key under **Connect your tunnel** and tap **Save API key** or **Start server & tunnel**. Leave the field blank to reuse the saved key. You can also use **Import tunnel credential** under **Connection status** to select a local plain-text file. The app encrypts its copy with Android Keystore. The source file stays where you selected it.

The tunnel retries dropped connections with bounded backoff while the service is active. OEM battery cleaners can still stop the app; allow unrestricted battery use and keep its foreground notification enabled.

The APK bundles the official [OpenAI tunnel-client 0.0.23](https://github.com/openai/tunnel-client/releases/tag/v0.0.23), verified against a pinned SHA-256 digest. Its Android DNS proxy and system CA export are adapted from Roblox MCP Bridge. TLS verification stays enabled.

## Connect with Claude

Open the **Claude** tab.

- **Claude Code on this phone.** Install Claude Code in Termux and sign in once. Turn on command tools and Termux support in **Setup**, then tap **Add to Claude Code**. The app runs `claude mcp add --transport http --scope user android …` in Termux with your bearer token. **Copy command** gives the same line to paste yourself.
- **Claude on a computer.** Turn on LAN access in **Setup** and restart the server. **Copy Claude Code command** gives a `claude mcp add` line that uses this phone's LAN address. **Copy Claude Desktop config** gives an `mcpServers` entry that connects through `npx mcp-remote`, which needs Node.js. Merge it into Claude → Settings → Developer → Edit Config, then restart Claude.
- **Ask Claude.** Write a prompt, or pick a preset or saved prompt, and choose a model. The app opens a new Termux session running Claude Code with that prompt and starts the server if needed. The prompt reaches Claude as one argument and is never parsed by the shell. Saved prompts stay on the phone.

Rotating the token means adding the server to Claude again.

### Chats in the app

**Claude → Chats** lists the Claude Code sessions stored in Termux, including ones you started in the terminal. You can search them, open one to read the full conversation with collapsible tool calls, continue it, stop a running reply, rename it or delete it. **Open in terminal** resumes the same session interactively in Termux with `claude --resume`. **New chat** starts a session from the app.

Replies run through `claude -p --output-format stream-json` and stream into the app. Choose a model and a permission mode for each message. Safe mode denies tools that would need approval. **Use this phone's MCP tools** allows `mcp__android` tools, so add Android MCP to Claude Code first.

The first time you use it, the app installs a small helper, `~/.android-mcp/claude_bridge.py`, into Termux and starts it on `127.0.0.1:17891`. Requests need a private token that only the app and the helper share. It needs Python in Termux (`pkg install python`), command tools and Termux support. Renamed titles are stored in `~/.android-mcp/titles.json`, and Claude Code's own session files are never modified.

### Models

**Claude → Models** shows your plan and, on request, sends one tiny test prompt per model (Opus, Sonnet, Haiku, Fable) to report which ones your account can use and which model version each alias resolves to. Available models differ by plan. On Pro, for example, Fable needs usage credits. Unavailable models are greyed out in the chat model picker. The check uses a small amount of your usage, and its test sessions are deleted afterwards.

## Connect another MCP client

Start the server, then tap **Copy client config**. Direct access uses Streamable HTTP at `http://127.0.0.1:17890/mcp` with an `Authorization: Bearer …` header. A different machine needs **LAN** enabled and the phone's reachable LAN IP entered under **Client host** before copying the configuration. Keep unencrypted direct HTTP inside a trusted network or a private VPN.

Direct and tunnel requests use the same authenticated server. The official client sends the local bearer token only to the loopback MCP endpoint using its [static header support](https://github.com/openai/tunnel-client/blob/v0.0.23/docs/configuration.md#configuration-reference). Browser origins are rejected. Direct mode uses only the configured port (17890 by default). Only the hosted tunnel needs a runtime credential. Its readiness listener uses an automatically allocated loopback port.

The WebView loads assets under a SHA-256 path. **Setup / Clear interface cache** rotates the path without deleting settings or interrupting the server.

The server supports MCP protocol versions `2024-11-05`, `2025-03-26`, `2025-06-18`, and `2025-11-25`. It uses JSON responses to HTTP POST requests. GET returns 405 because server-initiated SSE streams are not required by these tools. Initialization, ping, tools/list, tools/call, notifications, and bounded error responses are implemented.

## Tools

| Tool | Capability |
| --- | --- |
| `get_capabilities`, `get_file_access` | Current permission, storage roots and backend availability |
| `get_device_info` | Model, Android version, display, battery, memory, storage and network |
| `inspect_screen` | Visible accessibility nodes with immediate-use node IDs |
| `take_screenshot` | JPEG image content from the display |
| `tap`, `swipe` | Accessibility gestures |
| `node_action` | Click, long click, focus, scroll and set text |
| `global_action` | Back, home, recents, notification shade, quick settings, lock and power dialog |
| `list_apps`, `launch_app` | Find and open installed apps |
| `open_url` | Open an HTTP or HTTPS URL |
| `list_files`, `read_file`, `write_file` | Workspace, selected folder, full shared storage, or absolute filesystem paths |
| `make_directory`, `delete_file` | Make folders and remove individual files |
| `import_chatgpt_file` | Download complete OpenAI attachment URLs into the workspace |
| `run_shell` | App, Shizuku UserService, root, explicit Termux, or automatic backend |
| `get_termux_status`, `run_termux`, `open_termux_session`, `termux_api`, `get_termux_job` | Optional Termux execution, sessions, API commands and job results |
| `get_notifications` | Current notifications after optional notification-listener permission |
| `clipboard` | Explicit read/write; Android MCP must be foreground for reads |
| `audio`, `vibrate` | Volume control and vibration |
| `get_logs` | Bounded operation and connection diagnostics |
| `stat_path`, `hash_file`, `read_file_chunk` | File metadata, SHA-256, and binary reads with byte offsets |
| `begin_file_upload`, `list_file_uploads`, `write_file_chunk`, `finish_file_upload`, `cancel_file_upload` | Resumable uploads to workspace or storage with final size and hash verification |
| `get_package_info`, `inspect_apk`, `export_package` | Inspect an installed package or local APK and export the installed base and split APKs |
| `install_package`, `restart_app` | Install a standalone APK from shared storage or relaunch an installed app through Shizuku |
| `read_logcat`, `get_app_exit_history`, `get_app_memory` | Inspect logs, exit reasons, and memory for a selected app or process |
| `find_nodes`, `wait_for_node` | Find or wait for visible nodes by package, view ID, text, or description |

Tools return permission errors when optional access is unavailable. App launching can be restricted by Android background-activity rules; Accessibility or opening Android MCP may be needed. Password field text is omitted from accessibility snapshots. Notification text can contain personal information; grant that permission only when wanted.

Regular file reads and writes are limited to 256 KiB. Attachment imports support 20 MiB and accept only HTTPS OpenAI attachment hosts, including validated redirect destinations. Workspace and selected-folder paths stay within their respective roots; direct storage paths require all-files permission or an enabled granted privileged backend. Absolute filesystem paths use the selected backend’s actual Android permissions. Directory deletion is not implemented. Shell commands time out after at most 30 seconds and return at most 64000 bytes. Shizuku uses `bindUserService`, not deprecated `newProcess`.

The persistent **Stop all** notification action stops listeners, tunnel processes and the active privileged session. The app does not auto-start at boot. Root grants are not retained across service sessions. Android accessibility and notification permissions can be revoked from system settings at any time.

For files up to 512 MiB, start an upload with `size_bytes` and `sha256`, then send base64 chunks of up to 256 KiB. Resume from the offset returned by `list_file_uploads`. `finish_file_upload` checks the complete digest and publishes the file. Uploads to `storage` use the app's All files access permission. To install a standalone APK, upload it to `storage`, then call `install_package` with the same path and expected Android package name. `export_package` writes an installed APK set to the workspace.

## Build

Use JDK 17, Python 3, Android SDK 35, and Gradle 8.9. The wrapper bootstrap fetches Gradle's official wrapper JAR and verifies its pinned SHA-256 digest; the Gradle distribution is checksum-verified too:

```sh
python3 scripts/prepare-tunnel.py
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

For a signed release, set `ANDROID_KEYSTORE` to the private keystore path, `ANDROID_STORE_PASS`, and `ANDROID_KEY_PASS`. The signing alias is `android-mcp`. Then run:

```sh
python3 scripts/build-release.py
```

The release output is `release/AndroidMcp-v1.3.0.apk` with `SHA256SUMS`. Release filenames and tags follow `versionName` in `app/build.gradle`. Debug builds use the separate `com.ltseverydayyou.androidmcp.debug` package so they can be installed alongside a release. Keep the same private signing key for release updates.

GitLab CI verifies regular commits. A manually triggered pipeline with `PUBLISH_RELEASE=1` builds, verifies, signs, uploads to the generic package registry and creates a GitLab release. Supply the signing keystore as `ANDROID_KEYSTORE_B64` and both passwords as private CI variables. Prefer masked, hidden and protected project variables. The release job uses GitLab's job token for package upload and release publishing.

## Validation

Protocol tests cover authentication, denied browser origins, initialization/version negotiation, malformed calls, notification handling, tool errors, string request IDs and loopback-only tunnel binding. Runtime-key tests cover the default-off setting, encrypted restoration, replacement, deletion, fresh encryption nonces, tamper rejection and an unavailable device key. Termux job tests cover callback correlation, duplicate results, missing callbacks, expiry, active-job limits, cleanup, UTF-8 byte budgets and timeout exit codes. Android lint and release signature verification are part of the release build. UI layout is checked at small phone and desktop widths. A physical device is still needed to validate the OEM-specific Accessibility, Shizuku, root and battery permission flows and an actual account's tunnel connection.

## References and attribution

- [Termux RUN_COMMAND interface and setup](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent)
- [Termux:API installation and commands](https://wiki.termux.com/wiki/Termux:API)

- [Android AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)
- [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use)
- [Shizuku developer guide](https://github.com/RikkaApps/Shizuku-API#userservice)
- [MCP 2025-11-25 transports](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)
- [GitLab release API](https://docs.gitlab.com/api/releases/)
- [GitLab CI variables](https://docs.gitlab.com/ci/variables/)

Shared CSS and Android tunnel helpers derive from Vyperia's Roblox MCP Bridge, a continuation of upio/notpoiu's original MCP project. See [LICENSE](LICENSE). Bundled tunnel-client notices and dependency licenses are included under the APK's `assets/licenses/openai-tunnel-client` directory.


## Video analysis (v1.1.3)

Adds six native video tools (35 total). No FFmpeg, Termux or root installation is required for file analysis or Accessibility capture.

- inspect_video: local video metadata, dimensions, rotation, duration, average FPS, codec, frame count and audio stream count.
- get_video_frames: up to eight JPEG images by nearest timestamp or exact zero-based index (Android 9+). Android does not expose actual decoded presentation timestamps through MediaMetadataRetriever.
- get_live_frames: capture up to eight frames at 0.5–2 FPS via Accessibility (Android 11+); optional backend=shizuku samples a short native recording at requested rates of 1–30 FPS.
- capture_screen_video: record a silent MP4 for 1–20 seconds. Accessibility mode supports 1–2 FPS; optional backend=shizuku uses Android's native screenrecord at its actual device-dependent rate.
- detect_motion: report pixel-change fractions, bounding boxes and requested sample times (up to 60 samples).
- compare_frames: compare local images or video timestamps, optionally returning before/after JPEGs and a difference mask.

Video files use root=workspace (default) or root=storage (requires All files access). Recording destinations must already have a parent folder and use .mp4; overwrite is opt-in. Existing Accessibility permission is required for screen capture. High-FPS capture additionally requires the command toggle and granted Shizuku; it never requests secure-display recording. Live responses are finite batches, not a continuous stream. Android and the device's decoder/encoder determine format support, latency, rotation behavior and observed capture speed. File analysis is not a substitute for semantic object tracking.
