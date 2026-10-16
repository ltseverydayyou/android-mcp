package com.ltseverydayyou.androidmcp;

import android.content.Context;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

final class TunnelRunner implements AutoCloseable {
    private final Context ctx;
    private final AppState state;
    private volatile boolean stopped;
    private volatile Process proc;
    private volatile Thread thread;
    private volatile AndroidConnectProxy proxy;
    TunnelRunner(Context ctx) { this.ctx = ctx; state = AppState.get(ctx); }
    synchronized void start(String profile, String id, String key, int port) {
        if (thread != null && thread.isAlive()) throw new IllegalStateException("Stop the current tunnel first.");
        String invalid = TunnelClient.validate(profile, id);
        if (invalid != null) throw new IllegalArgumentException(invalid);
        if (key == null || key.trim().isEmpty()) throw new IllegalArgumentException("Paste the tunnel runtime API key.");
        stopped = false;
        thread = new Thread(() -> run(profile, id, key, port), "chatgpt-tunnel");
        thread.start();
    }
    private void run(String profile, String id, String key, int port) {
        try {
            state.tunnel = "Configuring";
            TunnelClient.Result config = TunnelClient.configure(ctx, profile, id, port);
            if (config.exitCode != 0) throw new IllegalStateException("Tunnel configuration failed: " + config.output.replace(key, "[redacted]"));
            if (stopped) return;
            proxy = AndroidConnectProxy.start();
            AndroidTrustBundle.Result trust = AndroidTrustBundle.write(ctx);
            int backoff = 1;
            while (!stopped && !Thread.currentThread().isInterrupted()) {
                state.tunnel = "Connecting";
                Process active = TunnelClient.processBuilder(ctx, profile, key, proxy.url(), trust.file).start();
                proc = active;
                Thread monitor = new Thread(() -> monitor(active, TunnelClient.healthPort(port)), "tunnel-health");
                monitor.setDaemon(true); monitor.start();
                long began = System.currentTimeMillis();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(active.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (!stopped && (line = reader.readLine()) != null) state.log("Tunnel: " + line.replace(key, "[redacted]"));
                } finally {
                    if (active.isAlive()) active.destroy();
                    monitor.interrupt(); proc = null;
                }
                if (stopped) break;
                if (System.currentTimeMillis() - began > 60000) backoff = 1;
                state.tunnel = "Reconnecting in " + backoff + "s";
                Thread.sleep(backoff * 1000L); backoff = Math.min(30, backoff * 2);
            }
        } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        catch (Throwable e) { if (!stopped) { state.tunnel = "Error"; state.error = Json.clip(String.valueOf(e.getMessage()), 500).replace(key, "[redacted]"); state.log(state.error); } }
        finally {
            Process active = proc; proc = null; if (active != null) active.destroy();
            AndroidConnectProxy p = proxy; proxy = null; if (p != null) p.close();
            if (stopped) state.tunnel = "Stopped";
        }
    }
    private void monitor(Process active, int port) {
        while (!stopped && proc == active && active.isAlive() && !Thread.currentThread().isInterrupted()) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/readyz").openConnection();
                conn.setConnectTimeout(900); conn.setReadTimeout(900);
                if (!stopped && proc == active) state.tunnel = conn.getResponseCode() == 200 ? "Connected" : "Connecting";
            } catch (Exception ignored) { if (!stopped && proc == active) state.tunnel = "Connecting"; }
            finally { if (conn != null) conn.disconnect(); }
            try { Thread.sleep(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }
    @Override public synchronized void close() {
        stopped = true;
        Process active = proc; if (active != null) active.destroy();
        Thread t = thread; if (t != null) t.interrupt();
        AndroidConnectProxy p = proxy; if (p != null) p.close();
        state.tunnel = "Stopped";
    }
}
