package com.ltseverydayyou.androidmcp;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class McpServerTest {
    private McpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final McpServer.Backend backend = new McpServer.Backend() {
        @Override public JSONArray list() { return Json.arr(Json.obj("name", "probe", "inputSchema", Json.obj("type", "object"))); }
        @Override public JSONObject call(String name, JSONObject args) {
            calls.incrementAndGet();
            if (name.equals("fail")) throw new IllegalStateException("Permission needed");
            return Json.obj("content", Json.arr(Json.obj("type", "text", "text", args.toString())));
        }
    };
    @Before public void start() throws Exception { server = new McpServer("127.0.0.1", 0, "test-token", false, backend); server.start(1000, true); }
    @After public void stop() { server.stop(); }
    private JSONObject msg(String method) { return Json.obj("jsonrpc", "2.0", "id", 1, "method", method); }
    private int request(String auth, String origin, String method, String body) throws Exception {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", server.getListeningPort())) {
            socket.setSoTimeout(2000);
            StringBuilder headers = new StringBuilder(method + " /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n");
            if (auth != null) headers.append("Authorization: ").append(auth).append("\r\n");
            if (origin != null) headers.append("Origin: ").append(origin).append("\r\n");
            byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            if (body != null) headers.append("Content-Type: application/json\r\nContent-Length: ").append(bytes.length).append("\r\n");
            socket.getOutputStream().write((headers + "\r\n").getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().write(bytes); socket.getOutputStream().flush();
            String line = new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).readLine();
            return Integer.parseInt(line.split(" ")[1]);
        }
    }
    @Test public void initializationNegotiatesSupportedProtocol() throws Exception {
        JSONObject msg = msg("initialize"); msg.put("params", Json.obj("protocolVersion", "2025-06-18"));
        JSONObject result = server.dispatch(msg).getJSONObject("result");
        assertEquals("2025-06-18", result.getString("protocolVersion"));
        assertTrue(result.getJSONObject("capabilities").has("tools"));
    }
    @Test public void unsupportedProtocolAdvertisesServerVersion() throws Exception {
        JSONObject msg = msg("initialize"); msg.put("params", Json.obj("protocolVersion", "future"));
        assertEquals(McpServer.VERSION, server.dispatch(msg).getJSONObject("result").getString("protocolVersion"));
    }
    @Test public void notificationsDoNotRunTools() {
        JSONObject msg = Json.obj("jsonrpc", "2.0", "method", "tools/call", "params", Json.obj("name", "probe"));
        assertNull(server.dispatch(msg)); assertEquals(0, calls.get());
    }
    @Test public void invalidArgumentsDoNotRunTools() throws Exception {
        JSONObject msg = msg("tools/call"); msg.put("params", Json.obj("name", "probe", "arguments", "invalid"));
        assertEquals(-32602, server.dispatch(msg).getJSONObject("error").getInt("code")); assertEquals(0, calls.get());
    }
    @Test public void badJsonRpcAndIdsAreRejected() throws Exception {
        JSONObject msg = msg("ping"); msg.put("id", Json.obj("wrong", true));
        assertEquals(-32600, server.dispatch(msg).getJSONObject("error").getInt("code"));
        assertEquals(-32600, server.dispatch(Json.obj("method", "ping")).getJSONObject("error").getInt("code"));
    }
    @Test public void permissionFailureIsToolError() throws Exception {
        JSONObject msg = msg("tools/call"); msg.put("params", Json.obj("name", "fail"));
        JSONObject result = server.dispatch(msg).getJSONObject("result");
        assertTrue(result.getBoolean("isError")); assertEquals("Permission needed", result.getJSONArray("content").getJSONObject(0).getString("text"));
    }
    @Test public void toolArgumentsAndStringIdRoundTrip() throws Exception {
        JSONObject msg = msg("tools/call"); msg.put("id", "text-id"); msg.put("params", Json.obj("name", "probe", "arguments", Json.obj("x", 9)));
        JSONObject out = server.dispatch(msg); assertEquals("text-id", out.getString("id"));
        assertEquals(9, new JSONObject(out.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text")).getInt("x"));
    }
    @Test public void unauthenticatedAndWrongTokenRequestsAreDenied() throws Exception {
        assertEquals(401, request(null, null, "POST", msg("tools/list").toString()));
        assertEquals(401, request("Bearer wrong", null, "POST", msg("tools/list").toString()));
        assertEquals(200, request("Bearer test-token", null, "POST", msg("tools/list").toString()));
    }
    @Test public void browserOriginIsDeniedEvenWithToken() throws Exception {
        assertEquals(403, request("Bearer test-token", "https://untrusted.example", "POST", msg("ping").toString()));
    }
    @Test public void getHasExplicitMethodNotAllowed() throws Exception { assertEquals(405, request("Bearer test-token", null, "GET", null)); }
    @Test public void notificationReturnsAccepted() throws Exception { assertEquals(202, request("Bearer test-token", null, "POST", Json.obj("jsonrpc", "2.0", "method", "notifications/initialized").toString())); }
    @Test public void tunnelAdapterCannotBindToLan() {
        try { new McpServer("0.0.0.0", 0, "", true, backend); fail("LAN tunnel adapter was accepted"); }
        catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("loopback")); }
    }
}
