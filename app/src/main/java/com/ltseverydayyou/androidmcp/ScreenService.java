package com.ltseverydayyou.androidmcp;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class ScreenService extends AccessibilityService {
    static volatile ScreenService live;
    private final Handler main = new Handler(Looper.getMainLooper());
    @Override protected void onServiceConnected() { live = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() { if (live == this) live = null; super.onDestroy(); }

    JSONObject snapshot(int limit) {
        JSONArray out = new JSONArray();
        List<AccessibilityWindowInfo> wins = getWindows();
        for (AccessibilityWindowInfo win : wins) {
            AccessibilityNodeInfo root = win.getRoot();
            if (root != null) walk(root, "w" + win.getId(), 0, limit, out);
            win.recycle();
        }
        if (out.length() == 0) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) walk(root, "active", 0, limit, out);
        }
        return Json.obj("nodes", out, "truncated", out.length() >= limit,
            "hint", "Use nodeId immediately; refresh after any screen change. Password field text is omitted.");
    }
    JSONObject findNodes(String pkg, String view, String text, String desc, int limit) throws Exception {
        JSONObject screen = snapshot(500);
        JSONArray out = new JSONArray();
        JSONArray rows = screen.getJSONArray("nodes");
        boolean more = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject node = rows.getJSONObject(i);
            if (!pkg.isEmpty() && !pkg.equals(node.optString("package"))) continue;
            if (!view.isEmpty() && !view.equals(node.optString("viewId"))) continue;
            if (!node.optString("text").contains(text) || !node.optString("description").contains(desc)) continue;
            if (out.length() == limit) { more = true; break; }
            out.put(node);
        }
        return Json.obj("matched", out.length() > 0, "nodes", out, "truncated", more || screen.optBoolean("truncated"));
    }
    private void walk(AccessibilityNodeInfo node, String id, int depth, int max, JSONArray out) {
        try {
            if (out.length() >= max || depth > 30) return;
            if (node.isVisibleToUser()) {
                Rect r = new Rect(); node.getBoundsInScreen(r);
                out.put(Json.obj("nodeId", id, "viewId", node.getViewIdResourceName(),
                    "package", Json.clip(node.getPackageName(), 200), "class", Json.clip(node.getClassName(), 150),
                    "text", node.isPassword() ? "" : Json.clip(node.getText(), 1000),
                    "description", node.isPassword() ? "" : Json.clip(node.getContentDescription(), 500),
                    "bounds", Json.arr(r.left, r.top, r.right, r.bottom), "clickable", node.isClickable(),
                    "editable", node.isEditable(), "enabled", node.isEnabled(), "scrollable", node.isScrollable(), "password", node.isPassword()));
            }
            for (int i = 0; i < node.getChildCount() && out.length() < max; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) walk(child, id + "/" + i, depth + 1, max, out);
            }
        } finally { node.recycle(); }
    }
    private AccessibilityNodeInfo resolve(String path) {
        String[] parts = path.split("/");
        AccessibilityNodeInfo node = null;
        if (parts[0].equals("active")) node = getRootInActiveWindow();
        else if (parts[0].startsWith("w")) {
            int id = Integer.parseInt(parts[0].substring(1));
            for (AccessibilityWindowInfo win : getWindows()) {
                if (win.getId() == id) node = win.getRoot();
                win.recycle();
            }
        }
        try {
            for (int i = 1; node != null && i < parts.length; i++) {
                int index = Integer.parseInt(parts[i]);
                AccessibilityNodeInfo next = index >= 0 && index < node.getChildCount() ? node.getChild(index) : null;
                node.recycle(); node = next;
            }
        } catch (RuntimeException e) {
            if (node != null) node.recycle();
            throw e;
        }
        if (node == null) throw new IllegalArgumentException("Node is stale. Inspect the screen again.");
        return node;
    }
    JSONObject nodeAction(String id, String action, String text) {
        AccessibilityNodeInfo node = resolve(id);
        try {
            int code;
            switch (action) {
                case "click": code = AccessibilityNodeInfo.ACTION_CLICK; break;
                case "long_click": code = AccessibilityNodeInfo.ACTION_LONG_CLICK; break;
                case "scroll_forward": code = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD; break;
                case "scroll_backward": code = AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD; break;
                case "focus": code = AccessibilityNodeInfo.ACTION_FOCUS; break;
                case "set_text": code = AccessibilityNodeInfo.ACTION_SET_TEXT; break;
                default: throw new IllegalArgumentException("Unknown node action");
            }
            Bundle args = new Bundle();
            if (action.equals("set_text")) args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return Json.obj("success", node.performAction(code, args));
        } finally { node.recycle(); }
    }
    JSONObject gesture(float x, float y, float x2, float y2, long ms) throws Exception {
        if (x < 0 || y < 0 || x2 < 0 || y2 < 0) throw new IllegalArgumentException("Coordinates must be nonnegative.");
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        main.post(() -> {
            Path path = new Path(); path.moveTo(x, y);
            if (x != x2 || y != y2) path.lineTo(x2, y2);
            GestureDescription desc = new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path, 0, ms)).build();
            boolean queued = dispatchGesture(desc, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gesture) { result.complete(true); }
                @Override public void onCancelled(GestureDescription gesture) { result.complete(false); }
            }, main);
            if (!queued) result.complete(false);
        });
        return Json.obj("success", result.get(ms + 4000, TimeUnit.MILLISECONDS));
    }
    JSONObject global(String action) {
        int id;
        switch (action) {
            case "back": id = GLOBAL_ACTION_BACK; break;
            case "home": id = GLOBAL_ACTION_HOME; break;
            case "recents": id = GLOBAL_ACTION_RECENTS; break;
            case "notifications": id = GLOBAL_ACTION_NOTIFICATIONS; break;
            case "quick_settings": id = GLOBAL_ACTION_QUICK_SETTINGS; break;
            case "lock":
                if (Build.VERSION.SDK_INT < 28) throw new IllegalStateException("Screen lock requires Android 9 or later.");
                id = GLOBAL_ACTION_LOCK_SCREEN; break;
            case "power_dialog": id = GLOBAL_ACTION_POWER_DIALOG; break;
            default: throw new IllegalArgumentException("Unknown global action");
        }
        return Json.obj("success", performGlobalAction(id));
    }
    private final Object captureLock = new Object();
    private long lastCapture;
    Bitmap captureBitmap(int maxWidth, int maxHeight) throws Exception {
        if (Build.VERSION.SDK_INT < 30) throw new IllegalStateException("Accessibility screenshots require Android 11+.");
        synchronized (captureLock) {
            long wait = 500 - (android.os.SystemClock.elapsedRealtime() - lastCapture);
            if (wait > 0) Thread.sleep(wait);
            CompletableFuture<Bitmap> result = new CompletableFuture<>();
            lastCapture = android.os.SystemClock.elapsedRealtime();
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult shot) {
                    HardwareBuffer buf = shot.getHardwareBuffer();
                    Bitmap src = null, copy = null;
                    try {
                        src = Bitmap.wrapHardwareBuffer(buf, shot.getColorSpace());
                        if (src == null) throw new IllegalStateException("Could not read screenshot buffer");
                        copy = src.copy(Bitmap.Config.ARGB_8888, false);
                        if (copy == null) throw new IllegalStateException("Could not copy screenshot");
                        if (!result.complete(copy)) copy.recycle();
                    } catch (Throwable e) { if (copy != null) copy.recycle(); result.completeExceptionally(e); }
                    finally { if (src != null) src.recycle(); buf.close(); }
                }
                @Override public void onFailure(int code) { result.completeExceptionally(new IllegalStateException("Screenshot failed: " + code + ". Android may block secure screens or rapid captures.")); }
            });
            try { return VideoTools.fit(result.get(8, TimeUnit.SECONDS), maxWidth, maxHeight); }
            catch (Exception e) {
                if (!result.cancel(false) && !result.isCompletedExceptionally()) {
                    Bitmap abandoned = result.getNow(null);
                    if (abandoned != null && !abandoned.isRecycled()) abandoned.recycle();
                }
                throw e;
            }
        }
    }
    JSONObject screenshot(int width, int quality) throws Exception {
        Bitmap bitmap = captureBitmap(width, 4096);
        try {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, data)) throw new IllegalStateException("JPEG encoding failed");
            return Json.obj("type", "image", "mimeType", "image/jpeg", "data", Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP));
        } finally { bitmap.recycle(); }
    }
}
