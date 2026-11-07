package com.ltseverydayyou.androidmcp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

public final class TermuxResultReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!TermuxBridge.RESULT.equals(intent.getAction())) return;
        Uri uri = intent.getData();
        if (uri == null || !"android-mcp".equals(uri.getScheme()) || !"termux".equals(uri.getHost())) return;
        String id = uri.getLastPathSegment(); if (id == null) return;
        AppState.get(context).termux.result(id, intent.getBundleExtra("result"));
    }
}
