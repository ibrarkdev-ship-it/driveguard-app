package com.driveguard.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps the Firebase connection alive while the app is in the background, so
 * alerts still pop up as notifications. Shows a quiet "watching" notification.
 */
public class MonitorService extends Service implements Monitor.Listener {

    private Monitor monitor;
    private boolean acquired = false;
    private String shownCode = null;

    static void start(Context ctx) {
        try {
            Intent i = new Intent(ctx, MonitorService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i); else ctx.startService(i);
        } catch (Exception ignored) {
            // e.g. not allowed right now: the screen still keeps the connection while open
        }
    }

    static void stop(Context ctx) {
        try { ctx.stopService(new Intent(ctx, MonitorService.class)); } catch (Exception ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        monitor = Monitor.get(this);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(AlertNotifier.MONITOR_ID, monitor.notifier.monitorNotification(monitor.status),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(AlertNotifier.MONITOR_ID, monitor.notifier.monitorNotification(monitor.status));
            }
        } catch (Exception e) {
            stopSelf();
            return;
        }
        monitor.addListener(this);
        monitor.acquire();
        acquired = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (monitor != null && acquired) {
            monitor.removeListener(this);
            monitor.release();
            acquired = false;
        }
        super.onDestroy();
    }

    @Override
    public void onMonitorChanged() {
        if (!monitor.status.code.equals(shownCode)) {
            shownCode = monitor.status.code;
            monitor.notifier.updateMonitor(monitor.status);
        }
    }

    @Override
    public void onAlert(StatusInfo s) {
        // the alert notification itself is posted by Monitor
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
