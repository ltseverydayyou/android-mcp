package com.ltseverydayyou.androidmcp;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.app.Notification;
import org.json.JSONArray;

public final class NoticeService extends NotificationListenerService {
    static volatile NoticeService live;
    @Override public void onListenerConnected() { live = this; }
    @Override public void onListenerDisconnected() { if (live == this) live = null; }
    @Override public void onDestroy() { if (live == this) live = null; super.onDestroy(); }
    JSONArray read(int max) {
        JSONArray out = new JSONArray();
        StatusBarNotification[] all = getActiveNotifications();
        if (all == null) return out;
        for (StatusBarNotification n : all) {
            if (out.length() >= max) break;
            out.put(Json.obj("key", n.getKey(), "package", n.getPackageName(), "time", n.getPostTime(),
                "title", Json.clip(n.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE), 300),
                "text", Json.clip(n.getNotification().extras.getCharSequence(Notification.EXTRA_TEXT), 1500)));
        }
        return out;
    }
}
