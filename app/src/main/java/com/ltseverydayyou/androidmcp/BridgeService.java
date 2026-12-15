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
    private TunnelRunner tunnel;
    private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();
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
        boolean connect = TUNNEL.equals(action);
        int request = connect || STOP_TUNNEL.equals(action) ? generation.incrementAndGet() : generation.get();
        work.execute(() -> {
            try {
                if (stopped) return;
                if (STOP_TUNNEL.equals(action)) {
                    synchronized (this) { if (tunnel != null) tunnel.close(); }
                    if (!state.running) stopSelfResult(startId);
                    return;
                }
                startServer();
                if (connect && request == generation.get() && !stopped) {
                    String key = state.keys.resolve("");
                    synchronized (this) {
                        if (stopped || request != generation.get()) return;
                        if (tunnel != null) tunnel.close();
                        tunnel = new TunnelRunner(this);
                        tunnel.start(state.prefs.getString("profile", "android-mcp"), state.prefs.getString("tunnelId", ""), key, state.port());
                    }
                }
            } catch (Exception e) {
                if (stopped || request != generation.get()) return;
                state.error = Json.clip(String.valueOf(e.getMessage()), 500); state.log("Error: " + state.error);
                if (connect && (tunnel == null || !tunnel.running())) state.tunnel = "Error";
                if (!state.running) stopSelfResult(startId);
            }
        });
        return START_NOT_STICKY;
    }
    private synchronized void startServer() throws Exception {
        if (stopped || state.running) return;
        Tools tools = new Tools(this);
        server = new McpServer(state.lan() ? "0.0.0.0" : "127.0.0.1", state.port(), state.token(), tools);
        try {
            server.start(60000, true);
            PowerManager pm = getSystemService(PowerManager.class);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "android-mcp:bridge"); wake.setReferenceCounted(false); wake.acquire();
            state.started = System.currentTimeMillis(); state.running = true; state.error = "";
            state.log("Server started on " + (state.lan() ? "LAN" : "localhost") + ":" + state.port());
        } catch (Exception e) {
            if (server != null) server.stop(); throw e;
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
        stopped = true; generation.incrementAndGet(); state.running = false;
        if (tunnel != null) tunnel.close();
        if (server != null) server.stop();
        work.shutdownNow(); state.priv.close(); state.termux.close();
        if (wake != null && wake.isHeld()) wake.release();
        state.log("Server stopped; tunnel and privileged session closed.");
        if (live == this) live = null;
        stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
