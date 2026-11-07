package com.ltseverydayyou.androidmcp;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class TermuxBridge {
    static final String PKG = "com.termux";
    static final String PERM = "com.termux.permission.RUN_COMMAND";
    static final String RESULT = "com.ltseverydayyou.androidmcp.TERMUX_RESULT";
    static final String BIN = "/data/data/com.termux/files/usr/bin/";
    static final String HOME_DIR = "/data/data/com.termux/files/home";
    private final Context ctx;
    private final AppState state;
    private final TermuxJobs jobs = new TermuxJobs();
    final TermuxSetup setup;
    final TermuxAccess access;
    TermuxBridge(Context ctx, AppState state) { this.ctx = ctx.getApplicationContext(); this.state = state; setup = new TermuxSetup(state.prefs); access = new TermuxAccess(ctx, state); }
    private String version(String pkg) {
        try { PackageInfo info = ctx.getPackageManager().getPackageInfo(pkg, 0); return info.applicationInfo != null && info.applicationInfo.enabled ? info.versionName : null; }
        catch (PackageManager.NameNotFoundException e) { return null; }
    }
    boolean granted() { return ctx.checkSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED; }
    private boolean apiMatches() { return ctx.getPackageManager().checkSignatures(PKG, "com.termux.api") == PackageManager.SIGNATURE_MATCH; }
    JSONObject status() {
        jobs.prune();
        String ver = version(PKG); String api = version("com.termux.api");
        boolean enabled = state.prefs.getBoolean("termux", false);
        boolean eligible = ver != null && enabled && granted() && state.prefs.getBoolean("shell", false);
        return Json.obj("installed", ver != null, "version", ver, "apiInstalled", api != null, "apiVersion", api,
            "apiSignaturesMatch", ver != null && api != null ? apiMatches() : null,
            "apiRequirements", Json.arr("Install Termux and Termux:API from the same source so their signing keys match.",
                "Run pkg install termux-api inside Termux; the companion app and terminal package are both required.",
                "Open Termux:API once after installation, then allow the Android permissions needed by the feature you use. Interactive APIs may also need display-over-other-apps permission.",
                "For MCP access, enable command tools and Termux support, grant RUN_COMMAND permission and enable allow-external-apps."),
            "enabled", enabled, "permissionGranted", granted(), "shellEnabled", state.prefs.getBoolean("shell", false),
            "prerequisitesMet", eligible, "canRequestCommands", eligible && !setup.blocked(),
            "setupState", setup.state(), "setupMessage", setup.blocked() ? TermuxSetup.MESSAGE : "Run Check connection to verify external command access.",
            "externalApps", setup.state(),
            "allowExternalApps", access.value(), "externalCanManage", access.available(), "externalBackend", access.backend(),
            "setupCommand", setup(), "apiSetupCommand", "pkg install termux-api",
            "help", "https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent");
    }
    static String setup() {
        return setup(true);
    }
    static String setup(boolean enabled) {
        return "mkdir -p ~/.termux && touch ~/.termux/termux.properties && sed -i '/^[[:space:]]*allow-external-apps[[:space:]]*=/d' ~/.termux/termux.properties && printf '\\nallow-external-apps = " + enabled + "\\n' >> ~/.termux/termux.properties && termux-reload-settings";
    }
    private void require() {
        if (version(PKG) == null) throw new IllegalStateException("Install and open Termux first so it can finish setting up.");
        if (!state.prefs.getBoolean("termux", false)) throw new IllegalStateException("Enable Termux support in Android MCP → Setup.");
        if (!state.prefs.getBoolean("shell", false)) throw new IllegalStateException("Enable command tools in Android MCP → Setup.");
        if (!granted()) throw new IllegalStateException("Grant Android MCP permission to run commands in Termux from Setup → Grant Termux permission.");
        setup.require();
    }
    private static String text(JSONObject a, String key, String def, int max) {
        Object raw = a.opt(key); if (raw == null) return def;
        if (!(raw instanceof String) || ((String) raw).length() > max || ((String) raw).indexOf('\0') >= 0) throw new IllegalArgumentException("Invalid " + key);
        return (String) raw;
    }
    private static int number(JSONObject a, String key, int def, int min, int max) {
        if (!a.has(key)) return def;
        Object raw = a.opt(key);
        if (!(raw instanceof Number) || ((Number) raw).doubleValue() != ((Number) raw).intValue()) throw new IllegalArgumentException(key + " must be an integer");
        int value = ((Number) raw).intValue();
        if (value < min || value > max) throw new IllegalArgumentException(key + " must be " + min + "–" + max);
        return value;
    }
    private static String workdir(JSONObject a) {
        String dir = text(a, "workdir", HOME_DIR, 2048);
        if (!(dir.startsWith("/") || dir.startsWith("~/") || dir.equals("~") || dir.startsWith("$PREFIX/"))) throw new IllegalArgumentException("workdir must be an absolute path or start with ~/ or $PREFIX/.");
        return dir.equals("~") ? HOME_DIR : dir;
    }
    private static String[] arguments(JSONObject a) throws Exception {
        JSONArray list = a.optJSONArray("args"); if (list == null) return new String[0];
        if (list.length() > 64) throw new IllegalArgumentException("Use at most 64 API arguments.");
        String[] out = new String[list.length()]; int size = 0;
        for (int i = 0; i < out.length; i++) {
            Object arg = list.get(i);
            if (!(arg instanceof String) || ((String) arg).length() > 4096 || ((String) arg).indexOf('\0') >= 0) throw new IllegalArgumentException("API arguments must be bounded strings.");
            out[i] = (String) arg; size += out[i].getBytes(StandardCharsets.UTF_8).length;
        }
        if (size > 64000) throw new IllegalArgumentException("API arguments exceed 64000 bytes.");
        return out;
    }
    JSONObject run(JSONObject a) throws Exception {
        require();
        String cmd = text(a, "command", "", 32000);
        if (cmd.trim().isEmpty()) throw new IllegalArgumentException("Provide a Termux command or script.");
        int timeout = number(a, "timeout", 10000, 100, 30000);
        return launch(BIN + "bash", new String[]{"-lc", cmd}, a, false, timeout);
    }
    JSONObject api(JSONObject a) throws Exception {
        require();
        if (version("com.termux.api") == null) throw new IllegalStateException("Install the Termux:API companion app from the same source as Termux, then run pkg install termux-api inside Termux.");
        if (!apiMatches()) throw new IllegalStateException("Termux and Termux:API builds do not match. Use the companion from the same download source as your existing Termux app.");
        String cmd = text(a, "command", "", 80);
        if (!cmd.matches("termux-[a-z][a-z0-9-]{0,63}")) throw new IllegalArgumentException("Use a Termux:API executable name such as termux-battery-status.");
        return launch(BIN + cmd, arguments(a), a, false, number(a, "timeout", 10000, 100, 30000));
    }
    JSONObject session(JSONObject a) throws Exception {
        require();
        String cmd = text(a, "command", "", 32000);
        String[] args = cmd.trim().isEmpty() ? new String[]{"-l"} : new String[]{"-lc", cmd + "\nexec " + BIN + "bash -l"};
        return launch(BIN + "bash", args, a, true, 0);
    }
    private JSONObject launch(String path, String[] args, JSONObject a, boolean session, int timeout) throws Exception {
        String dir = workdir(a); String input = text(a, "stdin", "", 32000);
        String title = text(a, "title", "Android MCP", 80);
        int limit = number(a, "limit", 16000, 1024, 64000);
        TermuxJobs.Job job = jobs.create(session, limit, session ? 24 * 60 * 60 * 1000L : timeout + 15000L);
        try {
            Intent result = new Intent(ctx, TermuxResultReceiver.class).setAction(RESULT)
                .setData(Uri.parse("android-mcp://termux/" + job.id));
            int flags = PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_CANCEL_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(ctx, 0, result, flags);
            jobs.attach(job, pending::cancel);
            if (!session) {
                List<String> bound = new ArrayList<>();
                bound.add("--signal=TERM"); bound.add("--kill-after=2s");
                bound.add(String.format(Locale.ROOT, "%.3fs", timeout / 1000.0)); bound.add(path);
                java.util.Collections.addAll(bound, args); args = bound.toArray(new String[0]); path = BIN + "timeout";
            }
            Intent intent = new Intent("com.termux.RUN_COMMAND").setClassName(PKG, "com.termux.app.RunCommandService")
                .putExtra("com.termux.RUN_COMMAND_PATH", path).putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
                .putExtra("com.termux.RUN_COMMAND_WORKDIR", dir).putExtra("com.termux.RUN_COMMAND_BACKGROUND", !session)
                .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", a.optBoolean("focus", true) ? "0" : "3")
                .putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", title).putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pending);
            if (!input.isEmpty()) intent.putExtra("com.termux.RUN_COMMAND_STDIN", input);
            if (ctx.startService(intent) == null) throw new IllegalStateException("Termux command service is unavailable. Open Termux and retry.");
        } catch (Exception e) {
            jobs.finish(job.id, "failed", Json.obj("message", "Could not start Termux. Check its permission and allow-external-apps setting."));
            throw e;
        }
        if (!session && a.optBoolean("wait", true)) {
            try { job.done.get(timeout + 3000L, TimeUnit.MILLISECONDS); }
            catch (TimeoutException ignored) { }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("Termux request interrupted. Use get_termux_job to inspect " + job.id); }
        }
        return jobs.snapshot(job.id);
    }
    JSONObject get(JSONObject a) throws Exception {
        String id = text(a, "jobId", "", 64); TermuxJobs.Job job = jobs.find(id);
        int wait = number(a, "waitMs", 0, 0, 10000);
        if (wait > 0 && !job.done.isDone()) {
            try { job.done.get(wait, TimeUnit.MILLISECONDS); }
            catch (TimeoutException ignored) { }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("Wait interrupted"); }
        }
        return jobs.snapshot(id);
    }
    void result(String id, Bundle bundle) {
        if (bundle == null) return;
        TermuxJobs.Job job;
        try { job = jobs.find(id); } catch (IllegalArgumentException ignored) { return; }
        if (job.done.isDone()) return;
        String stdout = bundle.getString("stdout", ""); String stderr = bundle.getString("stderr", "");
        String err = bundle.getString("errmsg", ""); int code = bundle.getInt("exitCode", -1); int fail = bundle.getInt("err", -1);
        Object rawOut = bundle.get("stdout_original_length"); Object rawErr = bundle.get("stderr_original_length");
        long originalOut = length(rawOut, stdout.length()); long originalErr = length(rawErr, stderr.length());
        JSONObject value = TermuxJobs.output(stdout, stderr, code, fail, err, originalOut, originalErr, job.limit, job.session);
        if (setup.record(fail, code, err)) {
            try { value.put("setupRequired", true); value.put("message", TermuxSetup.MESSAGE); } catch (Exception ignored) { }
        }
        if (jobs.finish(id, TermuxJobs.outcome(code, fail), value)) state.log("Termux job finished · exit " + code);
    }
    private static long length(Object raw, long fallback) {
        try { return raw == null ? fallback : Long.parseLong(raw.toString()); } catch (NumberFormatException e) { return fallback; }
    }
    void close() { jobs.close(); }
}
