package com.ltseverydayyou.androidmcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

final class AppState {
    private static AppState instance;
    final Context ctx;
    final SharedPreferences prefs;
    final RuntimeKeys keys;
    final Privilege priv;
    final TermuxBridge termux;
    final ClaudeBridge claude;
    private final ArrayDeque<JSONObject> logs = new ArrayDeque<>();
    volatile boolean running;
    volatile String tunnel = "Stopped";
    volatile long started;
    volatile long calls;
    volatile String error = "";
    private AppState(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        prefs = this.ctx.getSharedPreferences("config", Context.MODE_PRIVATE);
        keys = new RuntimeKeys(prefs);
        if (!prefs.contains("token")) rotate();
        priv = new Privilege(this.ctx);
        termux = new TermuxBridge(this.ctx, this);
        claude = new ClaudeBridge(this);
    }
    static synchronized AppState get(Context ctx) {
        if (instance == null) instance = new AppState(ctx);
        return instance;
    }
    int port() { return prefs.getInt("port", 17890); }
    boolean lan() { return prefs.getBoolean("lan", false); }
    String token() { return prefs.getString("token", ""); }
    void rotate() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        prefs.edit().putString("token", out.toString()).apply();
    }
    synchronized void log(String msg) {
        String clean = Json.clip(msg, 500).replaceAll("sk-[A-Za-z0-9_-]+", "[redacted]");
        logs.addLast(Json.obj("time", new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()), "message", clean));
        while (logs.size() > 180) logs.removeFirst();
    }
    synchronized JSONArray logs() {
        JSONArray out = new JSONArray();
        for (JSONObject line : logs) out.put(line);
        return out;
    }
    JSONObject state() {
        return Json.obj("version", BuildConfig.VERSION_NAME, "device", Build.MANUFACTURER + " " + Build.MODEL,
            "android", Build.VERSION.RELEASE, "sdk", Build.VERSION.SDK_INT,
            "running", running, "tunnel", tunnel, "port", port(), "lan", lan(),
            "uptime", running ? (System.currentTimeMillis() - started) / 1000 : 0,
            "calls", calls, "accessibility", ScreenService.live != null,
            "notifications", NoticeService.live != null, "shizuku", priv.ready(),
            "shizukuRunning", priv.available(), "root", priv.root,
            "shell", prefs.getBoolean("shell", false), "files", prefs.getString("tree", "").length() > 0,
            "allFiles", FileStore.allAccess(ctx), "privFiles", prefs.getBoolean("privFiles", false), "fileMode", prefs.getString("fileMode", "auto"),
            "profile", prefs.getString("profile", "android-mcp"), "tunnelId", prefs.getString("tunnelId", ""),
            "hasRuntimeKey", keys.saved(),
            "claudePrompts", ClaudeSetup.saved(this), "lanIp", ClaudeSetup.lanAddress(),
            "termux", termux.status(), "motion", prefs.getString("motion", "full"),
            "accent", prefs.getString("accent", "#3b82f6"), "error", error,
            "tools", Tools.catalog().length(), "logs", logs());
    }
}
