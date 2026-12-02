package com.driveguard.app;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;

/**
 * Control of the Pi through Firebase - no local network:
 *   reads  /system   state of the monitoring system + heartbeat (written by the Pi every 10 s)
 *   writes /control  {"command": "start"|"stop", "pin": ..., "time": server time}
 * Firebase checks the PIN (database rules), the Pi carries out the command.
 * All fields are used on the main thread; send() runs on a background thread.
 */
public final class SystemControl {

    public enum State { CONNECTING, NO_ACCESS, NO_DATA, OFFLINE, STOPPED, STARTING, RUNNING, STOPPING, BUSY, NOT_RESPONDING }

    static final long OFFLINE_AFTER_MS = 35000;   // no heartbeat this long = Pi offline
    static final long COMMAND_TIMEOUT_MS = 25000; // no reaction this long = Pi did not get it

    public JSONObject system;                       // last /system value
    public FirebaseStream.Link link = FirebaseStream.Link.CONNECTING;
    public String linkDetail = "";
    public String pending;                          // "start" / "stop" while waiting for the Pi
    public long pendingSince;
    public String error;                            // last problem to show under the button

    public State state() {
        if (link == FirebaseStream.Link.DENIED) return State.NO_ACCESS;
        if (system == null) return link == FirebaseStream.Link.LIVE ? State.NO_DATA : State.CONNECTING;
        String st = system.optString("state", "");
        long ts = system.optLong("ts", 0);
        if ("offline".equals(st) || (ts > 0 && System.currentTimeMillis() - ts > OFFLINE_AFTER_MS)) {
            return State.OFFLINE;
        }
        switch (st) {
            case "running": return State.RUNNING;
            case "stopped": return State.STOPPED;
            case "starting": return State.STARTING;
            case "stopping": return State.STOPPING;
            case "busy": return State.BUSY;
            case "not responding": return State.NOT_RESPONDING;
            default: return State.NO_DATA;
        }
    }

    public boolean known() {
        State s = state();
        return s != State.CONNECTING && s != State.NO_ACCESS && s != State.NO_DATA && s != State.OFFLINE;
    }

    public boolean camera() { return system != null && system.optBoolean("camera", false); }
    public long uptimeS() { return system == null || system.isNull("uptime_s") ? -1 : system.optLong("uptime_s", -1); }
    public double fps() { return system == null || system.isNull("fps") ? Double.NaN : system.optDouble("fps", Double.NaN); }
    public double cpuTemp() { return system == null || system.isNull("cpu_temp") ? Double.NaN : system.optDouble("cpu_temp", Double.NaN); }

    public String boot() {
        if (system == null || system.isNull("boot")) return "";
        return system.optString("boot", "").replace(" OK", " ✓");
    }

    public String lastError() {
        return system == null || system.isNull("last_error") ? "" : system.optString("last_error", "");
    }

    public String time() { return system == null ? "" : system.optString("time", ""); }

    /** Command finished once the Pi reached the wanted state. */
    void checkPending() {
        if (pending == null) return;
        State s = state();
        if ("start".equals(pending) && (s == State.RUNNING || s == State.NOT_RESPONDING)) pending = null;
        else if ("stop".equals(pending) && s == State.STOPPED) pending = null;
        else if (s == State.BUSY) {
            pending = null;
            error = "Pi is busy - a test tool is using the camera";
        } else if (System.currentTimeMillis() - pendingSince > COMMAND_TIMEOUT_MS) {
            pending = null;
            error = "No answer from the Pi - is it switched on and online?";
        }
    }

    /**
     * Writes the command to Firebase /control. Returns null on success or a
     * short error text. Never throws. Call on a background thread.
     */
    static String send(String baseUrl, String command, String pin) {
        HttpURLConnection c = null;
        try {
            JSONObject body = new JSONObject()
                    .put("command", command)
                    .put("pin", pin)
                    .put("time", new JSONObject().put(".sv", "timestamp"));
            byte[] data = body.toString().getBytes("UTF-8");
            c = (HttpURLConnection) new URL(baseUrl + "/control.json").openConnection();
            c.setRequestMethod("PUT");
            c.setDoOutput(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Content-Type", "application/json");
            c.setFixedLengthStreamingMode(data.length);
            OutputStream out = c.getOutputStream();
            out.write(data);
            out.close();
            int code = c.getResponseCode();
            if (code == 401 || code == 403) return "Refused by Firebase: wrong PIN, or the database rules are not published";
            if (code != 200) return "Firebase answered HTTP " + code;
            return null;
        } catch (UnknownHostException e) {
            return "No internet connection";
        } catch (SocketTimeoutException e) {
            return "Firebase did not answer - check the internet connection";
        } catch (Throwable e) {
            return "Could not send: " + e.getClass().getSimpleName();
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }
}
