package com.driveguard.app;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.Iterator;

/**
 * Live connection to one Firebase Realtime Database path using the REST
 * streaming API (Server-Sent Events). No Firebase SDK or config file needed.
 *
 * Built so it can't crash the app:
 *  - runs in its own thread; every error is caught and reported as a Link state
 *  - reconnects forever with back-off (1 s, 2 s, 4 s ... 30 s)
 *  - read timeout of 75 s: Firebase sends a keep-alive every 30 s, so silence
 *    means a dead connection (e.g. mobile data dropped) -> reconnect
 */
public final class FirebaseStream {

    public enum Link { CONNECTING, LIVE, RETRYING, DENIED }

    /** Called on the stream's own thread. */
    public interface Callback {
        void onLink(Link link, String detail);
        void onValue(JSONObject value); // null = no data at the path
    }

    private final String url;
    private final Callback cb;
    private volatile boolean running;
    private volatile HttpURLConnection conn;
    private final Object sleepLock = new Object();
    private JSONObject value; // only touched by the stream thread

    public FirebaseStream(String url, Callback cb) {
        this.url = url;
        this.cb = cb;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        Thread t = new Thread(this::loop, "firebase-stream");
        t.setDaemon(true);
        t.start();
    }

    public synchronized void stop() {
        running = false;
        HttpURLConnection c = conn;
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignored) { }
        }
        synchronized (sleepLock) { sleepLock.notifyAll(); }
    }

    private void loop() {
        int backoff = 1;
        while (running) {
            report(Link.CONNECTING, "");
            boolean denied = false;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                conn = c;
                c.setRequestProperty("Accept", "text/event-stream");
                c.setConnectTimeout(15000);
                c.setReadTimeout(75000);
                c.setUseCaches(false);
                int code = c.getResponseCode();
                if (code == 401 || code == 403) {
                    denied = true;
                    report(Link.DENIED, "Permission denied - check the database rules");
                } else if (code != 200) {
                    report(Link.RETRYING, "Server answered HTTP " + code);
                } else {
                    backoff = 1;
                    report(Link.LIVE, "");
                    BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                    String line;
                    String event = null;
                    while (running && (line = r.readLine()) != null) {
                        if (line.startsWith("event:")) {
                            event = line.substring(6).trim();
                        } else if (line.startsWith("data:")) {
                            Result res = applyEvent(value, event, line.substring(5).trim());
                            if (res.denied) {
                                denied = true;
                                report(Link.DENIED, "Access was revoked - check the database rules");
                                break;
                            }
                            if (res.changed) {
                                value = res.value;
                                if (running) cb.onValue(value == null ? null : new JSONObject(value.toString()));
                            }
                        } else if (line.isEmpty()) {
                            event = null;
                        }
                    }
                    if (!denied) report(Link.RETRYING, "Connection closed - reconnecting");
                }
            } catch (SocketTimeoutException e) {
                report(Link.RETRYING, "No data for a while - reconnecting");
            } catch (UnknownHostException e) {
                report(Link.RETRYING, "No internet connection");
            } catch (Throwable e) {
                report(Link.RETRYING, shortMsg(e));
            } finally {
                conn = null;
                if (c != null) {
                    try { c.disconnect(); } catch (Throwable ignored) { }
                }
            }
            if (!running) break;
            sleep(denied ? 30 : backoff); // rules may be fixed later: check again slowly
            if (!denied) backoff = Math.min(backoff * 2, 30);
        }
    }

    private void report(Link link, String detail) {
        if (!running) return;
        try { cb.onLink(link, detail); } catch (Throwable ignored) { }
    }

    private void sleep(int seconds) {
        synchronized (sleepLock) {
            try { sleepLock.wait(seconds * 1000L); } catch (InterruptedException ignored) { }
        }
    }

    private static String shortMsg(Throwable e) {
        String s = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        return s.length() > 90 ? s.substring(0, 90) + "..." : s;
    }

    /** Result of applying one streaming event. */
    public static final class Result {
        public final JSONObject value;
        public final boolean changed;
        public final boolean denied;

        Result(JSONObject value, boolean changed, boolean denied) {
            this.value = value;
            this.changed = changed;
            this.denied = denied;
        }
    }

    /**
     * Applies one Firebase streaming event to the current value. Pure function
     * (unit-tested). Bad data never throws - it is ignored.
     */
    public static Result applyEvent(JSONObject current, String event, String data) {
        if ("cancel".equals(event) || "auth_revoked".equals(event)) return new Result(current, false, true);
        if (!"put".equals(event) && !"patch".equals(event)) return new Result(current, false, false);
        try {
            JSONObject msg = new JSONObject(data);
            String path = msg.has("path") ? msg.optString("path") : null;
            if (path == null) return new Result(current, false, false);
            Object payload = msg.opt("data");
            boolean isNull = payload == null || payload == JSONObject.NULL;
            JSONObject next = current == null ? new JSONObject() : new JSONObject(current.toString());

            if (path.equals("/")) {
                if (event.equals("put")) {
                    if (isNull) return new Result(null, true, false);
                    if (!(payload instanceof JSONObject)) return new Result(current, false, false);
                    return new Result((JSONObject) payload, true, false);
                }
                if (payload instanceof JSONObject) {
                    JSONObject p = (JSONObject) payload;
                    Iterator<String> keys = p.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        next.put(k, p.get(k));
                    }
                }
                return new Result(next, true, false);
            }

            String key = null; // first segment, e.g. "/status" -> "status"
            for (String part : path.split("/")) {
                if (!part.isEmpty()) { key = part; break; }
            }
            if (key == null) return new Result(current, false, false);
            if (isNull) next.remove(key); else next.put(key, payload);
            return new Result(next, true, false);
        } catch (Exception e) {
            return new Result(current, false, false);
        }
    }
}
