package com.ltseverydayyou.androidmcp;

public final class ShellService extends IShell.Stub {
    public ShellService() { }
    @Override public String run(String cmd, int timeout, int limit) {
        try {
            if (cmd == null || cmd.length() > 32000) throw new IllegalArgumentException("Command too long");
            return ShellProc.run(new String[]{"/system/bin/sh", "-c", cmd}, Math.max(100, Math.min(timeout, 30000)), Math.max(1024, Math.min(limit, 64000)));
        } catch (Exception e) { return Json.obj("error", String.valueOf(e.getMessage())).toString(); }
    }
    @Override public void destroy() { System.exit(0); }
    @Override public String files(String request) {
        try {
            if (request == null || request.length() > 500000) throw new IllegalArgumentException("File request is too large");
            return FileOps.execute(new org.json.JSONObject(request)).toString();
        } catch (Throwable e) { return Json.obj("error", e.getClass().getSimpleName() + ": " + e.getMessage()).toString(); }
    }
}
