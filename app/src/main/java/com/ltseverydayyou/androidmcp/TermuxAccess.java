package com.ltseverydayyou.androidmcp;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import org.json.JSONObject;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

final class TermuxAccess {
    private static final String DIR = TermuxBridge.HOME_DIR + "/.termux";
    private static final String FILE = DIR + "/termux.properties";
    private final Context ctx;
    private final AppState state;
    private volatile Boolean value;
    TermuxAccess(Context ctx, AppState state) { this.ctx = ctx; this.state = state; }
    Boolean value() { return value; }
    String backend() {
        try {
            ApplicationInfo info = ctx.getPackageManager().getApplicationInfo(TermuxBridge.PKG, 0);
            if (state.priv.ready() && (info.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) return "shizuku";
            if (state.priv.root) return "root";
        } catch (Exception ignored) { }
        return "manual";
    }
    boolean available() { return !backend().equals("manual"); }
    private static String quote(String text) { return "'" + text.replace("'", "'\\''") + "'"; }
    private String command(String script, String mode) {
        if (mode.equals("root")) return script;
        String env = "run-as com.termux " + TermuxBridge.BIN + "env HOME=" + TermuxBridge.HOME_DIR
            + " PREFIX=/data/data/com.termux/files/usr TMPDIR=/data/data/com.termux/files/usr/tmp PATH=" + TermuxBridge.BIN + ":/system/bin ";
        return env + TermuxBridge.BIN + "sh -c " + quote(script);
    }
    private JSONObject run(String script, String mode, int limit) throws Exception {
        JSONObject result = state.priv.run(command(script, mode), mode, 10000, limit);
        if (result.optBoolean("timedOut")) throw new IllegalStateException("Termux settings access timed out. Check Shizuku or root, or use the copy-command option.");
        if (result.optInt("exitCode", -1) == 75) throw new IllegalStateException("Termux settings changed while applying. Read the setting again and retry.");
        if (result.optInt("exitCode", -1) != 0 || result.optBoolean("truncated")) throw new IllegalStateException("Automatic access to Termux settings is unavailable. Use a compatible Termux build with granted Shizuku, granted root, or the copy-command option.");
        return result;
    }
    private byte[] read(String mode) throws Exception {
        String script = "[ -d " + quote(TermuxBridge.HOME_DIR) + " ] && [ ! -L " + quote(DIR) + " ] && [ ! -L " + quote(FILE)
            + " ] || exit 76; if [ -e " + quote(FILE) + " ] && [ ! -f " + quote(FILE) + " ]; then exit 76; fi; if [ -f " + quote(FILE) + " ]; then base64 " + quote(FILE) + "; fi";
        return Base64.getMimeDecoder().decode(run(script, mode, 64000).optString("output"));
    }
    synchronized JSONObject apply(Boolean enabled) throws Exception {
        String mode = backend();
        if (mode.equals("manual")) throw new IllegalStateException("Grant Shizuku with a compatible Termux build or grant root to change this setting directly. You can also copy the setting command and run it in Termux.");
        byte[] before = read(mode);
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(before)).toString();
        if (enabled != null) {
            String updated = TermuxProps.write(text, enabled);
            byte[] bytes = updated.getBytes(StandardCharsets.UTF_8);
            String data = Base64.getEncoder().encodeToString(bytes);
            String hash = hex(MessageDigest.getInstance("SHA-256").digest(before));
            int uid = ctx.getPackageManager().getApplicationInfo(TermuxBridge.PKG, 0).uid;
            String make = "if [ ! -d " + quote(DIR) + " ]; then mkdir -p " + quote(DIR)
                + (mode.equals("root") ? " && chown " + uid + ":" + uid + " " + quote(DIR) + " && chmod 700 " + quote(DIR) + " && restorecon " + quote(DIR) : "") + "; fi || exit 1; ";
            String script = make + "p=" + quote(FILE) + "; t=$(mktemp \"$p.mcp.XXXXXX\") || exit 1; trap 'rm -f \"$t\"' EXIT; "
                + "printf %s " + quote(data) + " | base64 -d > \"$t\" && chmod 600 \"$t\" || exit 1; "
                + (mode.equals("root") ? "chown " + uid + ":" + uid + " \"$t\" && restorecon \"$t\" || exit 1; " : "")
                + "if [ -f \"$p\" ]; then old=$(sha256sum \"$p\"); old=${old%% *}; else old=e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855; fi; "
                + "[ \"$old\" = " + quote(hash) + " ] || exit 75; mv -f \"$t\" \"$p\"";
            if (command(script, mode).length() > 32000) throw new IllegalStateException("Termux settings are too large for automatic changes. Use the copy enable/disable command instead.");
            run(script, mode, 4096);
            String reload = mode.equals("root") ? "am broadcast --user " + (uid / 100000) + " -a com.termux.app.reload_style com.termux > /dev/null"
                : TermuxBridge.BIN + "termux-reload-settings";
            run(reload, mode, 4096);
            byte[] after = read(mode);
            if (!Arrays.equals(bytes, after)) throw new IllegalStateException("Termux settings could not be verified. Read the setting and try again.");
            text = updated;
        }
        value = TermuxProps.read(text);
        return Json.obj("enabled", value, "backend", mode);
    }
    void returnToApp() {
        String mode = backend(); if (mode.equals("manual")) return;
        try { state.priv.run("am start --activity-reorder-to-front -n " + quote(ctx.getPackageName() + "/" + MainActivity.class.getName()) + " > /dev/null", mode, 10000, 4096); }
        catch (Exception ignored) { }
    }
    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
}
