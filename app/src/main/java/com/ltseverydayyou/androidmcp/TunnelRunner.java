package com.ltseverydayyou.androidmcp;

import android.content.Context;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class TunnelRunner implements AutoCloseable {
    private final Context ctx;
    private final AppState state;
    private volatile boolean stopped;
    private volatile Process proc;
    private volatile Thread thread;
    private volatile AndroidConnectProxy proxy;
    private volatile long readyAt;

    TunnelRunner(Context ctx) { this.ctx = ctx; state = AppState.get(ctx); }

    boolean running() { return thread != null && thread.isAlive() && !stopped; }

    synchronized void start(String profile, String id, String key, int port) {
        if (thread != null) throw new IllegalStateException("Tunnel already started.");
        String invalid = TunnelClient.validate(profile, id);
        if (invalid != null) throw new IllegalArgumentException(invalid);
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Import a tunnel credential under Connection status.");
        state.error = "";
        state.tunnel = "Configuring";
        thread = new Thread(() -> run(profile, id, key, port), "chatgpt-tunnel");
        thread.start();
    }

    private String clean(String text, String key) {
        return Json.clip(text.replace(key, "[redacted]").replace(state.token(), "[redacted]"), 500);
    }

    private void run(String profile, String id, String key, int port) {
        try {
            TunnelClient.Result config = TunnelClient.configure(ctx, profile, id, port);
            if (config.exitCode != 0) throw new IllegalStateException("Tunnel configuration failed: " + config.output);
            if (stopped) return;
            AndroidTrustBundle.Result trust = AndroidTrustBundle.write(ctx);
            int backoff = 1;
            while (!stopped) {
                File health = new File(ctx.getNoBackupFilesDir(), "health-" + java.util.UUID.randomUUID() + ".url");
                readyAt = 0;
                try (AndroidConnectProxy current = AndroidConnectProxy.start()) {
                    proxy = current;
                    Process active;
                    synchronized (this) {
                        if (stopped) return;
                        state.tunnel = "Connecting";
                        active = TunnelClient.processBuilder(ctx, profile, key, current.url(), trust.file, health, state.token()).start();
                        proc = active;
                    }
                    Thread check = new Thread(() -> monitor(active, health), "tunnel-health");
                    check.setDaemon(true);
                    check.start();
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(active.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while (!stopped && (line = reader.readLine()) != null) state.log("Tunnel: " + clean(line, key));
                    } finally {
                        check.interrupt();
                        terminate(active);
                        proc = null;
                    }
                    if (!stopped) state.log("Tunnel exited with code " + active.exitValue());
                } catch (java.io.IOException e) {
                    if (!stopped) state.log("Tunnel: " + clean(e.toString(), key));
                } finally {
                    proxy = null;
                    if (health.exists() && !health.delete()) state.log("Could not remove the previous readiness URL");
                }
                if (stopped) return;
                if (readyAt != 0 && SystemClock.elapsedRealtime() - readyAt >= 60000) backoff = 1;
                synchronized (this) {
                    if (stopped) return;
                    state.tunnel = "Reconnecting in " + backoff + "s";
                }
                Thread.sleep(backoff * 1000L);
                backoff = Math.min(30, backoff * 2);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            synchronized (this) {
                if (!stopped) {
                    state.tunnel = "Error";
                    state.error = clean(String.valueOf(e.getMessage()), key);
                    state.log(state.error);
                }
            }
        } finally {
            Process active = proc;
            if (active != null) terminate(active);
            proc = null;
        }
    }

    static boolean polled(org.json.JSONObject plane) {
        org.json.JSONObject details = plane.optJSONObject("details");
        return details != null && !details.optString("last_success", "").isEmpty()
            && details.optInt("consecutive_failures", -1) == 0;
    }

    private static String fetch(String base, String path) throws Exception {
        URL url = new URL(base.replaceFirst("/$", "") + path);
        if (url.getPort() > 65535) throw new java.io.IOException("Invalid health address");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(900);
            conn.setReadTimeout(900);
            if (conn.getResponseCode() != 200) return null;
            try (java.io.InputStream in = conn.getInputStream(); java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream()) {
                byte[] buf = new byte[2048];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (data.size() + n > 32768) throw new java.io.IOException("Oversized health response");
                    data.write(buf, 0, n);
                }
                return data.toString("UTF-8");
            }
        } finally { conn.disconnect(); }
    }

    static int health(String base) {
        if (!base.matches("http://127[.]0[.]0[.]1:[1-9][0-9]{0,4}/?")) return -1;
        try {
            String plane = fetch(base, "/health/control-plane");
            if (plane == null) return fetch(base, "/healthz") == null ? -1 : 0;
            org.json.JSONObject data = new org.json.JSONObject(plane);
            org.json.JSONObject details = data.optJSONObject("details");
            int status = details == null ? 0 : details.optInt("http_status");
            if (status == 401 || status == 403) return status;
            return polled(data) && fetch(base, "/readyz") != null ? 1 : 0;
        } catch (Exception ignored) { return -1; }
    }

    private void monitor(Process active, File health) {
        long last = SystemClock.elapsedRealtime();
        while (!stopped && proc == active && active.isAlive()) {
            int result = health(TunnelClient.readState(health, ""));
            boolean ok = result == 1;
            synchronized (this) {
                if (stopped || proc != active || !active.isAlive()) return;
                long now = SystemClock.elapsedRealtime();
                if (result >= 0) last = now;
                if (result == 401 || result == 403) {
                    state.error = "Tunnel access denied (HTTP " + result + "). Check the saved credential and tunnel permissions.";
                    state.tunnel = "Access denied";
                    readyAt = 0;
                } else if (ok) {
                    if (readyAt == 0) readyAt = now;
                    state.error = "";
                } else {
                    readyAt = 0;
                    if (now - last >= 120000) {
                        state.log("Tunnel health listener stopped responding for two minutes. Restarting.");
                        active.destroyForcibly();
                        return;
                    }
                }
                if (result != 401 && result != 403) state.tunnel = ok ? "Connected" : "Connecting";
            }
            try { Thread.sleep(2000); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    private static void terminate(Process active) {
        if (!active.isAlive()) return;
        active.destroy();
        try {
            if (!active.waitFor(800, TimeUnit.MILLISECONDS)) active.destroyForcibly().waitFor(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            active.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    @Override public synchronized void close() {
        stopped = true;
        Process active = proc;
        if (active != null) active.destroyForcibly();
        Thread t = thread;
        if (t != null) t.interrupt();
        AndroidConnectProxy p = proxy;
        if (p != null) p.close();
        state.tunnel = "Stopped";
    }
}
