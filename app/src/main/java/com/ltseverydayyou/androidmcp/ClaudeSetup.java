package com.ltseverydayyou.androidmcp;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** Builds Claude Code / Claude Desktop setup snippets and in-app prompt launches. */
final class ClaudeSetup {
    static final String NAME = "android";
    static final int MAX_PROMPT = 16000;
    static final int MAX_SAVED = 30;
    private static final String PATH = "export PATH=\"$PATH:$HOME/.local/bin\"; ";
    private static final String MISSING = "command -v claude >/dev/null 2>&1 || { echo 'Claude Code is not installed in Termux. See https://code.claude.com/docs/en/setup'; exit 127; }; ";

    private ClaudeSetup() { }

    static String host(String raw) {
        String host = raw == null || raw.trim().isEmpty() ? "127.0.0.1" : raw.trim();
        if (!host.matches("[A-Za-z0-9.:-]{1,100}")) throw new IllegalArgumentException("Invalid host");
        return host;
    }
    static boolean loopback(String host) { return host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1"); }
    static String url(String host, int port) { return "http://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + port + "/mcp"; }

    /** One-line Claude Code command; works in Termux, macOS, Linux and Windows terminals. */
    static String codeCommand(String host, int port, String token) {
        return "claude mcp add --transport http --scope user " + NAME + " " + url(host, port)
            + " --header \"Authorization: Bearer " + token + "\"";
    }

    /** Idempotent install script run inside Termux on this phone. */
    static String codeInstall(int port, String token) {
        return PATH + MISSING + "claude mcp remove --scope user " + NAME + " >/dev/null 2>&1; "
            + codeCommand("127.0.0.1", port, token) + " && echo 'Android MCP added to Claude Code'";
    }

    /** claude_desktop_config.json entry; Claude Desktop reaches HTTP servers through mcp-remote. */
    static JSONObject desktopConfig(String host, int port, String token) {
        JSONArray args = Json.arr("-y", "mcp-remote", url(host, port), "--header", "Authorization:${ANDROID_MCP_AUTH}");
        if (!loopback(host)) args.put("--allow-http");
        return Json.obj("mcpServers", Json.obj(NAME, Json.obj("command", "npx", "args", args,
            "env", Json.obj("ANDROID_MCP_AUTH", "Bearer " + token))));
    }

    static String model(String raw) {
        String model = raw == null ? "" : raw.trim();
        if (!model.matches("|opus|sonnet|haiku")) throw new IllegalArgumentException("Choose a Claude model.");
        return model;
    }

    static String prompt(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("Write a prompt first.");
        if (text.length() > MAX_PROMPT || text.indexOf('\0') >= 0) throw new IllegalArgumentException("Prompts are limited to " + MAX_PROMPT + " characters.");
        return text;
    }

    /** Opens Claude Code in a Termux session with the prompt. Base64 keeps the prompt out of shell parsing. */
    static String askCommand(String prompt, String model) {
        String b64 = Base64.encodeToString(prompt(prompt).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        String m = model(model);
        return PATH + "cd ~; " + MISSING.replace("exit 127", "true") + "command -v claude >/dev/null 2>&1 && claude "
            + (m.isEmpty() ? "" : "--model " + m + " ") + "\"$(printf %s '" + b64 + "' | base64 -d)\"";
    }

    static JSONArray saved(AppState state) {
        try { return new JSONArray(state.prefs.getString("claudePrompts", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    static void savePrompt(AppState state, String rawTitle, String rawText) throws Exception {
        String text = prompt(rawText);
        String title = rawTitle == null ? "" : rawTitle.trim();
        if (title.isEmpty()) title = text.length() > 40 ? text.substring(0, 40) + "…" : text;
        if (title.length() > 60) throw new IllegalArgumentException("Prompt names are limited to 60 characters.");
        JSONArray list = saved(state), out = new JSONArray();
        out.put(Json.obj("title", title, "text", text));
        for (int i = 0; i < list.length() && out.length() < MAX_SAVED; i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && !item.optString("title").equals(title)) out.put(item);
        }
        state.prefs.edit().putString("claudePrompts", out.toString()).apply();
    }

    static void deletePrompt(AppState state, int index) {
        JSONArray list = saved(state);
        if (index < 0 || index >= list.length()) throw new IllegalArgumentException("That prompt no longer exists.");
        list.remove(index);
        state.prefs.edit().putString("claudePrompts", list.toString()).apply();
    }

    /** First site-local IPv4 address, for computers on the same network. */
    static String lanAddress() {
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nic.getInetAddresses()))
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) return addr.getHostAddress();
            }
        } catch (Exception ignored) { }
        return "";
    }
}
