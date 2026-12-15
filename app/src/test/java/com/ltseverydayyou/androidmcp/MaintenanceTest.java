package com.ltseverydayyou.androidmcp;

import java.util.HashSet;
import org.json.JSONArray;
import org.junit.Test;
import static org.junit.Assert.*;

public class MaintenanceTest {
    @Test public void fullCatalog() throws Exception {
        JSONArray tools = Tools.catalog();
        HashSet<String> names = new HashSet<>();
        for (int i = 0; i < tools.length(); i++) assertTrue(names.add(tools.getJSONObject(i).getString("name")));
        assertEquals(53, names.size());
    }

    @Test public void readinessOnlyUsesCurrentLoopback() {
        for (String url : new String[]{"", "http://example.org", "http://127.0.0.1:99/other", "http://127.0.0.1:65536", "http://127.0.0.1:10@host"})
            assertEquals(-1, TunnelRunner.health(url));
    }

    @Test public void healthRequiresSuccessfulPoll() throws Exception {
        org.json.JSONObject details = Json.obj("consecutive_failures", 0);
        org.json.JSONObject plane = Json.obj("details", details);
        assertFalse(TunnelRunner.polled(plane));
        details.put("last_success", "2026-12-15T00:00:00Z");
        assertTrue(TunnelRunner.polled(plane));
        details.put("consecutive_failures", 1);
        assertFalse(TunnelRunner.polled(plane));
    }

    @Test public void windowsTextImport() throws Exception {
        byte[] file = "\uFEFFsample-token\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals("sample-token", RuntimeKeys.readCredential(new java.io.ByteArrayInputStream(file)));
    }
}
