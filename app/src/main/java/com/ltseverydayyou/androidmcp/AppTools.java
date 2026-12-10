package com.ltseverydayyou.androidmcp;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

final class AppTools {
    private final Context ctx;
    private final AppState state;
    private final FileStore files;

    AppTools(Context ctx, AppState state, FileStore files) { this.ctx = ctx; this.state = state; this.files = files; }

    private static String pkg(String name) {
        if (name.length() > 255 || !name.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*")) throw new IllegalArgumentException("Provide an exact Android package name");
        return name;
    }

    private static String quote(String text) { return "'" + text.replace("'", "'\\''") + "'"; }

    @SuppressWarnings("deprecation")
    private static int flags() {
        return PackageManager.GET_PERMISSIONS | (Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
    }

    JSONObject packageInfo(String name) throws Exception {
        return describe(ctx.getPackageManager().getPackageInfo(pkg(name), flags()));
    }

    @SuppressWarnings("deprecation")
    private static JSONObject describe(PackageInfo info) throws Exception {
        JSONArray perms = new JSONArray();
        String[] names = info.requestedPermissions;
        int[] granted = info.requestedPermissionsFlags;
        if (names != null) for (int i = 0; i < Math.min(names.length, 200); i++) {
            perms.put(Json.obj("name", names[i], "granted", granted != null && i < granted.length &&
                (granted[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0));
        }
        ApplicationInfo app = info.applicationInfo;
        Signature[] certs = Build.VERSION.SDK_INT >= 28 ? info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners() : info.signatures;
        JSONArray hashes = new JSONArray();
        if (certs != null) for (Signature cert : certs) hashes.put(ChunkFiles.hex(MessageDigest.getInstance("SHA-256").digest(cert.toByteArray())));
        return Json.obj("package", info.packageName, "version_name", info.versionName,
            "version_code", Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode,
            "first_install_ms", info.firstInstallTime, "last_update_ms", info.lastUpdateTime,
            "signer_sha256", hashes, "split_names", info.splitNames == null ? new JSONArray() : Json.arr((Object[]) info.splitNames),
            "permissions", perms, "permissions_truncated", names != null && names.length > 200,
            "application", app == null ? null : Json.obj("enabled", app.enabled, "min_sdk", app.minSdkVersion, "target_sdk", app.targetSdkVersion,
                "debuggable", (app.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0, "system", (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0,
                "base_apk", app.sourceDir, "split_apks", app.splitSourceDirs == null ? new JSONArray() : Json.arr((Object[]) app.splitSourceDirs)));
    }

    private PackageInfo archive(File apk) {
        if (!apk.isFile() || !apk.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) throw new IllegalArgumentException("Provide an APK file");
        PackageInfo info = ctx.getPackageManager().getPackageArchiveInfo(apk.getPath(), flags());
        if (info == null) throw new IllegalArgumentException("Android could not parse this APK. Provide a standalone or base APK");
        return info;
    }

    JSONObject inspectApk(String root, String path) throws Exception {
        File apk = files.localFile(root, path);
        PackageInfo info = archive(apk);
        return Json.obj("path", apk.getPath(), "size_bytes", apk.length(), "package_info", describe(info));
    }

    JSONObject exportPackage(String name, String path) throws Exception {
        ApplicationInfo app = ctx.getPackageManager().getApplicationInfo(pkg(name), 0);
        File dest = files.uploadTarget("workspace", path);
        if (dest.exists()) throw new IllegalArgumentException("Choose a new workspace folder for the APK set");
        List<File> sources = new ArrayList<>();
        sources.add(new File(app.sourceDir));
        if (app.splitSourceDirs != null) for (String split : app.splitSourceDirs) sources.add(new File(split));
        long total = 0;
        for (File source : sources) {
            total += source.length();
            if (!source.isFile() || total > ChunkFiles.MAX_FILE) throw new IllegalArgumentException("APK set is unavailable or exceeds 512 MiB");
        }
        Path parent = dest.getParentFile().toPath();
        Files.createDirectories(parent);
        Path stage = Files.createTempDirectory(parent, ".apk-export-");
        JSONArray rows = new JSONArray();
        try {
            for (File source : sources) {
                Path copy = stage.resolve(source.getName());
                Files.copy(source.toPath(), copy);
                rows.put(Json.obj("name", source.getName(), "size_bytes", Files.size(copy)));
            }
            Files.move(stage, dest.toPath());
        } finally {
            if (Files.isDirectory(stage)) {
                try (java.nio.file.DirectoryStream<Path> entries = Files.newDirectoryStream(stage)) {
                    for (Path entry : entries) Files.deleteIfExists(entry);
                }
                Files.deleteIfExists(stage);
            }
        }
        return Json.obj("package", name, "root", "workspace", "path", path, "files", rows);
    }

    JSONObject installPackage(String name, String path, boolean replace, boolean testOnly, String expectedHash) throws Exception {
        requireShell();
        pkg(name);
        if (name.equals(ctx.getPackageName())) throw new IllegalArgumentException("Install an update of the running bridge from outside the bridge");
        File apk = files.localFile("storage", path);
        if (apk.length() > ChunkFiles.MAX_FILE) throw new IllegalArgumentException("APK exceeds 512 MiB");
        PackageInfo info = archive(apk);
        if (!name.equals(info.packageName)) throw new IllegalArgumentException("APK package differs from the requested package");
        if (!expectedHash.isEmpty() && (!expectedHash.matches("[A-Fa-f0-9]{64}") || !ChunkFiles.sha256(apk).equalsIgnoreCase(expectedHash))) {
            throw new IllegalArgumentException("APK SHA-256 does not match the requested digest");
        }
        JSONObject run = shell("/system/bin/pm install --user current" + (replace ? " -r" : "") +
            (testOnly ? " -t" : "") + " " + quote(apk.getPath()), 30000, 8000);
        boolean installed = ok(run) && run.optString("output").trim().endsWith("Success");
        JSONObject result = Json.obj("package", name, "installed", installed, "result", run);
        if (installed) result.put("package_info", packageInfo(name));
        return result;
    }

    JSONObject restart(String name) throws Exception {
        requireShell();
        pkg(name);
        if (name.equals(ctx.getPackageName())) throw new IllegalArgumentException("Restart the bridge from its own app controls");
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(name);
        ComponentName activity = launch == null ? null : launch.getComponent();
        if (activity == null) throw new IllegalArgumentException("No launcher activity for this package");
        JSONObject stop = shell("/system/bin/am force-stop --user current " + quote(name), 12000, 4000);
        if (!ok(stop)) return Json.obj("package", name, "restarted", false, "stop", stop);
        JSONObject start = shell("/system/bin/am start -W --user current -n " + quote(activity.flattenToShortString()), 15000, 6000);
        return Json.obj("package", name, "restarted", ok(start) && !start.optString("output").contains("Error:"), "start", start);
    }

    JSONObject logs(String name, int pid, String buffer, String priority, int limit) throws Exception {
        requireShell();
        if ((pid > 0) == !name.isEmpty()) throw new IllegalArgumentException("Provide one exact package or PID");
        if (pid == 0) {
            JSONObject found = shell("/system/bin/pidof " + quote(pkg(name)), 5000, 2048);
            String[] ids = found.optString("output").trim().split("\\s+");
            if (!ok(found) || !ids[0].matches("[1-9][0-9]{0,8}")) throw new IllegalStateException("No main process found. Query app exit history after a crash");
            if (ids.length != 1) throw new IllegalStateException("Multiple processes match. Provide an exact PID");
            pid = Integer.parseInt(ids[0]);
        }
        JSONObject run = shell("/system/bin/logcat -b " + quote(buffer) + " -v threadtime -t " + limit + " --pid=" + pid + " " + quote("*:" + priority), 10000, 56000);
        return Json.obj("pid", pid, "buffer", buffer, "result", run);
    }

    JSONObject exitHistory(String name) throws Exception {
        pkg(name);
        if (name.equals(ctx.getPackageName()) && Build.VERSION.SDK_INT >= 30) return ownExits(name);
        requireShell();
        return Json.obj("package", name, "result", shell("/system/bin/dumpsys -t 7 activity exit-info " + quote(name), 10000, 50000));
    }

    @android.annotation.TargetApi(30)
    private JSONObject ownExits(String name) {
        ActivityManager manager = ctx.getSystemService(ActivityManager.class);
        JSONArray rows = new JSONArray();
        for (ApplicationExitInfo info : manager.getHistoricalProcessExitReasons(name, 0, 25)) {
            rows.put(Json.obj("process", info.getProcessName(), "pid", info.getPid(), "timestamp_ms", info.getTimestamp(),
                "reason", info.getReason(), "status", info.getStatus(), "description", Json.clip(info.getDescription(), 1200),
                "rss_kib", info.getRss(), "pss_kib", info.getPss()));
        }
        return Json.obj("package", name, "backend", "app", "exits", rows);
    }

    JSONObject memory(String name) throws Exception {
        requireShell();
        return Json.obj("package", name, "result", shell("/system/bin/dumpsys -t 7 meminfo " + quote(pkg(name)), 10000, 50000));
    }

    private void requireShell() {
        if (!state.prefs.getBoolean("shell", false)) throw new IllegalStateException("Enable shell commands in Android MCP first");
        if (!state.priv.ready()) throw new IllegalStateException("Grant Shizuku to Android MCP first");
    }

    private JSONObject shell(String command, int timeout, int limit) throws Exception {
        requireShell();
        JSONObject result = state.priv.run(command, "shizuku", timeout, limit);
        result.put("backend", "shizuku");
        return result;
    }

    private static boolean ok(JSONObject run) { return run.optInt("exitCode", -1) == 0 && !run.optBoolean("timedOut"); }
}
