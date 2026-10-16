package com.ltseverydayyou.androidmcp;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import org.json.JSONObject;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

final class Privilege {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Shizuku.UserServiceArgs args;
    private final String apk;
    private volatile IShell shell;
    private volatile CountDownLatch latch;
    private volatile boolean binding;
    volatile boolean root;
    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            shell = IShell.Stub.asInterface(binder);
            CountDownLatch wait = latch; if (wait != null) wait.countDown();
        }
        @Override public void onServiceDisconnected(ComponentName name) { shell = null; binding = false; }
    };
    Privilege(Context ctx) {
        apk = ctx.getApplicationInfo().sourceDir;
        args = new Shizuku.UserServiceArgs(new ComponentName(ctx, ShellService.class))
            .daemon(false).processNameSuffix("shell").tag("android-mcp-shell").version(BuildConfig.VERSION_CODE);
    }
    boolean available() {
        try { return Shizuku.pingBinder(); } catch (Throwable ignored) { return false; }
    }
    boolean ready() {
        try { return available() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (Throwable ignored) { return false; }
    }
    void request() {
        if (!available()) throw new IllegalStateException("Start Shizuku first.");
        if (!ready()) Shizuku.requestPermission(91);
    }
    synchronized IShell bind() throws Exception {
        if (!ready()) throw new IllegalStateException("Shizuku permission is not granted.");
        if (shell != null && shell.asBinder().isBinderAlive()) return shell;
        latch = new CountDownLatch(1);
        if (!binding) {
            binding = true;
            main.post(() -> {
                try { Shizuku.bindUserService(args, conn); }
                catch (Throwable e) { binding = false; CountDownLatch wait = latch; if (wait != null) wait.countDown(); }
            });
        }
        if (!latch.await(7, TimeUnit.SECONDS) || shell == null) {
            binding = false;
            throw new IllegalStateException("Shizuku service did not connect. Reopen Shizuku and retry.");
        }
        return shell;
    }
    boolean grantRoot() throws Exception {
        JSONObject check = new JSONObject(ShellProc.run(new String[]{"su", "-c", "id -u"}, 15000, 4096));
        root = check.optInt("exitCode", -1) == 0 && check.optString("output").trim().equals("0");
        return root;
    }
    JSONObject run(String cmd, String mode, int timeout, int limit) throws Exception {
        if (cmd == null || cmd.trim().isEmpty() || cmd.length() > 32000) throw new IllegalArgumentException("Provide a command up to 32000 characters.");
        if (mode.equals("auto")) mode = ready() ? "shizuku" : root ? "root" : "app";
        if (mode.equals("shizuku")) return new JSONObject(bind().run(cmd, timeout, limit));
        if (mode.equals("root")) {
            if (!root) throw new IllegalStateException("Enable root from the app first.");
            return new JSONObject(ShellProc.run(new String[]{"su", "-c", cmd}, timeout, limit));
        }
        if (mode.equals("app")) return new JSONObject(ShellProc.run(new String[]{"/system/bin/sh", "-c", cmd}, timeout, limit));
        throw new IllegalArgumentException("Mode must be auto, app, shizuku, or root.");
    }
    void close() {
        root = false;
        main.post(() -> {
            try { if (binding) Shizuku.unbindUserService(args, conn, true); }
            catch (Throwable ignored) { }
            binding = false; shell = null;
        });
    }
    JSONObject files(JSONObject req, String mode) throws Exception {
        if (mode.equals("auto")) mode = root ? "root" : ready() ? "shizuku" : "app";
        JSONObject result;
        if (mode.equals("shizuku")) result = new JSONObject(bind().files(req.toString()));
        else if (mode.equals("root")) {
            if (!root) throw new IllegalStateException("Request root in the app first");
            String cmd = "CLASSPATH='" + apk.replace("'", "'\\''") + "' /system/bin/app_process /system/bin com.ltseverydayyou.androidmcp.FileWorker";
            JSONObject run = new JSONObject(ShellProc.run(new String[]{"su", "-c", cmd}, 30000, 750000, req.toString()));
            if (run.optBoolean("timedOut") || run.optInt("exitCode", -1) != 0) throw new IllegalStateException("Root file service failed or timed out");
            String text = run.optString("output").trim(); int pos = text.lastIndexOf("\n{");
            if (pos >= 0) text = text.substring(pos + 1);
            result = new JSONObject(text);
        } else if (mode.equals("app")) result = FileOps.execute(req);
        else throw new IllegalArgumentException("Invalid file backend");
        if (result.has("error")) throw new IllegalStateException(result.getString("error"));
        result.put("backend", mode); return result;
    }
}
