package com.ltseverydayyou.androidmcp;

import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

final class TermuxJobs {
    static final int CAP = 48;
    static final long RETAIN = 15 * 60 * 1000;
    static final class Job {
        final String id = UUID.randomUUID().toString();
        final boolean session;
        final int limit;
        final long started;
        final long deadline;
        final CompletableFuture<Void> done = new CompletableFuture<>();
        String status = "running";
        JSONObject result = Json.obj();
        long ended;
        Runnable cleanup = () -> {};
        Job(boolean session, int limit, long now, long timeout) {
            this.session = session; this.limit = limit; started = now; deadline = now + timeout;
        }
    }
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private final LongSupplier clock;
    TermuxJobs() { this(System::currentTimeMillis); }
    TermuxJobs(LongSupplier clock) { this.clock = clock; }
    synchronized Job create(boolean session, int limit, long timeout) {
        prune();
        long active = jobs.values().stream().filter(j -> !j.done.isDone()).count();
        if (active >= 12) throw new IllegalStateException("Too many active Termux jobs. Wait for a command or close an unused terminal session.");
        if (jobs.size() >= CAP) {
            String oldest = jobs.values().stream().filter(j -> j.done.isDone()).map(j -> j.id).findFirst().orElse(null);
            if (oldest == null) throw new IllegalStateException("Termux job history is full.");
            jobs.remove(oldest);
        }
        Job job = new Job(session, limit, clock.getAsLong(), timeout); jobs.put(job.id, job); return job;
    }
    synchronized Job find(String id) {
        prune(); Job job = jobs.get(id);
        if (job == null) throw new IllegalArgumentException("Termux job was not found. Finished results are kept for 15 minutes and cleared when the app process exits.");
        return job;
    }
    synchronized void attach(Job job, Runnable cleanup) {
        job.cleanup = cleanup;
        if (job.done.isDone()) cleanup.run();
    }
    synchronized boolean finish(String id, String status, JSONObject result) {
        Job job = jobs.get(id);
        if (job == null || job.done.isDone()) return false;
        job.result = result; job.status = status; job.ended = clock.getAsLong();
        job.cleanup.run(); job.done.complete(null); return true;
    }
    synchronized JSONObject snapshot(String id) {
        Job job = find(id);
        JSONObject out = Json.obj("jobId", id, "status", job.status, "session", job.session,
            "elapsedMs", Math.max(0, (job.done.isDone() ? job.ended : clock.getAsLong()) - job.started));
        for (java.util.Iterator<String> keys = job.result.keys(); keys.hasNext();) {
            String key = keys.next(); try { out.put(key, job.result.get(key)); } catch (Exception e) { throw new IllegalStateException(e); }
        }
        if (!job.done.isDone()) {
            try { out.put("message", job.session ? "Terminal session requested. Open Termux to use it; results arrive when the session is closed, including pressing Enter at a completed-process prompt." : "Command is running. Poll get_termux_job with this jobId."); }
            catch (Exception e) { throw new IllegalStateException(e); }
        }
        return out;
    }
    synchronized void prune() {
        long now = clock.getAsLong();
        for (Job job : new ArrayList<>(jobs.values())) {
            if (!job.done.isDone() && now >= job.deadline) finish(job.id, "unconfirmed", Json.obj("message", job.session
                ? "Session tracking expired. The terminal may still be open in Termux."
                : "Termux did not return a result. Check allow-external-apps, Termux notifications and battery settings. Execution status is unknown; inspect before retrying."));
            if (job.done.isDone() && now - job.ended >= RETAIN) jobs.remove(job.id);
        }
    }
    synchronized void close() {
        for (Job job : jobs.values()) if (!job.done.isDone()) finish(job.id, "detached", Json.obj("message",
            "Android MCP stopped tracking this job. Termux sessions stay open; bounded background commands retain their timeout."));
    }
    static JSONObject output(String stdout, String stderr, int code, int fail, String error, long originalOut, long originalErr, int limit, boolean session) {
        String out = clip(stdout, limit);
        String err = clip(stderr, Math.max(0, limit - out.getBytes(StandardCharsets.UTF_8).length));
        JSONObject value = Json.obj("stdout", out, "stderr", err, "exitCode", code,
            "timedOut", !session && (code == 124 || code == 137),
            "truncated", originalOut > out.length() || originalErr > err.length(),
            "stdoutOriginalLength", originalOut, "stderrOriginalLength", originalErr, "errorCode", fail);
        if (!error.isEmpty()) try { value.put("message", Json.clip(error, 1000)); } catch (Exception ignored) { }
        return value;
    }
    static String outcome(int code, int error) { return code == 0 && error < 0 ? "completed" : "failed"; }
    private static String clip(String text, int limit) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= limit) return text;
        int end = limit;
        while (end > 0 && (bytes[end] & 0xc0) == 0x80) end--;
        return new String(bytes, 0, end, StandardCharsets.UTF_8);
    }
}
