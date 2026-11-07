package com.ltseverydayyou.androidmcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class BridgeService extends Service {
    static final String START = "start";
    static final String STOP = "stop";
    static final String TUNNEL = "tunnel";
    static final String STOP_TUNNEL = "stop_tunnel";
    static volatile BridgeService live;
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private AppState state;
    private McpServer server;
    private McpServer adapter;
    private TunnelRunner tunnel;
    private PowerManager.WakeLock wake;
    private volatile boolean stopped;

    @Override public void onCreate() {
        super.onCreate(); state = AppState.get(this); live = this;
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("bridge", "Android MCP server", NotificationManager.IMPORTANCE_LOW));
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, notification());
        String action = intent.getAction();
        if (STOP_TUNNEL.equals(action)) { if (tunnel != null) tunnel.close(); return START_NOT_STICKY; }
        String key = intent.getStringExtra("key"); intent.removeExtra("key");
        work.execute(() -> {
            try {
                startServer();
                if (TUNNEL.equals(action) && !stopped) {
                    if (tunnel == null) tunnel = new TunnelRunner(this);
                    tunnel.start(state.prefs.getString("profile", "android-mcp"), state.prefs.getString("tunnelId", ""), key, state.port() + 1);
                }
            } catch (Throwable e) {
                state.error = Json.clip(String.valueOf(e.getMessage()), 500); state.log("Error: " + state.error);
                if (!state.running) stopSelf();
            }
        });
        return START_NOT_STICKY;
    }
    private synchronized void startServer() throws Exception {
        if (stopped || state.running) return;
        Tools tools = new Tools(this);
        server = new McpServer(state.lan() ? "0.0.0.0" : "127.0.0.1", state.port(), state.token(), false, tools);
        try {
            server.start(60000, true);
            adapter = new McpServer("127.0.0.1", state.port() + 1, "", true, tools); adapter.start(60000, true);
            PowerManager pm = getSystemService(PowerManager.class);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "android-mcp:bridge"); wake.setReferenceCounted(false); wake.acquire();
            state.started = System.currentTimeMillis(); state.running = true; state.error = "";
            state.log("Server started on " + (state.lan() ? "LAN" : "localhost") + ":" + state.port());
        } catch (Exception e) {
            if (server != null) server.stop(); if (adapter != null) adapter.stop(); throw e;
        }
    }
    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, BridgeService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, "bridge").setSmallIcon(R.drawable.ic_launcher).setContentTitle("Android MCP is running")
            .setContentText("Device access enabled · Tap to manage").setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Stop all", stop).build()).build();
    }
    @Override public synchronized void onDestroy() {
        stopped = true; state.running = false;
        if (tunnel != null) tunnel.close();
        if (server != null) server.stop(); if (adapter != null) adapter.stop();
        work.shutdownNow(); state.priv.close(); state.termux.close();
        if (wake != null && wake.isHeld()) wake.release();
        state.log("Server stopped; tunnel and privileged session closed.");
        if (live == this) live = null;
        stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
