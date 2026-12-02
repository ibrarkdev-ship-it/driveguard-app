package com.driveguard.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Settings + alert history on the phone. Never throws: bad data means defaults. */
public final class Prefs {

    public static final String DEFAULT_URL = "https://driver-monitor-e1c6c-default-rtdb.firebaseio.com";
    public static final String DEFAULT_PATH = "alert";
    public static final int MAX_HISTORY = 300;

    /** One status change received from Firebase. */
    public static final class HistoryItem {
        public final String code;
        public final long atMs;      // phone time when received
        public final String piTime;  // time written by the Pi (may be null)

        public HistoryItem(String code, long atMs, String piTime) {
            this.code = code;
            this.atMs = atMs;
            this.piTime = piTime;
        }
    }

    private final SharedPreferences p;

    public Prefs(Context ctx) {
        p = ctx.getSharedPreferences("driveguard", Context.MODE_PRIVATE);
    }

    // Firebase address is fixed in the app (not editable, so it can't be broken by mistake)
    public String url() { return DEFAULT_URL; }
    public String path() { return DEFAULT_PATH; }
    public boolean popup() { return p.getBoolean("popup", true); }
    public boolean notifications() { return p.getBoolean("notify", true); }
    public boolean vibrate() { return p.getBoolean("vibrate", true); }
    public boolean background() { return p.getBoolean("background", true); }
    /** System PIN for Start / Stop (Firebase checks it against the Pi's config). */
    public String piPin() { return p.getString("piPin", "1234"); }

    public void setPin(String pin) { p.edit().putString("piPin", pin.trim()).apply(); }

    public void setBool(String key, boolean v) { p.edit().putBoolean(key, v).apply(); }

    /** Database URL without a trailing slash. */
    public String baseUrl() {
        String base = url().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base;
    }

    /** REST streaming URL of the driver status, e.g. https://db.firebaseio.com/alert.json */
    public String streamUrl() {
        String path = path().trim().replaceAll("^/+|/+$", "");
        if (path.isEmpty()) path = DEFAULT_PATH;
        return baseUrl() + "/" + path + ".json";
    }

    /** REST streaming URL of the system state written by the Pi. */
    public String systemUrl() { return baseUrl() + "/system.json"; }

    /** Last status|time seen, so a reconnect doesn't alert the same event twice. */
    public String lastSeen() { return p.getString("lastSeen", ""); }
    public void setLastSeen(String v) { p.edit().putString("lastSeen", v).apply(); }

    public List<HistoryItem> loadHistory() {
        List<HistoryItem> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("history", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || !o.has("c") || !o.has("a")) continue;
                out.add(new HistoryItem(o.optString("c"), o.optLong("a"),
                        o.isNull("p") ? null : o.optString("p", null)));
            }
        } catch (Exception e) {
            // corrupt history: start fresh
        }
        return out;
    }

    public void saveHistory(List<HistoryItem> items) {
        try {
            JSONArray a = new JSONArray();
            int n = Math.min(items.size(), MAX_HISTORY);
            for (int i = 0; i < n; i++) {
                HistoryItem h = items.get(i);
                JSONObject o = new JSONObject();
                o.put("c", h.code);
                o.put("a", h.atMs);
                o.put("p", h.piTime == null ? JSONObject.NULL : h.piTime);
                a.put(o);
            }
            p.edit().putString("history", a.toString()).apply();
        } catch (Exception e) {
            // ignore - history is not critical
        }
    }
}
