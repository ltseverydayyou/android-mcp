package com.ltseverydayyou.androidmcp;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class ShellProc {
    static String run(String[] cmd, int timeout, int limit) throws Exception {
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread read = new Thread(() -> {
            try (InputStream in = proc.getInputStream()) {
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) != -1) {
                    synchronized (out) {
                        int keep = Math.min(n, Math.max(0, limit - out.size()));
                        if (keep > 0) out.write(buf, 0, keep);
                    }
                }
            } catch (Exception ignored) { }
        }, "shell-output");
        read.setDaemon(true); read.start();
        boolean done;
        try { done = proc.waitFor(timeout, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { proc.destroyForcibly(); throw e; }
        if (!done) proc.destroyForcibly();
        try { proc.getOutputStream().close(); } catch (Exception ignored) { }
        read.join(1500);
        if (read.isAlive()) { proc.getInputStream().close(); read.interrupt(); }
        synchronized (out) {
            return Json.obj("exitCode", done ? proc.exitValue() : -1, "timedOut", !done,
                "output", out.toString(StandardCharsets.UTF_8.name()), "truncated", out.size() >= limit).toString();
        }
    }
}
