package com.driveguard.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * App state shared by the screen and the background service: live status from
 * Firebase, link state, history. All fields are used on the main thread only.
 * The Firebase connection runs while at least one user (screen or service) holds it.
 */
public final class Monitor {

    public interface Listener {
        void onMonitorChanged();
        void onAlert(StatusInfo s);
    }

    private static Monitor instance;

    public static synchronized Monitor get(Context ctx) {
        if (instance == null) instance = new Monitor(ctx.getApplicationContext());
        return instance;
    }

    public final Prefs prefs;
    final AlertNotifier notifier;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private FirebaseStream stream;        // /alert  (driver status)
    private FirebaseStream systemStream;  // /system (state of the Pi)
    private int generation = 0;
    private int users = 0;

    public StatusInfo status = StatusInfo.UNKNOWN;
    public String piTime;           // "time" written by the Pi
    public long lastUpdateMs = 0;   // when this phone last got data
    public FirebaseStream.Link link = FirebaseStream.Link.CONNECTING;
    public String linkDetail = "";
    public final List<Prefs.HistoryItem> history;
    public final SystemControl sys = new SystemControl();

    private Monitor(Context app) {
        prefs = new Prefs(app);
        notifier = new AlertNotifier(app);
        history = new CopyOnWriteArrayList<>(prefs.loadHistory());
    }

    public void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    /** Screen or service starts using the connection. */
    public void acquire() {
        users++;
        if (users == 1) connect();
    }

    // --------------------------------------- system control (Firebase)

    /** Start / Stop button: writes the command to Firebase /control; the Pi carries it out. */
    public void sendCommand(final boolean start) {
        final String cmd = start ? "start" : "stop";
        sys.pending = cmd;
        sys.pendingSince = System.currentTimeMillis();
        sys.error = null;
        notifyChanged();
        final String base = prefs.baseUrl();
        final String pin = prefs.piPin();
        Thread t = new Thread(() -> {
            final String err = SystemControl.send(base, cmd, pin);
            main.post(() -> {
                if (err != null) {
                    sys.pending = null;
                    sys.error = err;
                }
                notifyChanged();
            });
        }, "send-command");
        t.setDaemon(true);
        t.start();
    }

    /** Called every second by the screen: offline detection + command timeout. */
    public void tick() {
        String before = sys.pending;
        sys.checkPending();
        if (before != null && sys.pending == null) notifyChanged();
    }

    public void release() {
        users = Math.max(0, users - 1);
        if (users == 0) disconnect();
    }

    public void reconnect() {
        if (users == 0) return;
        disconnect();
        status = StatusInfo.UNKNOWN;
        piTime = null;
        connect();
        notifyChanged();
    }

    private void connect() {
        final int gen = ++generation;
        link = FirebaseStream.Link.CONNECTING;
        linkDetail = "";
        stream = new FirebaseStream(prefs.streamUrl(), new FirebaseStream.Callback() {
            @Override public void onLink(FirebaseStream.Link l, String detail) {
                main.post(() -> {
                    if (gen != generation) return; // from an old connection
                    link = l;
                    linkDetail = detail;
                    notifyChanged();
                });
            }

            @Override public void onValue(JSONObject v) {
                main.post(() -> {
                    if (gen == generation) handleValue(v);
                });
            }
        });
        stream.start();

        sys.link = FirebaseStream.Link.CONNECTING;
        systemStream = new FirebaseStream(prefs.systemUrl(), new FirebaseStream.Callback() {
            @Override public void onLink(FirebaseStream.Link l, String detail) {
                main.post(() -> {
                    if (gen != generation) return;
                    sys.link = l;
                    sys.linkDetail = detail;
                    notifyChanged();
                });
            }

            @Override public void onValue(JSONObject v) {
                main.post(() -> {
                    if (gen != generation) return;
                    sys.system = v;
                    sys.checkPending();
                    notifyChanged();
                });
            }
        });
        systemStream.start();
    }

    private void disconnect() {
        generation++;
        if (stream != null) stream.stop();
        if (systemStream != null) systemStream.stop();
        stream = null;
        systemStream = null;
    }

    private void handleValue(JSONObject v) {
        try {
            StatusInfo next = StatusInfo.of(v == null ? null : v.opt("status"));
            String time = (v == null || v.isNull("time")) ? null : v.optString("time", null);
            lastUpdateMs = System.currentTimeMillis();
            String key = next.code + "|" + time;
            boolean isNew = !key.equals(prefs.lastSeen()); // a reconnect re-sends the same value
            status = next;
            piTime = time;
            if (isNew && next.level != StatusInfo.Level.UNKNOWN) {
                prefs.setLastSeen(key);
                history.add(0, new Prefs.HistoryItem(next.code, System.currentTimeMillis(), time));
                while (history.size() > Prefs.MAX_HISTORY) history.remove(history.size() - 1);
                prefs.saveHistory(history);
                if (next.isAlert()) raise(next);
            }
            notifyChanged();
        } catch (Exception ignored) {
            // bad data from the database: keep the old state
        }
    }

    private void raise(StatusInfo s) {
        if (prefs.popup()) {
            for (Listener l : listeners) {
                try { l.onAlert(s); } catch (Exception ignored) { }
            }
        }
        if (prefs.notifications()) notifier.showAlert(s, prefs.vibrate());
    }

    /** Settings > Test alert: pop-up + notification without the Pi. */
    public void testAlert() { raise(StatusInfo.of("TEST")); }

    public void clearHistory() {
        history.clear();
        prefs.saveHistory(history);
        notifyChanged();
    }

    /** Count of each StatusInfo.COUNTED alert received today. */
    public int[] todayCounts() {
        int[] counts = new int[StatusInfo.COUNTED.length];
        Calendar start = Calendar.getInstance();
        start.set(Calendar.HOUR_OF_DAY, 0);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        long since = start.getTimeInMillis();
        for (Prefs.HistoryItem h : history) {
            if (h.atMs < since) break; // newest first
            for (int i = 0; i < counts.length; i++) {
                if (StatusInfo.COUNTED[i].equals(h.code)) counts[i]++;
            }
        }
        return counts;
    }

    private void notifyChanged() {
        for (Listener l : listeners) {
            try { l.onMonitorChanged(); } catch (Exception ignored) { }
        }
    }
}
