package com.ltseverydayyou.androidmcp;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    static volatile boolean foreground;
    private static final String ORIGIN = "https://android-mcp.local";
    private static final int REQUEST_TUNNEL_CREDENTIAL = 21;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final ExecutorService chats = Executors.newFixedThreadPool(3);
    private WebView web;
    private volatile String assetsPath;
    private String indexUrl;

    private void loadInterface(boolean reset) {
        try {
            java.security.MessageDigest hash = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            for (String file : new String[]{"index.html", "app.js", "app.css", "dashboard.css", "claude-chat.js", "claude-chat.css"}) {
                hash.update(file.getBytes(StandardCharsets.UTF_8));
                try (java.io.InputStream in = getAssets().open(file)) {
                    int n;
                    while ((n = in.read(buf)) != -1) hash.update(buf, 0, n);
                }
                hash.update((byte) 0);
            }
            String id = new java.math.BigInteger(1, hash.digest()).toString(16);
            if (reset) state.prefs.edit().putString("uiEpoch", java.util.UUID.randomUUID().toString()).apply();
            assetsPath = "/ui/" + id + "-" + state.prefs.getString("uiEpoch", "0") + "/";
            indexUrl = ORIGIN + assetsPath + "index.html";
            web.loadUrl(indexUrl);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to load the bundled interface", e);
        }
    }
    private AppState state;
    private boolean closed;
    private boolean termBusy;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (closed || !foreground) return;
            main.removeCallbacks(this);
            web.evaluateJavascript("window.renderState&&renderState(" + state.state() + ");", null);
            main.postDelayed(this, 1500);
        }
    };
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved); state = AppState.get(this);
        web = new WebView(this); web.setBackgroundColor(Color.rgb(10, 10, 10));
        web.setSaveEnabled(false);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        WebSettings opts = web.getSettings(); opts.setJavaScriptEnabled(true); opts.setDomStorageEnabled(false);
        opts.setAllowFileAccess(false); opts.setAllowContentAccess(false); opts.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        opts.setSupportMultipleWindows(false); opts.setJavaScriptCanOpenWindowsAutomatically(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                if (req.getUrl().toString().equals(indexUrl)) return false;
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                try {
                    Uri url = req.getUrl();
                    if (!"https".equals(url.getScheme()) || !"android-mcp.local".equals(url.getHost())) return blocked();
                    String path = url.getPath();
                    String prefix = assetsPath;
                    if (path == null || prefix == null || !path.startsWith(prefix)) return blocked();
                    path = path.substring(prefix.length() - 1);
                    if (!path.matches("/(index\\.html|dashboard\\.css|app\\.css|app\\.js|claude-chat\\.js|claude-chat\\.css)")) return blocked();
                    String mime = path.endsWith(".css") ? "text/css" : path.endsWith(".js") ? "application/javascript" : "text/html";
                    WebResourceResponse out = new WebResourceResponse(mime, "UTF-8", getAssets().open(path.substring(1)));
                    java.util.Map<String, String> headers = new java.util.HashMap<>();
                    headers.put("Cache-Control", "no-store");
                    headers.put("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; frame-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'");
                    out.setResponseHeaders(headers);
                    return out;
                } catch (Exception e) { return blocked(); }
            }
            @Override public void onPageFinished(WebView view, String url) { if (!closed) { main.removeCallbacks(poll); main.post(poll); } }
        });
        web.addJavascriptInterface(new Native(), "AndroidMcp");
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(10, 10, 10));
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                int bars = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
                int types = bars | WindowInsets.Type.ime();
                android.graphics.Insets safe = insets.getInsets(types);
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return new WindowInsets.Builder(insets).setInsets(types, android.graphics.Insets.NONE)
                    .setInsetsIgnoringVisibility(bars, android.graphics.Insets.NONE).setDisplayCutout(null).build();
            });
            WindowInsetsController control = getWindow().getInsetsController();
            if (control != null) control.setSystemBarsAppearance(0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        }
        setContentView(root);
        root.requestApplyInsets();
        loadInterface(false);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 10);
    }
    private WebResourceResponse blocked() { return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", java.util.Collections.emptyMap(), new ByteArrayInputStream(new byte[0])); }
    @Override protected void onResume() { super.onResume(); foreground = true; main.removeCallbacks(poll); main.postDelayed(poll, 300); }
    @Override protected void onPause() { foreground = false; main.removeCallbacks(poll); super.onPause(); }
    @Override protected void onDestroy() {
        closed = true; main.removeCallbacksAndMessages(null); work.shutdownNow(); chats.shutdownNow();
        web.removeJavascriptInterface("AndroidMcp"); web.stopLoading(); web.destroy(); super.onDestroy();
    }
    private void message(String text) {
        main.post(() -> { if (!closed) web.evaluateJavascript("window.showMessage&&showMessage(" + JSONObject.quote(Json.clip(text, 1000)) + ");", null); });
    }
    private void open(String url) { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
    private void copy(String text) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Android MCP", text)); message("Copied to clipboard");
    }
    private void service(String action) {
        Intent intent = new Intent(this, BridgeService.class).setAction(action);
        startForegroundService(intent);
    }
    private void save(JSONObject data, boolean identity) {
        int port = data.optInt("port", 17890); boolean lan = data.optBoolean("lan");
        String profile = data.optString("profile", "android-mcp"); String id = data.optString("tunnelId", "");
        if (port < 1024 || port > 65532) throw new IllegalArgumentException("Port must be 1024–65532.");
        if (!identity) {
            profile = state.prefs.getString("profile", "android-mcp");
            id = state.prefs.getString("tunnelId", "");
        }
        if (identity && !profile.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) throw new IllegalArgumentException("Invalid profile name.");
        if (identity && !id.isEmpty() && !id.matches("tunnel_[0-9a-f]{32}")) throw new IllegalArgumentException("Tunnel ID must be tunnel_ followed by 32 lowercase hexadecimal characters.");
        if ((state.running || BridgeService.live != null) && (port != state.port() || lan != state.lan())) throw new IllegalStateException("Stop the server before changing port or LAN access.");
        String accent = data.optString("accent", "#3b82f6"); if (!accent.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Invalid accent color");
        state.prefs.edit().putInt("port", port).putBoolean("lan", lan).putString("profile", profile).putString("tunnelId", id).putString("accent", accent).apply();
    }
    private final class Native {
        @JavascriptInterface public String state() { return state.state().toString(); }
        @JavascriptInterface public String tools() { return Tools.catalog().toString(); }
        @JavascriptInterface public void act(String action, String json) {
            main.post(() -> {
                if (closed) return;
                try { handle(action, new JSONObject(json == null ? "{}" : json)); }
                catch (Throwable e) { message(String.valueOf(e.getMessage())); if ("startTunnel".equals(action) || "saveKey".equals(action)) finishTunnelAction();
                    if (action.startsWith("claude")) { claudeBusy = false; web.evaluateJavascript("window.claudeDone&&claudeDone();", null); } }
            });
        }
    }
    private void saveTunnelKey(String value, boolean connect) {
        if (!state.tunnel.equals("Stopped") && !state.tunnel.equals("Error"))
            throw new IllegalStateException("Stop the tunnel before replacing its credential.");
        String key = RuntimeKeys.validate(value);
        work.execute(() -> {
            try {
                state.keys.configure(true, key);
            } catch (Exception e) {
                message("Could not save the runtime API key. Unlock your phone and retry.");
                main.post(this::finishTunnelAction);
                return;
            }
            main.post(() -> {
                if (closed) return;
                try {
                    if (connect) service(BridgeService.TUNNEL);
                    else message("API key saved on this phone");
                } catch (RuntimeException e) {
                    message("Key saved. Could not start the tunnel service.");
                } finally {
                    finishTunnelAction();
                }
            });
        });
    }

    private void handle(String action, JSONObject data) throws Exception {
        switch (action) {
            case "clearInterface": loadInterface(true); return;
            case "save": save(data, true); message("Settings saved"); break;
            case "start": save(data, false); service(BridgeService.START); break;
            case "stop": stopService(new Intent(this, BridgeService.class)); break;
            case "saveKey":
                saveTunnelKey(data.optString("runtimeKey"), false);
                return;
            case "startTunnel":
                save(data, true);
                if (state.prefs.getString("tunnelId", "").isEmpty()) throw new IllegalArgumentException("Paste your tunnel ID first.");
                if (data.has("runtimeKey")) {
                    saveTunnelKey(data.optString("runtimeKey"), true);
                    return;
                }
                if (!state.keys.saved()) throw new IllegalArgumentException("Enter a runtime API key or import a credential first.");
                service(BridgeService.TUNNEL);
                finishTunnelAction(); return;
            case "importCredential":
                if (!state.tunnel.equals("Stopped") && !state.tunnel.equals("Error")) throw new IllegalStateException("Stop the tunnel before replacing its credential.");
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("text/plain")
                    .addCategory(Intent.CATEGORY_OPENABLE), REQUEST_TUNNEL_CREDENTIAL);
                return;
            case "removeCredential":
                if (!state.tunnel.equals("Stopped") && !state.tunnel.equals("Error")) throw new IllegalStateException("Stop the tunnel before removing its credential.");
                work.execute(() -> {
                    try {
                        state.keys.configure(false, "");
                        message("Saved tunnel credential removed");
                    } catch (Exception e) {
                        message("The saved tunnel credential could not be removed.");
                    }
                    main.post(this::finishTunnelAction);
                });
                return;
            case "stopTunnel": if (BridgeService.live != null) service(BridgeService.STOP_TUNNEL); break;
            case "shell": state.prefs.edit().putBoolean("shell", data.optBoolean("enabled")).apply(); message(data.optBoolean("enabled") ? "Shell commands enabled" : "Shell commands disabled"); break;
            case "termux": state.prefs.edit().putBoolean("termux", data.optBoolean("enabled")).apply(); message(data.optBoolean("enabled") ? "Termux support enabled" : "Termux support disabled"); break;
            case "motion":
                String motion = data.optString("mode", "full");
                if (!motion.matches("full|subtle|off")) throw new IllegalArgumentException("Choose a motion setting.");
                state.prefs.edit().putString("motion", motion).apply(); break;
            case "termuxGrant":
                if (!state.termux.status().optBoolean("installed")) throw new IllegalStateException("Install and open Termux first.");
                if (state.termux.granted()) message("Termux command permission is already granted");
                else requestPermissions(new String[]{TermuxBridge.PERM}, 12);
                break;
            case "termuxOpen":
                Intent term = getPackageManager().getLaunchIntentForPackage(TermuxBridge.PKG);
                if (term == null) throw new IllegalStateException("Install and open Termux first.");
                startActivity(term); break;
            case "termuxSetup": copy(TermuxBridge.setup()); break;
            case "termuxSetupOff": copy(TermuxBridge.setup(false)); break;
            case "termuxExternalRead": manageTermux(null); break;
            case "termuxExternal":
                if (!(data.opt("enabled") instanceof Boolean)) throw new IllegalArgumentException("Choose whether to allow external apps.");
                manageTermux(data.getBoolean("enabled")); break;
            case "termuxApiSetup": copy("pkg install termux-api"); break;
            case "termuxInfo": open("https://wiki.termux.com/wiki/Termux:API"); break;
            case "termuxApiOpen":
                if (!state.termux.status().optBoolean("apiInstalled")) throw new IllegalStateException("Install the Termux:API companion app from the same source as Termux first.");
                Intent api = getPackageManager().getLaunchIntentForPackage("com.termux.api");
                if (api == null) api = new Intent().setClassName("com.termux.api", "com.termux.api.activities.TermuxAPIMainActivity");
                startActivity(api); break;
            case "termuxApiSettings":
                if (!state.termux.status().optBoolean("apiInstalled")) throw new IllegalStateException("Install the Termux:API companion app first.");
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.termux.api"))); break;
            case "termuxApiTest": testTermux(true, false); break;
            case "termuxTest": testTermux(false, false); break;
            case "termuxRetry": testTermux(false, true); break;
            case "privFiles": state.prefs.edit().putBoolean("privFiles", data.optBoolean("enabled")).apply(); break;
            case "fileMode":
                String mode = data.optString("mode", "auto");
                if (!mode.matches("auto|app|shizuku|root")) throw new IllegalArgumentException("Invalid file backend");
                state.prefs.edit().putString("fileMode", mode).apply(); break;
            case "allFiles":
                if (Build.VERSION.SDK_INT >= 30) {
                    try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
                    catch (android.content.ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                } else requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, 11);
                break;
            case "shizuku": state.priv.request(); break;
            case "root": work.execute(() -> { try { message(state.priv.grantRoot() ? "Root granted for this session" : "Root was not granted"); } catch (Exception e) { message("Root unavailable: " + e.getMessage()); } }); break;
            case "dropRoot": state.priv.root = false; message("Root session cleared"); break;
            case "accessibility": openAccessibility(); break;
            case "notifications": startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); break;
            case "battery": startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); break;
            case "appSettings": startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); break;
            case "folder": startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 20); break;
            case "forgetFolder":
                String tree = state.prefs.getString("tree", "");
                if (!tree.isEmpty()) { try { getContentResolver().releasePersistableUriPermission(Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignored) { } }
                state.prefs.edit().remove("tree").apply(); message("Shared folder access removed"); break;
            case "rotate": if (state.running || BridgeService.live != null) throw new IllegalStateException("Stop the server first."); state.rotate(); message("Connection token rotated"); break;
            case "copyToken": copy(state.token()); break;
            case "copyConfig":
                String host = data.optString("host", "127.0.0.1");
                if (!host.matches("[A-Za-z0-9.:-]{1,100}")) throw new IllegalArgumentException("Invalid host");
                copy(Json.obj("mcpServers", Json.obj("android", Json.obj("url", "http://" + host + ":" + state.port() + "/mcp", "headers", Json.obj("Authorization", "Bearer " + state.token())))).toString(2)); break;
            case "claudeCodeAdd": claudeCodeAdd(); return;
            case "claudeCodeCopy": copy(ClaudeSetup.codeCommand("127.0.0.1", state.port(), state.token())); break;
            case "claudeRemoteCopy": {
                String pcHost = ClaudeSetup.host(data.optString("claudeHost"));
                copy(ClaudeSetup.codeCommand(pcHost, state.port(), state.token()));
                if (!ClaudeSetup.loopback(pcHost) && !state.lan()) message("Copied. Turn on LAN access in Setup so a computer can connect.");
                break;
            }
            case "claudeDesktopCopy": {
                String pcHost = ClaudeSetup.host(data.optString("claudeHost"));
                copy(ClaudeSetup.desktopConfig(pcHost, state.port(), state.token()).toString(2));
                if (!ClaudeSetup.loopback(pcHost) && !state.lan()) message("Copied. Turn on LAN access in Setup so a computer can connect.");
                break;
            }
            case "claudeAsk": claudeAsk(data.optString("prompt"), data.optString("model")); return;
            case "claudeSavePrompt": ClaudeSetup.savePrompt(state, data.optString("title"), data.optString("prompt")); message("Prompt saved"); break;
            case "claudeDeletePrompt": ClaudeSetup.deletePrompt(state, data.optInt("index", -1)); message("Prompt removed"); break;
            case "claudeApi": claudeApi(data); return;
            case "claudeResume": {
                String command = ClaudeBridge.resumeCommand(data.optString("session"));
                if (!state.running && BridgeService.live == null) service(BridgeService.START);
                work.execute(() -> {
                    try { state.termux.session(Json.obj("command", command, "title", "Claude")); }
                    catch (Exception e) { message(String.valueOf(e.getMessage())); }
                });
                return;
            }
            case "claudeDocs": open("https://code.claude.com/docs/en/mcp"); break;
            case "claudeInstallDocs": open("https://code.claude.com/docs/en/setup"); break;
            case "tunnels": open("https://platform.openai.com/settings/organization/tunnels"); break;
            case "plugins": open("https://chatgpt.com"); break;
            case "releases": open("https://gitlab.com/ltseverydayyou/android-mcp/-/releases"); break;
            case "repo": open("https://gitlab.com/ltseverydayyou/android-mcp"); break;
            case "shizukuInfo": open("https://shizuku.rikka.app/download/"); break;
            case "selfTest": work.execute(this::selfTest); break;
            default: throw new IllegalArgumentException("Unknown action");
        }
        main.removeCallbacks(poll); main.post(poll);
    }
    private boolean claudeBusy;
    private void claudeApi(JSONObject data) {
        String id = data.optString("id");
        if (!id.matches("[A-Za-z0-9]{1,32}")) throw new IllegalArgumentException("Invalid request id");
        chats.execute(() -> {
            JSONObject reply;
            try {
                if (data.optString("path").startsWith("/runs") && !state.running && BridgeService.live == null)
                    main.post(() -> { if (!closed) service(BridgeService.START); });
                reply = state.claude.request(data.optString("method"), data.optString("path"), data.optJSONObject("body"));
            } catch (Exception e) {
                reply = Json.obj("ok", false, "error", String.valueOf(e.getMessage()));
            }
            String js = "window.claudeReply&&claudeReply(" + JSONObject.quote(id) + "," + reply + ");";
            main.post(() -> { if (!closed) web.evaluateJavascript(js, null); });
        });
    }
    private void claudeCodeAdd() {
        if (claudeBusy) return;
        claudeBusy = true;
        if (!state.running && BridgeService.live == null) service(BridgeService.START);
        work.execute(() -> {
            try {
                JSONObject result = state.termux.run(Json.obj("command", ClaudeSetup.codeInstall(state.port(), state.token()),
                    "timeout", 30000, "title", "Claude Code setup"));
                String out = (result.optString("stdout") + "\n" + result.optString("stderr")).trim();
                if (result.optString("status").equals("completed") && out.contains("Android MCP added to Claude Code")) {
                    state.log("Android MCP added to Claude Code in Termux");
                    message("Added to Claude Code. Run claude in Termux and type /mcp to check.");
                } else message(out.isEmpty() ? result.optString("message", "Claude Code setup did not finish. Use Copy command instead.") : out);
            } catch (Exception e) { message(String.valueOf(e.getMessage())); }
            finally { main.post(() -> { claudeBusy = false; if (!closed) web.evaluateJavascript("window.claudeDone&&claudeDone();", null); }); }
        });
    }
    private void claudeAsk(String prompt, String model) {
        String command = ClaudeSetup.askCommand(prompt, model);
        if (!state.running && BridgeService.live == null) service(BridgeService.START);
        work.execute(() -> {
            try {
                state.termux.session(Json.obj("command", command, "title", "Claude"));
                state.log("Prompt sent to Claude Code in Termux");
            } catch (Exception e) { message(String.valueOf(e.getMessage())); }
            finally { main.post(() -> { if (!closed) web.evaluateJavascript("window.claudeDone&&claudeDone();", null); }); }
        });
    }
    private void testTermux(boolean api, boolean retry) {
        if (termBusy) return;
        termBusy = true;
        work.execute(() -> {
            try {
                if (retry) state.termux.setup.retry();
                JSONObject result = api ? state.termux.api(Json.obj("command", "termux-battery-status", "timeout", 5000))
                    : state.termux.run(Json.obj("command", "printf 'Android MCP Termux OK\\n'; command -v termux-battery-status || true", "timeout", 5000));
                boolean ok = result.optString("status").equals("completed") && (api
                    ? new JSONObject(result.optString("stdout")).has("percentage") : result.optString("stdout").contains("Android MCP Termux OK"));
                message(ok ? api ? "Termux:API connected · Battery status received" : "Termux connection verified"
                    : result.optString("message", "Check the Termux setup steps and companion permissions, then try again."));
            } catch (Exception e) { message(String.valueOf(e.getMessage())); }
            finally {
                main.post(() -> {
                    termBusy = false;
                    if (!closed) web.evaluateJavascript("window.termuxTestDone&&termuxTestDone();", null);
                    main.removeCallbacks(poll); if (!closed) main.post(poll);
                });
            }
        });
    }
    private void manageTermux(Boolean enabled) {
        if (termBusy) return;
        termBusy = true;
        if (enabled != null) {
            try {
                if (!state.termux.access.available()) throw new IllegalStateException("Grant Shizuku with a compatible Termux build or grant root, or use the copy-command option.");
                Intent term = getPackageManager().getLaunchIntentForPackage(TermuxBridge.PKG);
                if (term == null) throw new IllegalStateException("Install and open Termux first.");
                startActivity(term);
            } catch (Exception e) { message(String.valueOf(e.getMessage())); finishTermuxSettings(); return; }
        }
        main.postDelayed(() -> {
            if (closed) return;
            work.execute(() -> {
                try {
                    JSONObject result = state.termux.access.apply(enabled);
                    boolean on = result.getBoolean("enabled");
                    if (!on) state.termux.setup.disable();
                    else if (enabled != null || state.termux.setup.state().equals("disabled")) state.termux.setup.retry();
                    if (Boolean.TRUE.equals(enabled) && state.termux.status().optBoolean("prerequisitesMet")) {
                        JSONObject probe = state.termux.run(Json.obj("command", "printf 'Android MCP Termux OK\\n'", "timeout", 5000));
                        if (!probe.optString("status").equals("completed")) throw new IllegalStateException(probe.optString("message", "Setting saved. Open Termux and check the connection again."));
                    }
                    message(enabled == null ? "Termux external apps: " + (on ? "On" : "Off") : "Allow external apps " + (on ? "enabled" : "disabled"));
                } catch (Exception e) { message(String.valueOf(e.getMessage())); }
                finally {
                    if (enabled != null) state.termux.access.returnToApp();
                    main.post(this::finishTermuxSettings);
                }
            });
        }, enabled == null ? 0 : 1500);
    }
    private void finishTermuxSettings() {
        termBusy = false;
        if (!closed) {
            web.evaluateJavascript("window.termuxSettingsDone&&termuxSettingsDone();", null);
            main.removeCallbacks(poll); main.post(poll);
        }
    }
    private void finishTunnelAction() {
        if (closed) return;
        web.evaluateJavascript("window.tunnelActionDone&&tunnelActionDone();", null);
        main.removeCallbacks(poll); main.post(poll);
    }
    private void openAccessibility() {
        android.content.ComponentName component = new android.content.ComponentName(this, ScreenService.class);
        Intent list = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        Bundle extras = new Bundle(); extras.putString(":settings:fragment_args_key", component.flattenToString());
        list.putExtra(":settings:fragment_args_key", component.flattenToString()).putExtra(":settings:show_fragment_args", extras);
        startActivity(list);
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 12) {
            message(state.termux.granted() ? "Termux command permission granted" : "Termux permission was not granted. You can allow it in App settings → Permissions → Additional permissions.");
            main.removeCallbacks(poll); main.post(poll);
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_TUNNEL_CREDENTIAL && result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            work.execute(() -> {
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    state.keys.configure(true, RuntimeKeys.readCredential(input));
                    message("Tunnel credential saved on this phone");
                } catch (IllegalArgumentException e) {
                    message(e.getMessage());
                } catch (Exception e) {
                    message("The tunnel credential could not be imported.");
                }
                main.post(this::finishTunnelAction);
            });
            return;
        }
        if (request == 20 && result == RESULT_OK && data != null && data.getData() != null) {
            try {
                Uri uri = data.getData();
                boolean read = (data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0;
                boolean write = (data.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0;
                if (read && write) getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                else if (read) getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                else if (write) getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                else throw new IllegalStateException("The folder provider granted no access.");
                state.prefs.edit().putString("tree", uri.toString()).apply(); message("Shared folder connected");
            } catch (Exception e) { message(String.valueOf(e.getMessage())); }
        }
    }
    private void selfTest() {
        HttpURLConnection conn = null;
        try {
            if (!state.running) throw new IllegalStateException("Start the server first.");
            conn = (HttpURLConnection) new URL("http://127.0.0.1:" + state.port() + "/mcp").openConnection();
            conn.setConnectTimeout(2000); conn.setReadTimeout(3000); conn.setRequestMethod("POST"); conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json"); conn.setRequestProperty("Authorization", "Bearer " + state.token());
            byte[] msg = Json.obj("jsonrpc", "2.0", "id", 1, "method", "tools/list").toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(msg.length); try (java.io.OutputStream out = conn.getOutputStream()) { out.write(msg); }
            if (conn.getResponseCode() != 200) throw new IllegalStateException("MCP returned HTTP " + conn.getResponseCode());
            String text; try (java.io.InputStream in = conn.getInputStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) { byte[] buf = new byte[4096]; int n; while ((n = in.read(buf)) != -1 && out.size() < 100000) out.write(buf, 0, n); text = out.toString("UTF-8"); }
            int count = new JSONObject(text).getJSONObject("result").getJSONArray("tools").length();
            if (count != 53) throw new IllegalStateException("Expected 53 tools, received " + count);
            String report = "MCP OK · " + count + " tools · Tunnel binary " + (TunnelClient.binary(this).canExecute() ? TunnelClient.VERSION : "missing") + " · Accessibility " + (ScreenService.live != null ? "enabled" : "off");
            state.log(report); message(report);
        } catch (Exception e) { message("Self-test: " + e.getMessage()); }
        finally { if (conn != null) conn.disconnect(); }
    }
}
