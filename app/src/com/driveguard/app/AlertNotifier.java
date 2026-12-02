package com.driveguard.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Phone notifications: heads-up alert with sound + vibration, and the quiet
 * "watching" notification of the background service. Every call is guarded:
 * if the phone refuses notifications, the app keeps working.
 */
final class AlertNotifier {

    private static final String CH_ALERT = "driver_alerts";
    private static final String CH_QUIET = "driver_alerts_no_vibration";
    static final String CH_MONITOR = "monitor";
    static final int MONITOR_ID = 1;
    private static final long[] VIBRATION = {0, 700, 250, 700, 250, 1000};

    private final Context ctx;

    AlertNotifier(Context ctx) {
        this.ctx = ctx;
        createChannels();
    }

    private NotificationManager nm() {
        return (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationChannel alert = new NotificationChannel(CH_ALERT, "Driver alerts", NotificationManager.IMPORTANCE_HIGH);
            alert.setDescription("Eyes closed, drowsy, yawning, looking away ...");
            alert.enableVibration(true);
            alert.setVibrationPattern(VIBRATION);
            alert.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);

            NotificationChannel quiet = new NotificationChannel(CH_QUIET, "Driver alerts (no vibration)", NotificationManager.IMPORTANCE_HIGH);
            quiet.setDescription("Same alerts with sound only");
            quiet.enableVibration(false);

            NotificationChannel monitor = new NotificationChannel(CH_MONITOR, "Monitoring", NotificationManager.IMPORTANCE_LOW);
            monitor.setDescription("Shown while Drive Guard watches in the background");
            monitor.setShowBadge(false);

            nm().createNotificationChannel(alert);
            nm().createNotificationChannel(quiet);
            nm().createNotificationChannel(monitor);
        } catch (Exception ignored) { }
    }

    private PendingIntent openApp() {
        Intent i = new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @SuppressWarnings("deprecation")
    private Notification.Builder builder(String channel) {
        return Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(ctx, channel) : new Notification.Builder(ctx);
    }

    @SuppressWarnings("deprecation")
    void showAlert(StatusInfo s, boolean vibrate) {
        try {
            Notification.Builder b = builder(vibrate ? CH_ALERT : CH_QUIET)
                    .setSmallIcon(R.drawable.ic_stat_shield)
                    .setColor(s.color())
                    .setContentTitle(s.emoji + "  " + s.title)
                    .setContentText(s.subtitle)
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setAutoCancel(true)
                    .setShowWhen(true)
                    .setWhen(System.currentTimeMillis())
                    .setContentIntent(openApp());
            if (Build.VERSION.SDK_INT < 26) { // channels do this on Android 8+
                b.setPriority(Notification.PRIORITY_MAX).setDefaults(Notification.DEFAULT_SOUND);
                if (vibrate) b.setVibrate(VIBRATION);
            }
            // one notification per alert type: a repeat replaces it instead of stacking up
            nm().notify(1000 + (s.code.hashCode() & 0xffff), b.build());
        } catch (Exception ignored) { }
    }

    @SuppressWarnings("deprecation")
    Notification monitorNotification(StatusInfo s) {
        Notification.Builder b = builder(CH_MONITOR)
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setColor(0xFF22D3EE)
                .setContentTitle("Drive Guard is watching")
                .setContentText("Status: " + (s.level == StatusInfo.Level.UNKNOWN ? "connecting..." : s.emoji + " " + s.title))
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(openApp());
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
        return b.build();
    }

    void updateMonitor(StatusInfo s) {
        try { nm().notify(MONITOR_ID, monitorNotification(s)); } catch (Exception ignored) { }
    }
}
