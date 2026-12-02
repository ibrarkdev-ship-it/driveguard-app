package com.driveguard.app;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** One driver status as written by the Pi to Firebase /alert/status. */
public final class StatusInfo {

    public enum Level { OK, WARNING, DANGER, IDLE, OFFLINE, UNKNOWN }

    public final String code;
    public final String title;
    public final String subtitle;
    public final String emoji;
    public final Level level;

    private StatusInfo(String code, String title, String subtitle, String emoji, Level level) {
        this.code = code;
        this.title = title;
        this.subtitle = subtitle;
        this.emoji = emoji;
        this.level = level;
    }

    public boolean isAlert() { return level == Level.WARNING || level == Level.DANGER; }

    public boolean isDanger() { return level == Level.DANGER; }

    /** Is someone in the driver seat? */
    public boolean driverPresent() {
        return level != Level.UNKNOWN && !code.equals("NO DRIVER") && !code.equals("WAITING") && !code.equals("OFF");
    }

    /** Is the monitor on the Pi running? */
    public boolean systemOn() { return level != Level.UNKNOWN && !code.equals("OFF"); }

    public int color() { return colorFor(level); }

    public static int colorFor(Level level) {
        switch (level) {
            case OK: return 0xFF22C55E;
            case WARNING: return 0xFFF59E0B;
            case DANGER: return 0xFFEF4444;
            case IDLE: return 0xFF38BDF8;
            default: return 0xFF64748B;
        }
    }

    private static final Map<String, StatusInfo> KNOWN = new HashMap<>();

    private static void add(String code, String title, String sub, String emoji, Level level) {
        KNOWN.put(code, new StatusInfo(code, title, sub, emoji, level));
    }

    static {
        add("OK", "Driver OK", "Alert and watching the road", "🙂", Level.OK);
        add("EYES CLOSED", "Eyes Closed!", "Driver's eyes are closed - wake up!", "😴", Level.DANGER);
        add("HEAD NOD", "Head Nodding!", "Head is dropping - falling asleep", "😪", Level.DANGER);
        add("DROWSY", "Drowsy Driver!", "Eyes often closed or many yawns - take a break", "💤", Level.DANGER);
        add("LOOKING AWAY", "Looking Away", "Eyes off the road", "👀", Level.WARNING);
        add("HEAD TILT", "Head Tilted", "Head leaning to the side", "🙃", Level.WARNING);
        add("YAWNING", "Yawning", "Driver is getting tired", "🥱", Level.WARNING);
        add("NO DRIVER", "No Driver", "Nobody in the driver seat", "🚫", Level.IDLE);
        add("WAITING", "Waiting for Driver", "Looking for a face...", "🔍", Level.IDLE);
        add("OFF", "System Off", "The monitor on the Pi is stopped", "🔌", Level.OFFLINE);
        add("NO CAMERA", "Camera Disconnected", "Plug the camera back in - it reconnects by itself", "📷", Level.DANGER);
        add("TEST", "Test Alert", "This is only a test - alerts work!", "🧪", Level.WARNING);
    }

    public static final StatusInfo UNKNOWN =
            new StatusInfo("", "No Data Yet", "Waiting for the first update", "☁️", Level.UNKNOWN);

    /** Never throws: missing or unknown values give a neutral status. */
    public static StatusInfo of(Object raw) {
        String code = raw == null ? "" : raw.toString().trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty() || code.equals("NULL")) return UNKNOWN;
        StatusInfo known = KNOWN.get(code);
        if (known != null) return known;
        return new StatusInfo(code, code, "Status from the Pi", "⚠️", Level.WARNING);
    }

    /** Alert types counted in the "today" summary, with short labels. */
    public static final String[] COUNTED = {"EYES CLOSED", "DROWSY", "HEAD NOD", "YAWNING", "LOOKING AWAY", "HEAD TILT"};
    public static final String[] COUNTED_LABELS = {"Eyes closed", "Drowsy", "Head nod", "Yawns", "Looking away", "Head tilt"};
}
