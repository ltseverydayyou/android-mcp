package com.ltseverydayyou.androidmcp;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Runs the shared claude_bridge.py helper inside Termux as a localhost daemon and proxies
 * chat/session/model requests to it. Claude Code's sessions live in Termux's private home,
 * so the helper is what lets this app list, read and continue them.
 */
final class ClaudeBridge {
    static final int PORT = 17891;
    static final String VERSION = "1";
    private static final String DIR = "~/.android-mcp";
    private final AppState state;

    ClaudeBridge(AppState state) { this.state = state; }

    private String token() {
        String token = state.prefs.getString("bridgeToken", "");
        if (token.length() == 64) return token;
        byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        state.prefs.edit().putString("bridgeToken", out.toString()).apply();
        return out.toString();
    }

    private JSONObject http(String method, String path, JSONObject body, int timeout) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + path).openConnection();
        try {
            conn.setConnectTimeout(1500); conn.setReadTimeout(timeout); conn.setRequestMethod(method);
            conn.setRequestProperty("Authorization", "Bearer " + token());
            if (body != null) {
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true); conn.setRequestProperty("Content-Type", "application/json");
                conn.setFixedLengthStreamingMode(data.length);
                try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            if (in != null) try (InputStream stream = in) {
                byte[] chunk = new byte[16384]; int n;
                while ((n = stream.read(chunk)) != -1) { buf.write(chunk, 0, n); if (buf.size() > 8_000_000) throw new IOException("Bridge reply too large"); }
            }
            if (code == 401) throw new IOException("unauthorized");
            try { return new JSONObject(buf.toString("UTF-8")); }
            catch (Exception e) { throw new IOException("Unreadable bridge reply (HTTP " + code + ")"); }
        } finally { conn.disconnect(); }
    }

    private boolean healthy() {
        try {
            JSONObject reply = http("GET", "/health", null, 3000);
            return reply.optBoolean("ok") && VERSION.equals(reply.optJSONObject("data").optString("version"));
        } catch (Exception e) { return false; }
    }

    private static String script(AppState state) throws IOException {
        try (InputStream in = state.ctx.getAssets().open("claude_bridge.py"); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private void check(JSONObject result, String fallback) {
        if (result.optString("status").equals("completed")) return;
        String out = (result.optString("stdout") + "\n" + result.optString("stderr")).trim();
        throw new IllegalStateException(out.isEmpty() ? result.optString("message", fallback) : Json.clip(out, 600));
    }

    /** Installs the current helper into Termux and (re)starts it. */
    synchronized void ensure() throws Exception {
        if (healthy()) return;
        try { http("POST", "/shutdown", new JSONObject(), 2000); } catch (Exception ignored) { }
        String code = script(state);
        if (code.length() > 32000) throw new IllegalStateException("Bridge script is too large for Termux stdin");
        check(state.termux.run(Json.obj("title", "Claude chats setup", "timeout", 15000, "stdin", code, "command",
            "command -v python3 >/dev/null 2>&1 || { echo 'Python is missing in Termux. Run: pkg install python'; exit 3; }; "
            + "umask 077; mkdir -p " + DIR + " && cat > " + DIR + "/claude_bridge.py && printf %s '" + token() + "' > " + DIR + "/bridge.token")),
            "Could not install the Claude chat helper in Termux.");
        check(state.termux.run(Json.obj("title", "Claude chats", "timeout", 10000, "command",
            startCommand())),
            "Could not start the Claude chat helper in Termux.");
        for (int i = 0; i < 30; i++) {
            if (healthy()) { state.log("Claude chat helper running in Termux"); return; }
            Thread.sleep(300);
        }
        throw new IllegalStateException("The Claude chat helper did not start. Check ~/.android-mcp/bridge.log in Termux.");
    }

    /** Proxies one request; returns the helper's {ok, data|error} envelope. */
    JSONObject request(String method, String path, JSONObject body) throws Exception {
        if (!method.matches("GET|POST|DELETE") || !path.matches("/[A-Za-z0-9/_.?=&-]{1,300}") || path.startsWith("/shutdown"))
            throw new IllegalArgumentException("Invalid chat request");
        int timeout = path.startsWith("/runs") && "POST".equals(method) ? 30000 : 20000;
        try { return http(method, path, "GET".equals(method) ? null : body == null ? new JSONObject() : body, timeout); }
        catch (java.net.ConnectException | java.net.SocketTimeoutException e) {
            if (e instanceof java.net.SocketTimeoutException && healthy()) throw new IllegalStateException("The Claude chat helper is busy. Try again.");
            ensure();
            return http(method, path, "GET".equals(method) ? null : body == null ? new JSONObject() : body, timeout);
        } catch (IOException e) {
            if (!"unauthorized".equals(e.getMessage())) throw e;
            ensure();
            return http(method, path, "GET".equals(method) ? null : body == null ? new JSONObject() : body, timeout);
        }
    }

    /** Stops a previous helper (only if its PID still runs claude_bridge) and starts a new one. */
    static String startCommand() {
        return "export PATH=\"$PATH:$HOME/.local/bin\"; cd ~; d=$HOME/.android-mcp; "
            + "old=$(cat \"$d/bridge.pid\" 2>/dev/null); "
            + "if [ -n \"$old\" ] && tr '\\0' ' ' < /proc/$old/cmdline 2>/dev/null | grep -q claude_bridge; then kill $old; sleep 0.3; fi; "
            + "setsid nohup python3 \"$d/claude_bridge.py\" serve --port " + PORT + " --token-file \"$d/bridge.token\" --mcp android "
            + "> \"$d/bridge.log\" 2>&1 < /dev/null & echo $! > \"$d/bridge.pid\"; echo started";
    }

    static String resumeCommand(String session) {
        if (session == null || !session.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
            throw new IllegalArgumentException("Invalid session id");
        return "export PATH=\"$PATH:$HOME/.local/bin\"; cd ~; claude --resume " + session;
    }
}
