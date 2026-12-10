package com.ltseverydayyou.androidmcp;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.VibrationEffect;
import android.os.Vibrator;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

final class Tools implements McpServer.Backend {
    private final Context ctx;
    private final AppState state;
    private final FileStore files;
    private final VideoTools video;
    private final AppTools apps;
    private final UploadStore uploads;
    private static final JSONObject STR = Json.obj("type", "string", "maxLength", 32000);
    private static final JSONObject INT = Json.obj("type", "integer");
    private static final JSONObject NUM = Json.obj("type", "number");
    private static final JSONObject BOOL = Json.obj("type", "boolean");
    Tools(Context ctx) {
        this.ctx = ctx; state = AppState.get(ctx); files = new FileStore(ctx); video = new VideoTools(ctx, files, state);
        apps = new AppTools(ctx, state, files);
        uploads = new UploadStore(new java.io.File(ctx.getFilesDir(), "file-uploads"), files::uploadTarget);
    }
    private static final JSONArray CATALOG = buildCatalog();
    static JSONArray catalog() { return CATALOG; }
    private static JSONArray buildCatalog() {
        JSONArray out = new JSONArray();
        add(out, "get_capabilities", "Read current Android permissions and actual Accessibility, Shizuku, root, shell, notification and folder availability. Start here.", true, Json.obj());
        add(out, "get_file_access", "Report full-storage permission, storage path, file backends and root names. All-files access is granted in the app Files tab. Other apps private data needs sufficient root permissions, not merely Shizuku.", true, Json.obj());
        add(out, "get_device_info", "Read device model, Android version, display, battery, memory, storage and network transport.", true, Json.obj());
        add(out, "inspect_screen", "Read a bounded accessibility tree of visible screen elements. Password text is omitted. Node IDs change as the screen changes. Requires Accessibility.", true, Json.obj("limit", INT));
        add(out, "take_screenshot", "Capture the current display as a JPEG image. Requires Accessibility and Android 11+. Android blocks secure content.", true, Json.obj("width", INT, "quality", INT));
        JSONObject videoRoot = choice("workspace", "storage");
        add(out, "inspect_video", "Inspect a local video in workspace or shared storage: dimensions, duration, frame count, codec, FPS and audio tracks. No root required.", true, Json.obj("root", videoRoot, "path", STR), "path");
        add(out, "get_video_frames", "Return up to eight JPEG frames from local video by nearest timestamp or exact zero-based frame index (Android 9+). Actual timestamp is not exposed by Android's retriever.", true,
            Json.obj("root", videoRoot, "path", STR, "start_seconds", NUM, "interval_seconds", NUM, "count", INT, "frame_index", INT, "frame_step", INT, "max_width", INT, "max_height", INT, "jpeg_quality", INT), "path");
        add(out, "capture_screen_video", "Explicitly record visible display to an MP4 in workspace or storage. Android 11+ Accessibility at 1-2 FPS, or backend=shizuku for native high-FPS screenrecord (requires command toggle and granted Shizuku). Up to 20 seconds, no audio; protected content remains blocked.", false,
            Json.obj("root", videoRoot, "backend", choice("accessibility", "shizuku"), "save_path", STR, "duration_seconds", NUM, "fps", INT, "max_width", INT, "max_height", INT, "overwrite", BOOL), "save_path");
        add(out, "get_live_frames", "Capture up to eight ordered JPEG screenshots with measured timing (0.5-2 FPS), or backend=shizuku for sampled frames from a short native screenrecord (1-30 requested FPS). Android 11+ Accessibility; no continuous stream.", true,
            Json.obj("backend", choice("accessibility", "shizuku"), "fps", NUM, "count", INT, "max_width", INT, "max_height", INT, "jpeg_quality", INT));
        add(out, "detect_motion", "Sample a local video and report pixel-change fractions, requested timestamps and changed bounding boxes. Up to 60 samples.", true,
            Json.obj("root", videoRoot, "path", STR, "start_seconds", NUM, "duration_seconds", NUM, "sample_fps", NUM, "threshold", INT, "min_changed_fraction", NUM, "max_width", INT, "max_height", INT), "path");
        add(out, "compare_frames", "Compare two images or requested timestamps of local videos, returning pixel-change metrics and optional before/after/difference-mask JPEG images.", true,
            Json.obj("root", videoRoot, "path_a", STR, "path_b", STR, "timestamp_a", NUM, "timestamp_b", NUM, "threshold", INT, "max_width", INT, "max_height", INT, "include_images", BOOL), "path_a");
        add(out, "tap", "Tap physical screen coordinates using Accessibility. User must enable Accessibility first.", false, Json.obj("x", INT, "y", INT, "duration", INT), "x", "y");
        add(out, "swipe", "Swipe between physical screen coordinates. Requires Accessibility.", false, Json.obj("x", INT, "y", INT, "x2", INT, "y2", INT, "duration", INT), "x", "y", "x2", "y2");
        add(out, "node_action", "Click, long_click, focus, scroll_forward, scroll_backward, or set_text on a fresh nodeId from inspect_screen. Check success and inspect again.", false, Json.obj("nodeId", STR, "action", choice("click", "long_click", "focus", "scroll_forward", "scroll_backward", "set_text"), "text", STR), "nodeId", "action");
        add(out, "global_action", "Android back, home, recents, notifications, quick_settings, lock, or power_dialog. Requires Accessibility.", false, Json.obj("action", choice("back", "home", "recents", "notifications", "quick_settings", "lock", "power_dialog")), "action");
        add(out, "list_apps", "List installed apps with pagination and optional name/package search. Limit 200.", true, Json.obj("query", STR, "offset", INT, "limit", INT, "system", BOOL));
        add(out, "launch_app", "Open the launcher activity of an installed Android package.", false, Json.obj("package", STR), "package");
        add(out, "open_url", "Open an http or https URL in an Android app/browser.", false, Json.obj("url", STR), "url");
        add(out, "list_files", "List files from workspace, selected shared folder, full storage, or filesystem. storage accepts relative paths; filesystem uses absolute paths. Optional backend: auto, app, shizuku, root. storage/filesystem support offset pagination. Call get_file_access first.", true, Json.obj("root", choice("workspace", "shared", "storage", "filesystem"), "backend", choice("auto", "app", "shizuku", "root"), "path", STR, "limit", INT, "offset", INT));
        add(out, "read_file", "Read up to 256 KiB as UTF-8 or base64 from workspace, shared, storage, or filesystem. Supports app, Shizuku and root backends. Reports truncation.", true, Json.obj("root", choice("workspace", "shared", "storage", "filesystem"), "backend", choice("auto", "app", "shizuku", "root"), "path", STR, "limit", INT, "base64", BOOL), "path");
        add(out, "write_file", "Write up to 256 KiB to workspace, shared, storage, or filesystem using the selected backend. Existing files require overwrite=true. Set base64=true for binary data.", false, Json.obj("root", choice("workspace", "shared", "storage", "filesystem"), "backend", choice("auto", "app", "shizuku", "root"), "path", STR, "content", Json.obj("type", "string", "maxLength", 350000), "base64", BOOL, "overwrite", BOOL), "path", "content");
        add(out, "make_directory", "Create a folder under workspace, shared, storage, or an absolute filesystem path. Supports app, Shizuku and root backends.", false, Json.obj("root", choice("workspace", "shared", "storage", "filesystem"), "backend", choice("auto", "app", "shizuku", "root"), "path", STR), "path");
        add(out, "delete_file", "Delete exactly one file in workspace, shared, storage, or filesystem using the selected backend. Directory deletion is not supported.", false, Json.obj("root", choice("workspace", "shared", "storage", "filesystem"), "backend", choice("auto", "app", "shizuku", "root"), "path", STR), "path");
        add(out, "import_chatgpt_file", "Download a ChatGPT attachment's full HTTPS download URL into the workspace, up to 20 MiB. Only OpenAI attachment hosts are accepted. Ask for the injected file's download URL, never a sandbox pathname.", false, Json.obj("url", STR, "name", STR, "overwrite", BOOL), "url", "name");
        add(out, "run_shell", "Run a bounded shell command in app, shizuku, root, termux, or auto mode. Requires the owner's command toggle. Termux is explicit only and needs its own setup. Auto keeps the app/Shizuku/root behavior. Timeout max 30 seconds; output max 64000. Never use to evade consent or read credentials.", false, Json.obj("command", STR, "mode", choice("auto", "app", "shizuku", "root", "termux"), "timeout", INT, "limit", INT), "command");
        add(out, "get_termux_status", "Inspect optional Termux support: installed apps, command permission, owner toggles and setup instructions. Does not execute a command or verify Termux's private allow-external-apps setting.", true, Json.obj());
        add(out, "run_termux", "Run code or shell scripts in the owner's Termux environment with stdout, stderr and exit status. Requires Termux setup and both command and Termux toggles. Uses bash -lc with a 30-second maximum timeout. Python/Node and other runtimes must be installed in Termux. wait=false returns a jobId immediately; poll get_termux_job. Missing callbacks leave execution unconfirmed; inspect before retrying.", false,
            Json.obj("command", STR, "workdir", STR, "stdin", STR, "timeout", INT, "limit", INT, "wait", BOOL), "command");
        add(out, "open_termux_session", "Request a new interactive Termux terminal session (tab). Optionally run a command before opening its shell. Returns a tracking jobId, not proof that a visible tab opened. focus=true brings Termux forward; false keeps the current app. Results arrive when the session is closed, including pressing Enter at Termux's completed-process prompt. title is the command label. Requires Termux setup and owner command toggles.", false,
            Json.obj("command", STR, "workdir", STR, "title", STR, "focus", BOOL));
        add(out, "termux_api", "Run a Termux:API CLI executable such as termux-battery-status, termux-wifi-connectioninfo, termux-clipboard-get, termux-volume or termux-tts-speak. Requires the matching Termux:API companion, pkg install termux-api, its Android permissions and the owner's command/Termux toggles. args are literal strings, not shell syntax. Do not send messages or change accounts without the user's request.", false,
            Json.obj("command", STR, "args", Json.obj("type", "array", "items", Json.obj("type", "string", "maxLength", 4096), "maxItems", 64), "stdin", STR, "timeout", INT, "limit", INT, "wait", BOOL), "command");
        add(out, "get_termux_job", "Read a previously requested Termux command/session result. Results include bounded stdout/stderr, exit code, timeout and truncation indicators. waitMs optionally waits up to 10 seconds. Finished results expire after 15 minutes; app process exit clears history.", true,
            Json.obj("jobId", STR, "waitMs", INT), "jobId");
        add(out, "get_notifications", "Read current notifications only after the owner enables notification access. Notification text may contain private data.", true, Json.obj("limit", INT));
        add(out, "clipboard", "Read or replace clipboard text. Android requires Android MCP to be foreground for reads. No background clipboard access is attempted.", false, Json.obj("action", choice("read", "write"), "text", STR), "action");
        add(out, "audio", "Read stream volume or change it when volume is supplied. Streams: music, ring, notification, alarm. Android may deny changes controlled by Do Not Disturb.", false, Json.obj("stream", choice("music", "ring", "notification", "alarm"), "volume", INT));
        add(out, "vibrate", "Vibrate for 10 to 2000 milliseconds.", false, Json.obj("duration", INT));
        add(out, "get_logs", "Read bounded bridge operation logs. Logs record tool names and status, never command contents or runtime keys.", true, Json.obj());
        JSONObject realRoot = choice("workspace", "storage", "filesystem");
        JSONObject localRoot = choice("workspace", "storage");
        JSONObject backend = choice("auto", "app", "shizuku", "root");
        add(out, "stat_path", "Inspect metadata for a workspace, storage, or filesystem path.", true, Json.obj("root", realRoot, "backend", backend, "path", STR), "path");
        add(out, "hash_file", "Compute SHA-256 for a regular file up to 512 MiB.", true, Json.obj("root", realRoot, "backend", backend, "path", STR), "path");
        add(out, "read_file_chunk", "Read up to 256 KiB of base64 bytes at a byte offset. Returns the chunk hash, next offset, file size, and EOF.", true,
            Json.obj("root", realRoot, "backend", backend, "path", STR, "offset", INT, "length", INT), "path");
        add(out, "begin_file_upload", "Reserve a workspace or storage destination for a resumable upload up to 512 MiB. Provide the total size and expected SHA-256.", false,
            Json.obj("root", localRoot, "path", STR, "size_bytes", INT, "sha256", STR, "overwrite", BOOL), "path", "size_bytes", "sha256");
        add(out, "list_file_uploads", "Get current uploads and byte offsets so an interrupted upload can resume.", true, Json.obj());
        add(out, "write_file_chunk", "Write up to 256 KiB of base64 bytes at the current upload offset. Identical previously accepted chunks can be retried.", false,
            Json.obj("upload_id", STR, "offset", INT, "data", Json.obj("type", "string", "maxLength", 350000)), "upload_id", "offset", "data");
        add(out, "finish_file_upload", "Verify the uploaded size and SHA-256, then publish the complete file at its destination.", false,
            Json.obj("upload_id", STR), "upload_id");
        add(out, "cancel_file_upload", "Discard the staging file and metadata for one unfinished upload.", false, Json.obj("upload_id", STR), "upload_id");
        add(out, "get_package_info", "Inspect one installed package's version, requested permissions, signing fingerprints, APK paths, and split names.", true,
            Json.obj("package", STR), "package");
        add(out, "inspect_apk", "Inspect Android package metadata for a standalone or base APK in workspace or storage.", true,
            Json.obj("root", localRoot, "path", STR), "path");
        add(out, "export_package", "Copy the installed base and split APKs of one package into a new workspace folder.", false,
            Json.obj("package", STR, "path", STR), "package", "path");
        add(out, "install_package", "Install one standalone APK from shared storage through Shizuku. Checks the requested package and optional SHA-256. Replacement requires replace=true.", false,
            Json.obj("package", STR, "path", STR, "replace", BOOL, "test_only", BOOL, "sha256", STR), "package", "path");
        add(out, "restart_app", "Force-stop and relaunch the exact installed package through Shizuku.", false, Json.obj("package", STR), "package");
        add(out, "read_logcat", "Read bounded Android logs for one PID or running app main process through Shizuku.", true,
            Json.obj("package", STR, "pid", INT, "buffer", choice("main", "system", "crash"), "priority", choice("V", "D", "I", "W", "E", "F"), "limit", INT));
        add(out, "get_app_exit_history", "Read recent exit reasons for one package. Other packages require Shizuku.", true, Json.obj("package", STR), "package");
        add(out, "get_app_memory", "Read a bounded Android meminfo report for one package through Shizuku.", true, Json.obj("package", STR), "package");
        JSONObject selector = Json.obj("package", STR, "view_id", STR, "text_contains", STR, "description_contains", STR, "limit", INT);
        add(out, "find_nodes", "Find visible accessibility nodes by package, view ID, text, or content description.", true, selector);
        add(out, "wait_for_node", "Wait for an accessibility selector to match a visible node, up to 20 seconds.", true,
            Json.obj("package", STR, "view_id", STR, "text_contains", STR, "description_contains", STR, "limit", INT, "timeout_ms", INT));
        return out;
    }
    private static JSONObject choice(String... values) { return Json.obj("type", "string", "enum", Json.arr((Object[]) values)); }
    private static void add(JSONArray out, String name, String desc, boolean read, JSONObject props, String... req) {
        JSONObject schema = Json.obj("type", "object", "properties", props, "additionalProperties", false);
        if (req.length > 0) { try { schema.put("required", Json.arr((Object[]) req)); } catch (Exception e) { throw new IllegalArgumentException(e); } }
        out.put(Json.obj("name", name, "description", desc, "inputSchema", schema,
            "annotations", Json.obj("readOnlyHint", read, "destructiveHint", !read, "openWorldHint", true)));
    }
    @Override public JSONArray list() { return catalog(); }
    private static int num(JSONObject args, String key, int def, int min, int max) {
        if (!args.has(key)) return def;
        Object val = args.opt(key);
        if (!(val instanceof Number) || ((Number) val).doubleValue() != ((Number) val).intValue()) throw new IllegalArgumentException(key + " must be an integer.");
        int n = ((Number) val).intValue();
        if (n < min || n > max) throw new IllegalArgumentException(key + " must be " + min + "–" + max);
        return n;
    }
    private static String str(JSONObject args, String key, String def) {
        if (!args.has(key)) return def;
        Object val = args.opt(key);
        if (!(val instanceof String)) throw new IllegalArgumentException(key + " must be a string.");
        return (String) val;
    }
    private ScreenService screen() {
        ScreenService service = ScreenService.live;
        if (service == null) throw new IllegalStateException("Enable Android MCP in Android Accessibility settings first.");
        return service;
    }
    private JSONObject fileInspect(String name, JSONObject a, String root, String path) throws Exception {
        String op = name.equals("stat_path") ? "stat" : name.equals("hash_file") ? "hash" : "chunk";
        int offset = num(a, "offset", 0, 0, Integer.MAX_VALUE);
        int length = num(a, "length", ChunkFiles.CHUNK, 1, ChunkFiles.CHUNK);
        if (!root.equals("workspace")) return files.direct(op, a);
        String backend = str(a, "backend", "auto");
        if (!backend.equals("auto") && !backend.equals("app")) throw new IllegalArgumentException("Workspace uses the app backend");
        java.io.File file = files.file(path);
        if (op.equals("stat")) return ChunkFiles.stat(file);
        if (op.equals("hash")) return Json.obj("path", file.getPath(), "size_bytes", file.length(), "sha256", ChunkFiles.sha256(file));
        return ChunkFiles.read(file, offset, length);
    }
    private JSONObject findNodes(JSONObject a, int timeout) throws Exception {
        String pkg = str(a, "package", "");
        String view = str(a, "view_id", "");
        String text = str(a, "text_contains", "");
        String desc = str(a, "description_contains", "");
        if (pkg.isEmpty() && view.isEmpty() && text.isEmpty() && desc.isEmpty()) throw new IllegalArgumentException("Provide at least one selector field");
        int limit = num(a, "limit", 20, 1, 100);
        long start = android.os.SystemClock.elapsedRealtime();
        while (true) {
            JSONObject found = screen().findNodes(pkg, view, text, desc, limit);
            long elapsed = android.os.SystemClock.elapsedRealtime() - start;
            if (found.getBoolean("matched") || elapsed >= timeout) {
                found.put("elapsed_ms", elapsed);
                found.put("timed_out", timeout > 0 && !found.getBoolean("matched"));
                return found;
            }
            Thread.sleep(Math.min(200, timeout - elapsed));
        }
    }
    private void validate(String name, JSONObject args) throws Exception {
        JSONObject schema = null; JSONArray all = catalog();
        for (int i = 0; i < all.length(); i++) if (all.getJSONObject(i).getString("name").equals(name)) schema = all.getJSONObject(i).getJSONObject("inputSchema");
        if (schema == null) throw new IllegalArgumentException("Unknown tool: " + name);
        JSONObject props = schema.getJSONObject("properties");
        for (java.util.Iterator<String> it = args.keys(); it.hasNext();) {
            String key = it.next();
            if (!props.has(key)) throw new IllegalArgumentException("Unknown argument: " + key);
            JSONObject prop = props.getJSONObject(key); Object val = args.get(key); String type = prop.getString("type");
            if (type.equals("string") && (!(val instanceof String) || ((String) val).length() > prop.optInt("maxLength", 32000))) throw new IllegalArgumentException(key + " must be a bounded string");
            if (type.equals("boolean") && !(val instanceof Boolean)) throw new IllegalArgumentException(key + " must be boolean");
            if (type.equals("integer") && (!(val instanceof Number) || ((Number) val).doubleValue() != ((Number) val).intValue())) throw new IllegalArgumentException(key + " must be integer");
            if (type.equals("number") && (!(val instanceof Number) || !Double.isFinite(((Number)val).doubleValue()))) throw new IllegalArgumentException(key + " must be a finite number");
            if (type.equals("array")) {
                if (!(val instanceof JSONArray) || ((JSONArray) val).length() > prop.optInt("maxItems", 64)) throw new IllegalArgumentException(key + " must be a bounded array");
                JSONArray items = (JSONArray) val;
                for (int j = 0; j < items.length(); j++) if (!(items.get(j) instanceof String) || items.getString(j).length() > 4096) throw new IllegalArgumentException(key + " must contain bounded strings");
            }
            JSONArray opts = prop.optJSONArray("enum");
            if (opts != null) { boolean found = false; for (int j = 0; j < opts.length(); j++) if (opts.get(j).equals(val)) found = true; if (!found) throw new IllegalArgumentException("Invalid " + key); }
        }
        JSONArray req = schema.optJSONArray("required");
        if (req != null) for (int i = 0; i < req.length(); i++) if (!args.has(req.getString(i))) throw new IllegalArgumentException("Missing " + req.getString(i));
    }
    @Override public JSONObject call(String name, JSONObject a) throws Exception {
        validate(name, a);
        if (!state.running) throw new IllegalStateException("Bridge is stopped.");
        state.calls++; state.log("Tool: " + name);
        if (VideoTools.handles(name)) return video.call(name, a);
        Object value;
        String root = str(a, "root", "workspace"); String path = str(a, "path", "");
        if ((root.equals("storage") || root.equals("filesystem")) && (name.equals("list_files") || name.equals("read_file") || name.equals("write_file") || name.equals("make_directory") || name.equals("delete_file"))) {
            String op = name.equals("list_files") ? "list" : name.equals("read_file") ? "read" : name.equals("write_file") ? "write" : name.equals("make_directory") ? "mkdir" : "delete";
            if (a.has("limit")) num(a, "limit", 100, 1, op.equals("list") ? 300 : 262144);
            if (a.has("offset")) num(a, "offset", 0, 0, 1000000);
            JSONObject result = files.direct(op, a);
            return Json.obj("content", Json.arr(Json.obj("type", "text", "text", result.toString())), "structuredContent", result);
        }
        switch (name) {
            case "get_capabilities": value = Json.obj("android", Build.VERSION.RELEASE, "sdk", Build.VERSION.SDK_INT,
                "version", BuildConfig.VERSION_NAME, "tool_count", catalog().length(),
                "file_uploads", Json.obj("roots", Json.arr("workspace", "storage"), "max_file_bytes", ChunkFiles.MAX_FILE, "max_chunk_bytes", ChunkFiles.CHUNK),
                "accessibility", ScreenService.live != null, "screenshots", ScreenService.live != null && Build.VERSION.SDK_INT >= 30,
                "shizukuRunning", state.priv.available(), "shizukuGranted", state.priv.ready(), "rootGranted", state.priv.root,
                "shellEnabled", state.prefs.getBoolean("shell", false), "notificationAccess", NoticeService.live != null,
                "sharedFolder", !state.prefs.getString("tree", "").isEmpty(), "fileRoots", Json.arr("workspace", "shared", "storage", "filesystem"), "fileAccess", FileStore.access(ctx),
                "video", Json.obj("file_analysis", true, "exact_frame_index", Build.VERSION.SDK_INT >= 28, "screen_capture", ScreenService.live != null && Build.VERSION.SDK_INT >= 30, "max_live_fps", 2, "shizuku_high_fps", ScreenService.live != null && Build.VERSION.SDK_INT >= 30 && state.priv.ready() && state.prefs.getBoolean("shell", false), "max_recording_seconds", 20),
                "termux", state.termux.status(), "directAuth", "Bearer token from Android MCP app", "tunnel", state.tunnel); break;
            case "get_file_access": value = FileStore.access(ctx); break;
            case "get_device_info": value = device(); break;
            case "inspect_screen": value = screen().snapshot(num(a, "limit", 180, 1, 500)); break;
            case "take_screenshot": return Json.obj("content", Json.arr(screen().screenshot(num(a, "width", 1080, 240, 1920), num(a, "quality", 78, 30, 95))));
            case "tap": value = screen().gesture(num(a, "x", 0, 0, 20000), num(a, "y", 0, 0, 20000), num(a, "x", 0, 0, 20000), num(a, "y", 0, 0, 20000), num(a, "duration", 60, 1, 2000)); break;
            case "swipe": value = screen().gesture(num(a, "x", 0, 0, 20000), num(a, "y", 0, 0, 20000), num(a, "x2", 0, 0, 20000), num(a, "y2", 0, 0, 20000), num(a, "duration", 400, 50, 5000)); break;
            case "node_action": value = screen().nodeAction(a.getString("nodeId"), a.getString("action"), str(a, "text", "")); break;
            case "global_action": value = screen().global(a.getString("action")); break;
            case "list_apps": value = apps(a); break;
            case "launch_app":
                String pkg = a.getString("package"); if (!pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) throw new IllegalArgumentException("Invalid package");
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch == null) throw new IllegalArgumentException("No launcher activity for this package");
                ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); value = Json.obj("launched", pkg); break;
            case "open_url":
                Uri url = Uri.parse(a.getString("url")); if ((!"https".equals(url.getScheme()) && !"http".equals(url.getScheme())) || url.getHost() == null) throw new IllegalArgumentException("An http or https URL is required.");
                ctx.startActivity(new Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); value = Json.obj("opened", true); break;
            case "list_files": value = Json.obj("files", files.list(root, path, num(a, "limit", 100, 1, 300))); break;
            case "read_file": value = files.read(root, path, num(a, "limit", 64000, 1, 262144), a.optBoolean("base64")); break;
            case "write_file":
                byte[] data = a.optBoolean("base64") ? android.util.Base64.decode(a.getString("content"), android.util.Base64.DEFAULT) : a.getString("content").getBytes(StandardCharsets.UTF_8);
                if (data.length > 262144) throw new IllegalArgumentException("File content exceeds 256 KiB");
                value = files.write(root, path, data, a.optBoolean("overwrite")); break;
            case "make_directory": value = files.mkdir(root, path); break;
            case "delete_file": value = files.delete(root, path); break;
            case "import_chatgpt_file": value = download(a.getString("url"), a.getString("name"), a.optBoolean("overwrite")); break;
            case "run_shell":
                if (!state.prefs.getBoolean("shell", false)) throw new IllegalStateException("Enable shell commands in the app first.");
                value = str(a, "mode", "auto").equals("termux") ? state.termux.run(a) : state.priv.run(a.getString("command"), str(a, "mode", "auto"), num(a, "timeout", 10000, 100, 30000), num(a, "limit", 16000, 1024, 64000)); break;
            case "get_termux_status": value = state.termux.status(); break;
            case "run_termux": value = state.termux.run(a); break;
            case "open_termux_session": value = state.termux.session(a); break;
            case "termux_api": value = state.termux.api(a); break;
            case "get_termux_job": value = state.termux.get(a); break;
            case "get_notifications":
                NoticeService notice = NoticeService.live; if (notice == null) throw new IllegalStateException("Enable notification access in the app first.");
                value = Json.obj("notifications", notice.read(num(a, "limit", 20, 1, 100))); break;
            case "clipboard": value = clip(a); break;
            case "audio": value = audio(a); break;
            case "vibrate":
                Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                if (vib == null || !vib.hasVibrator()) throw new IllegalStateException("Device has no vibrator");
                vib.vibrate(VibrationEffect.createOneShot(num(a, "duration", 100, 10, 2000), VibrationEffect.DEFAULT_AMPLITUDE)); value = Json.obj("success", true); break;
            case "get_logs": value = Json.obj("logs", state.logs()); break;
            case "stat_path": case "hash_file": case "read_file_chunk": value = fileInspect(name, a, root, path); break;
            case "begin_file_upload": value = uploads.begin(root, path, num(a, "size_bytes", 0, 0, ChunkFiles.MAX_FILE), a.getString("sha256"), a.optBoolean("overwrite")); break;
            case "list_file_uploads": value = uploads.list(); break;
            case "write_file_chunk": value = uploads.write(a.getString("upload_id"), num(a, "offset", 0, 0, ChunkFiles.MAX_FILE), a.getString("data")); break;
            case "finish_file_upload": value = uploads.finish(a.getString("upload_id")); break;
            case "cancel_file_upload": value = uploads.cancel(a.getString("upload_id")); break;
            case "get_package_info": value = apps.packageInfo(a.getString("package")); break;
            case "inspect_apk": value = apps.inspectApk(root, path); break;
            case "export_package": value = apps.exportPackage(a.getString("package"), path); break;
            case "install_package": value = apps.installPackage(a.getString("package"), path, a.optBoolean("replace"), a.optBoolean("test_only"), str(a, "sha256", "")); break;
            case "restart_app": value = apps.restart(a.getString("package")); break;
            case "read_logcat": value = apps.logs(str(a, "package", ""), num(a, "pid", 0, 1, Integer.MAX_VALUE), str(a, "buffer", "main"), str(a, "priority", "I"), num(a, "limit", 200, 1, 1000)); break;
            case "get_app_exit_history": value = apps.exitHistory(a.getString("package")); break;
            case "get_app_memory": value = apps.memory(a.getString("package")); break;
            case "find_nodes": value = findNodes(a, 0); break;
            case "wait_for_node": value = findNodes(a, num(a, "timeout_ms", 5000, 1, 20000)); break;
            default: throw new IllegalArgumentException("Unknown tool");
        }
        JSONObject obj = value instanceof JSONObject ? (JSONObject) value : Json.obj("data", value);
        return Json.obj("content", Json.arr(Json.obj("type", "text", "text", obj.toString())), "structuredContent", obj);
    }
    private JSONObject device() {
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo(); ctx.getSystemService(ActivityManager.class).getMemoryInfo(mem);
        Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        StatFs disk = new StatFs(ctx.getFilesDir().getPath());
        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class); Network net = cm.getActiveNetwork();
        NetworkCapabilities caps = cm.getNetworkCapabilities(net);
        return Json.obj("model", Build.MODEL, "manufacturer", Build.MANUFACTURER, "android", Build.VERSION.RELEASE, "sdk", Build.VERSION.SDK_INT,
            "display", Json.obj("width", dm.widthPixels, "height", dm.heightPixels, "density", dm.density),
            "battery", bat == null ? null : Json.obj("level", bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), "scale", bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100), "charging", bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0),
            "memory", Json.obj("available", mem.availMem, "total", mem.totalMem, "low", mem.lowMemory),
            "storage", Json.obj("available", disk.getAvailableBytes(), "total", disk.getTotalBytes()),
            "network", Json.obj("connected", caps != null, "wifi", caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI), "cellular", caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR), "vpn", caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)));
    }
    private JSONObject apps(JSONObject a) throws Exception {
        PackageManager pm = ctx.getPackageManager(); List<JSONObject> rows = new ArrayList<>();
        String q = str(a, "query", "").toLowerCase(java.util.Locale.ROOT);
        for (ApplicationInfo app : pm.getInstalledApplications(0)) {
            boolean system = (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!a.optBoolean("system") && system) continue;
            String label = pm.getApplicationLabel(app).toString();
            if (!q.isEmpty() && !(label + " " + app.packageName).toLowerCase(java.util.Locale.ROOT).contains(q)) continue;
            rows.add(Json.obj("package", app.packageName, "label", label, "system", system, "enabled", app.enabled));
        }
        rows.sort(Comparator.comparing(o -> o.optString("label"), String.CASE_INSENSITIVE_ORDER));
        int offset = num(a, "offset", 0, 0, 20000); int limit = num(a, "limit", 100, 1, 200); JSONArray out = new JSONArray();
        for (int i = offset; i < rows.size() && out.length() < limit; i++) out.put(rows.get(i));
        return Json.obj("apps", out, "total", rows.size(), "nextOffset", offset + out.length() < rows.size() ? offset + out.length() : null);
    }
    private JSONObject clip(JSONObject a) throws Exception {
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                ClipboardManager cm = ctx.getSystemService(ClipboardManager.class);
                if (a.optString("action").equals("write")) { cm.setPrimaryClip(ClipData.newPlainText("Android MCP", str(a, "text", ""))); result.complete(Json.obj("success", true)); }
                else {
                    if (!MainActivity.foreground) throw new IllegalStateException("Open Android MCP before reading clipboard. Android restricts background access.");
                    ClipData data = cm.getPrimaryClip(); result.complete(Json.obj("text", data == null || data.getItemCount() == 0 ? "" : Json.clip(data.getItemAt(0).getText(), 32000)));
                }
            } catch (Exception e) { result.completeExceptionally(e); }
        });
        return result.get(3, TimeUnit.SECONDS);
    }
    private JSONObject audio(JSONObject a) throws Exception {
        AudioManager am = ctx.getSystemService(AudioManager.class); String name = str(a, "stream", "music");
        int stream = name.equals("ring") ? AudioManager.STREAM_RING : name.equals("notification") ? AudioManager.STREAM_NOTIFICATION : name.equals("alarm") ? AudioManager.STREAM_ALARM : AudioManager.STREAM_MUSIC;
        int max = am.getStreamMaxVolume(stream);
        if (a.has("volume")) am.setStreamVolume(stream, num(a, "volume", 0, 0, max), 0);
        return Json.obj("stream", name, "volume", am.getStreamVolume(stream), "max", max);
    }
    private JSONObject download(String url, String name, boolean overwrite) throws Exception {
        URL target = new URL(url); long deadline = System.currentTimeMillis() + 45000;
        for (int redirects = 0; redirects < 5; redirects++) {
            String host = target.getHost().toLowerCase(java.util.Locale.ROOT);
            boolean allowed = host.equals("chatgpt.com") || host.endsWith(".oaiusercontent.com") || host.endsWith(".blob.core.windows.net") && host.startsWith("oai") || host.endsWith(".amazonaws.com") && host.startsWith("oaisdmntpr");
            if (!target.getProtocol().equals("https") || !allowed || target.getUserInfo() != null || target.getPort() != -1 && target.getPort() != 443) throw new IllegalArgumentException("Only HTTPS OpenAI attachment URLs are accepted.");
            HttpURLConnection conn = (HttpURLConnection) target.openConnection(); conn.setConnectTimeout(8000); conn.setReadTimeout(10000); conn.setInstanceFollowRedirects(false);
            try {
                int code = conn.getResponseCode();
                if (code >= 300 && code <= 399) { target = new URL(target, conn.getHeaderField("Location")); continue; }
                if (code != 200) throw new IllegalStateException("Download returned HTTP " + code);
                if (conn.getContentLengthLong() > 20 * 1024 * 1024) throw new IllegalArgumentException("File exceeds 20 MiB");
                ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
                try (InputStream in = conn.getInputStream()) {
                    while ((n = in.read(buf)) != -1) {
                        if (out.size() + n > 20 * 1024 * 1024 || System.currentTimeMillis() > deadline) throw new IllegalStateException("Download limit exceeded");
                        out.write(buf, 0, n);
                    }
                }
                return files.write("workspace", name, out.toByteArray(), overwrite);
            } finally { conn.disconnect(); }
        }
        throw new IllegalArgumentException("Too many redirects");
    }
}
