package com.ltseverydayyou.androidmcp;

import org.junit.Test;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public final class TermuxJobsTest {
    @Test public void callbacksStayWithTheirOwnJobAndIgnoreDuplicates() {
        TermuxJobs jobs = new TermuxJobs();
        TermuxJobs.Job one = jobs.create(false, 1024, 30000);
        TermuxJobs.Job two = jobs.create(false, 1024, 30000);
        AtomicInteger clean = new AtomicInteger(); jobs.attach(one, clean::incrementAndGet);
        assertTrue(jobs.finish(one.id, "completed", Json.obj("stdout", "first", "exitCode", 0)));
        assertFalse(jobs.finish(one.id, "failed", Json.obj("stdout", "duplicate")));
        assertEquals("first", jobs.snapshot(one.id).optString("stdout"));
        assertEquals("running", jobs.snapshot(two.id).optString("status"));
        assertEquals(1, clean.get()); assertTrue(one.done.isDone()); assertFalse(two.done.isDone());
        assertFalse(jobs.finish("unknown", "completed", Json.obj()));
    }
    @Test public void missingResultsAreUnknownAndLateCallbacksCannotReplaceThem() {
        AtomicLong clock = new AtomicLong(100); TermuxJobs jobs = new TermuxJobs(clock::get);
        TermuxJobs.Job job = jobs.create(false, 1024, 1000);
        AtomicInteger clean = new AtomicInteger(); jobs.attach(job, clean::incrementAndGet);
        clock.addAndGet(1001);
        assertEquals("unconfirmed", jobs.snapshot(job.id).optString("status"));
        assertFalse(jobs.snapshot(job.id).has("timedOut"));
        assertFalse(jobs.finish(job.id, "completed", Json.obj("stdout", "late")));
        assertEquals(1, clean.get());
    }
    @Test public void historyIsBoundedWithoutDroppingActiveJobs() {
        TermuxJobs jobs = new TermuxJobs();
        TermuxJobs.Job active = jobs.create(true, 1024, 30000);
        String oldest = null;
        for (int i = 0; i < TermuxJobs.CAP; i++) {
            TermuxJobs.Job done = jobs.create(false, 1024, 30000);
            if (i == 0) oldest = done.id;
            jobs.finish(done.id, "completed", Json.obj());
        }
        String evicted = oldest;
        assertThrows(IllegalArgumentException.class, () -> jobs.find(evicted));
        assertSame(active, jobs.find(active.id));
    }
    @Test public void finishedResultsExpireAndElapsedTimeStopsAtCompletion() {
        AtomicLong clock = new AtomicLong(10); TermuxJobs jobs = new TermuxJobs(clock::get);
        TermuxJobs.Job job = jobs.create(false, 1024, 1000);
        clock.addAndGet(20); jobs.finish(job.id, "completed", Json.obj());
        clock.addAndGet(100); assertEquals(20, jobs.snapshot(job.id).optLong("elapsedMs"));
        clock.addAndGet(TermuxJobs.RETAIN);
        assertThrows(IllegalArgumentException.class, () -> jobs.find(job.id));
    }
    @Test public void activeLimitAndStopReleaseAllCallbacks() {
        TermuxJobs jobs = new TermuxJobs(); List<TermuxJobs.Job> active = new ArrayList<>();
        AtomicInteger clean = new AtomicInteger();
        for (int i = 0; i < 12; i++) { TermuxJobs.Job job = jobs.create(true, 1024, 30000); jobs.attach(job, clean::incrementAndGet); active.add(job); }
        assertThrows(IllegalStateException.class, () -> jobs.create(false, 1024, 30000));
        jobs.close(); jobs.close(); assertEquals(12, clean.get());
        for (TermuxJobs.Job job : active) assertEquals("detached", jobs.snapshot(job.id).optString("status"));
        assertNotNull(jobs.create(false, 1024, 30000));
    }
    @Test public void unicodeOutputHonorsOneCombinedByteLimit() {
        String text = "🌍".repeat(800);
        JSONObject result = TermuxJobs.output(text, "stderr", 0, 0, "", text.length(), 6, 1025, false);
        String out = result.optString("stdout"), err = result.optString("stderr");
        assertTrue(out.getBytes(StandardCharsets.UTF_8).length + err.getBytes(StandardCharsets.UTF_8).length <= 1025);
        assertFalse(out.contains("�")); assertTrue(result.optBoolean("truncated"));
        assertEquals(text.length(), result.optLong("stdoutOriginalLength"));
        assertEquals("s", err);
    }
    @Test public void timeoutExitAndSessionExitAreDistinguished() {
        assertTrue(TermuxJobs.output("", "", 124, 0, "", 0, 0, 1024, false).optBoolean("timedOut"));
        assertTrue(TermuxJobs.output("", "", 137, 0, "", 0, 0, 1024, false).optBoolean("timedOut"));
        assertFalse(TermuxJobs.output("", "", 124, 0, "", 0, 0, 1024, true).optBoolean("timedOut"));
        assertTrue(TermuxJobs.output("short", "", 0, 0, "", 50000, 0, 1024, false).optBoolean("truncated"));
    }
    @Test public void termuxUsesMinusOneForNoPluginError() {
        assertEquals("completed", TermuxJobs.outcome(0, -1));
        assertEquals("failed", TermuxJobs.outcome(1, -1));
        assertEquals("failed", TermuxJobs.outcome(0, 0));
        assertEquals("failed", TermuxJobs.outcome(-1, 2));
    }
}
