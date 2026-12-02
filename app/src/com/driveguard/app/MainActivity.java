package com.driveguard.app;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity implements Monitor.Listener {

    private Monitor monitor;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private View[] pages;
    private TextView[] navs;
    private int page = 0;

    private StatusOrbView orb;
    private TextView statusTitle, statusSub, linkChip, linkBanner, headerSub;
    private TextView cardDriver, cardCamera, cardUpdated, todayTotal, linkDetail;
    private TextView systemState, systemDetail, piDetail;
    private TextView[] todayCount;
    private LinearLayout historyList;
    private TextView historySummary;
    private Button systemButton;

    private String shownCode = null;
    private int shownHistorySize = -1;
    private long shownHistoryTop = -1;

    private Dialog alertDialog;
    private ObjectAnimator wobble;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            monitor.tick();
            renderUpdated();
            renderSystem(); // Pi heartbeat age / offline detection
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        monitor = Monitor.get(this);

        pages = new View[]{findViewById(R.id.page_live), findViewById(R.id.page_history), findViewById(R.id.page_settings)};
        navs = new TextView[]{findViewById(R.id.nav_live), findViewById(R.id.nav_history), findViewById(R.id.nav_settings)};
        for (int i = 0; i < navs.length; i++) {
            final int idx = i;
            navs[i].setOnClickListener(v -> showPage(idx));
        }

        orb = findViewById(R.id.orb);
        statusTitle = findViewById(R.id.status_title);
        statusSub = findViewById(R.id.status_sub);
        linkChip = findViewById(R.id.link_chip);
        linkBanner = findViewById(R.id.link_banner);
        headerSub = findViewById(R.id.header_sub);
        cardDriver = findViewById(R.id.card_driver);
        cardCamera = findViewById(R.id.card_camera);
        systemState = findViewById(R.id.system_state);
        systemDetail = findViewById(R.id.system_detail);
        piDetail = findViewById(R.id.pi_detail);
        cardUpdated = findViewById(R.id.card_updated);
        todayTotal = findViewById(R.id.today_total);
        linkDetail = findViewById(R.id.link_detail);
        historyList = findViewById(R.id.history_list);
        historySummary = findViewById(R.id.history_summary);
        systemButton = findViewById(R.id.btn_system);
        systemButton.setOnClickListener(v -> onSystemButton());

        buildTodayGrid();
        setupHistoryPage();
        setupSettingsPage();
        showPage(0);
        askNotificationPermission();
    }

    @Override
    protected void onStart() {
        super.onStart();
        monitor.addListener(this);
        monitor.acquire();
        if (monitor.prefs.background()) MonitorService.start(this);
        shownCode = null;
        shownHistorySize = -1;
        render();
        ui.post(ticker);
    }

    @Override
    protected void onStop() {
        ui.removeCallbacks(ticker);
        monitor.removeListener(this);
        monitor.release();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        dismissAlert(false);
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (page != 0) showPage(0); else super.onBackPressed();
    }

    // ----------------------------------------------------------------- pages

    private void showPage(int idx) {
        for (int i = 0; i < pages.length; i++) {
            boolean on = i == idx;
            navs[i].setBackgroundResource(on ? R.drawable.bg_nav_selected : 0);
            navs[i].setTextColor(on ? 0xFFFFFFFF : 0xFF94A3B8);
            navs[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            if (on && pages[i].getVisibility() != View.VISIBLE) {
                pages[i].setAlpha(0f);
                pages[i].setTranslationY(dp(24));
                pages[i].setVisibility(View.VISIBLE);
                pages[i].animate().alpha(1f).translationY(0f).setDuration(260)
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else if (!on) {
                pages[i].setVisibility(View.GONE);
            }
        }
        page = idx;
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    // ------------------------------------------------------------- rendering

    @Override
    public void onMonitorChanged() {
        render();
    }

    private void render() {
        StatusInfo s = monitor.status;

        if (!s.code.equals(shownCode)) {
            shownCode = s.code;
            orb.setStatus(s);
            crossfade(statusTitle, s.title);
            crossfade(statusSub, s.subtitle);
            statusTitle.setTextColor(s.isAlert() ? s.color() : 0xFFE5E7EB);
            if (!s.isAlert()) dismissAlert(true); // driver OK again: close the pop-up
        }

        boolean known = s.level != StatusInfo.Level.UNKNOWN;
        cardDriver.setText(!known ? "—" : s.driverPresent() ? "Present" : "Absent");
        cardDriver.setTextColor(!known ? 0xFF94A3B8 : s.driverPresent() ? 0xFF22C55E : 0xFF38BDF8);
        SystemControl sc = monitor.sys;
        cardCamera.setText(!sc.known() ? "—" : sc.camera() ? "Connected" : "Unplugged");
        cardCamera.setTextColor(!sc.known() ? 0xFF94A3B8 : sc.camera() ? 0xFF22C55E : 0xFFEF4444);
        renderUpdated();
        renderLink();
        renderToday();
        renderHistory();
        renderSystem();
    }

    // ----------------------------------------- system control (Firebase)

    private void onSystemButton() {
        SystemControl.State st = monitor.sys.state();
        if (st == SystemControl.State.RUNNING || st == SystemControl.State.NOT_RESPONDING) {
            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Stop the monitoring system?")
                    .setMessage("The driver will NOT be watched until you start it again.")
                    .setPositiveButton("Stop", (d, w) -> monitor.sendCommand(false))
                    .setNegativeButton("Cancel", null)
                    .show();
        } else if (st == SystemControl.State.STOPPED) {
            monitor.sendCommand(true);
        }
        systemButton.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80)
                .withEndAction(() -> systemButton.animate().scaleX(1f).scaleY(1f).setDuration(160).start()).start();
    }

    private void renderSystem() {
        if (systemButton == null) return;
        SystemControl sc = monitor.sys;
        SystemControl.State st = sc.state();
        String state, button;
        int color;
        boolean enabled = false, stopStyle = false;
        switch (st) {
            case RUNNING: state = "● Running"; color = 0xFF22C55E; button = "⏹  Stop system"; enabled = true; stopStyle = true; break;
            case NOT_RESPONDING: state = "● Not responding"; color = 0xFFF59E0B; button = "⏹  Stop system"; enabled = true; stopStyle = true; break;
            case STOPPED: state = "● Stopped"; color = 0xFF64748B; button = "▶  Start system"; enabled = true; break;
            case STARTING: state = "● Starting..."; color = 0xFF38BDF8; button = "Starting..."; break;
            case STOPPING: state = "● Stopping..."; color = 0xFFF59E0B; button = "Stopping..."; stopStyle = true; break;
            case BUSY: state = "● Busy"; color = 0xFFF59E0B; button = "Busy"; break;
            case OFFLINE: state = "● Pi offline"; color = 0xFFEF4444; button = "▶  Start system"; break;
            case NO_ACCESS: state = "● No access"; color = 0xFFEF4444; button = "▶  Start system"; break;
            default: state = "● Connecting..."; color = 0xFF94A3B8; button = "▶  Start system";
        }
        if (sc.pending != null && (st == SystemControl.State.RUNNING || st == SystemControl.State.STOPPED
                || st == SystemControl.State.NOT_RESPONDING)) {
            boolean starting = "start".equals(sc.pending); // command sent, waiting for the Pi
            state = starting ? "● Starting..." : "● Stopping...";
            color = starting ? 0xFF38BDF8 : 0xFFF59E0B;
            button = starting ? "Starting..." : "Stopping...";
            enabled = false;
            stopStyle = !starting;
        }
        systemState.setText(state);
        systemState.setTextColor(color);
        systemButton.setText(button);
        systemButton.setEnabled(enabled);
        systemButton.setAlpha(enabled ? 1f : 0.5f);
        systemButton.setBackgroundResource(stopStyle ? R.drawable.bg_button_stop : R.drawable.bg_button_start);
        systemButton.setTextColor(stopStyle ? 0xFFEF4444 : 0xFF0B1220);

        StringBuilder d = new StringBuilder();
        switch (st) {
            case RUNNING:
            case NOT_RESPONDING:
            case STARTING:
                if (sc.uptimeS() >= 0) d.append("Up ").append(uptime(sc.uptimeS()));
                if (!Double.isNaN(sc.fps()) && sc.fps() > 0) d.append("  •  ").append(Math.round(sc.fps())).append(" fps");
                if (!Double.isNaN(sc.cpuTemp())) d.append("  •  Pi ").append(Math.round(sc.cpuTemp())).append("°C");
                if (!sc.boot().isEmpty()) d.append("\n").append(sc.boot());
                if (st == SystemControl.State.NOT_RESPONDING) d.append("\nMonitor is running but not updating");
                break;
            case STOPPED:
                d.append("Tap Start to watch the driver");
                if (!Double.isNaN(sc.cpuTemp())) d.append("  •  Pi ").append(Math.round(sc.cpuTemp())).append("°C");
                if (!sc.lastError().isEmpty()) d.append("\nLast error: ").append(sc.lastError());
                break;
            case OFFLINE:
                d.append("No signal from the Pi").append(sc.time().isEmpty() ? "" : " since " + sc.time())
                        .append(" - is it switched on and online?");
                break;
            case NO_ACCESS:
                d.append("Firebase refused access - publish the database rules (see README)");
                break;
            case BUSY:
                d.append("A test tool is using the camera on the Pi");
                break;
            default:
                d.append(sc.linkDetail.isEmpty() ? "Connecting to Firebase..." : sc.linkDetail);
        }
        if (sc.error != null) d.append("\n⚠️ ").append(sc.error);
        systemDetail.setText(d.toString());
        if (piDetail != null) piDetail.setText("System: " + state.substring(2) + (sc.error == null ? "" : "\n" + sc.error));
    }

    private static String uptime(long s) {
        if (s < 60) return s + " s";
        if (s < 3600) return (s / 60) + " min";
        return (s / 3600) + " h " + ((s % 3600) / 60) + " min";
    }

    private void crossfade(TextView tv, String text) {
        if (text.contentEquals(tv.getText())) return;
        tv.animate().cancel();
        tv.animate().alpha(0f).setDuration(120).withEndAction(() -> {
            tv.setText(text);
            tv.animate().alpha(1f).setDuration(220).start();
        }).start();
    }

    private void renderUpdated() {
        if (cardUpdated == null) return;
        if (monitor.lastUpdateMs == 0) {
            cardUpdated.setText("—");
            return;
        }
        String pi = monitor.piTime != null && monitor.piTime.length() >= 19 ? monitor.piTime.substring(11, 19) : null;
        cardUpdated.setText(pi != null ? pi : ago(monitor.lastUpdateMs));
        headerSub.setText(pi != null ? "Last change " + ago(monitor.lastUpdateMs) : "Driver drowsiness monitor");
    }

    private static String ago(long ms) {
        long s = Math.max(0, (System.currentTimeMillis() - ms) / 1000);
        if (s < 5) return "just now";
        if (s < 60) return s + " s ago";
        if (s < 3600) return (s / 60) + " min ago";
        return (s / 3600) + " h ago";
    }

    private void renderLink() {
        String chip, banner = null;
        int color;
        switch (monitor.link) {
            case LIVE:
                chip = "● Live";
                color = 0xFF22C55E;
                break;
            case DENIED:
                chip = "● No access";
                color = 0xFFEF4444;
                banner = "🔒  Firebase refused access. Allow reading the \"alert\" path in the database rules.";
                break;
            case RETRYING:
                chip = "● Reconnecting";
                color = 0xFFF59E0B;
                banner = "📡  " + (monitor.linkDetail.isEmpty() ? "Reconnecting to Firebase..." : monitor.linkDetail);
                break;
            default:
                chip = "● Connecting";
                color = 0xFF94A3B8;
        }
        linkChip.setText(chip);
        linkChip.setTextColor(color);
        linkBanner.setVisibility(banner == null ? View.GONE : View.VISIBLE);
        if (banner != null) linkBanner.setText(banner);
        linkDetail.setText("Drive Guard cloud (Firebase): " + chip.substring(2)
                + (monitor.linkDetail.isEmpty() ? "" : "\n" + monitor.linkDetail));
    }

    // ----------------------------------------------------------------- today

    private void buildTodayGrid() {
        LinearLayout grid = findViewById(R.id.today_grid);
        int n = StatusInfo.COUNTED.length;
        todayCount = new TextView[n];
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, (int) dp(6), 0, (int) dp(6));
            TextView count = new TextView(this);
            count.setTextSize(22);
            count.setTypeface(null, Typeface.BOLD);
            count.setGravity(Gravity.CENTER);
            count.setText("0");
            TextView label = new TextView(this);
            label.setTextSize(11);
            label.setTextColor(0xFF94A3B8);
            label.setGravity(Gravity.CENTER);
            label.setText(StatusInfo.of(StatusInfo.COUNTED[i]).emoji + " " + StatusInfo.COUNTED_LABELS[i]);
            cell.addView(count);
            cell.addView(label);
            row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            todayCount[i] = count;
        }
    }

    private void renderToday() {
        int[] counts = monitor.todayCounts();
        int total = 0;
        for (int i = 0; i < counts.length; i++) {
            total += counts[i];
            todayCount[i].setText(String.valueOf(counts[i]));
            todayCount[i].setTextColor(counts[i] == 0 ? 0xFF475569 : StatusInfo.of(StatusInfo.COUNTED[i]).color());
        }
        todayTotal.setText(total == 0 ? "no alerts 👍" : total + (total == 1 ? " alert" : " alerts"));
    }

    // --------------------------------------------------------------- history

    private void setupHistoryPage() {
        Button clear = findViewById(R.id.history_clear);
        clear.setOnClickListener(v -> new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Clear history?")
                .setMessage("All saved status changes on this phone will be deleted.")
                .setPositiveButton("Clear", (d, w) -> monitor.clearHistory())
                .setNegativeButton("Cancel", null)
                .show());
    }

    private void renderHistory() {
        int size = monitor.history.size();
        long top = size == 0 ? 0 : monitor.history.get(0).atMs;
        if (size == shownHistorySize && top == shownHistoryTop) return;
        shownHistorySize = size;
        shownHistoryTop = top;

        int alertsToday = 0;
        for (int c : monitor.todayCounts()) alertsToday += c;
        historySummary.setText(size == 0 ? "Nothing yet" : "Today " + alertsToday + " alerts  •  " + size + " saved");

        historyList.removeAllViews();
        if (size == 0) {
            TextView empty = new TextView(this);
            empty.setText("📭\n\nNo status changes yet\nThey will appear here live");
            empty.setGravity(Gravity.CENTER);
            empty.setTextColor(0xFF94A3B8);
            empty.setTextSize(15);
            empty.setPadding(0, (int) dp(80), 0, 0);
            historyList.addView(empty);
            return;
        }
        SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        String lastDay = null;
        for (Prefs.HistoryItem h : monitor.history) {
            String day = dayLabel(h.atMs);
            if (!day.equals(lastDay)) {
                lastDay = day;
                TextView header = new TextView(this);
                header.setText(day.toUpperCase(Locale.getDefault()));
                header.setTextColor(0xFF64748B);
                header.setTextSize(11);
                header.setTypeface(null, Typeface.BOLD);
                header.setLetterSpacing(0.1f);
                header.setPadding((int) dp(4), (int) dp(14), 0, (int) dp(6));
                historyList.addView(header);
            }
            historyList.addView(historyRow(h, time));
        }
    }

    private View historyRow(Prefs.HistoryItem h, SimpleDateFormat time) {
        StatusInfo s = StatusInfo.of(h.code);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_card);
        int pad = (int) dp(12);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) dp(8);
        row.setLayoutParams(lp);

        TextView icon = new TextView(this);
        icon.setText(s.emoji);
        icon.setTextSize(20);
        icon.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Color.argb(50, Color.red(s.color()), Color.green(s.color()), Color.blue(s.color())));
        icon.setBackground(circle);
        int size = (int) dp(44);
        row.addView(icon, new LinearLayout.LayoutParams(size, size));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding((int) dp(12), 0, 0, 0);
        TextView title = new TextView(this);
        title.setText(s.title);
        title.setTextSize(15);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(s.isAlert() ? s.color() : 0xFFE5E7EB);
        TextView sub = new TextView(this);
        String pi = h.piTime != null && h.piTime.length() >= 19 ? "  •  Pi " + h.piTime.substring(11, 19) : "";
        sub.setText(time.format(new Date(h.atMs)) + pi);
        sub.setTextSize(12);
        sub.setTextColor(0xFF94A3B8);
        texts.addView(title);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private static String dayLabel(long ms) {
        Calendar c = Calendar.getInstance();
        Calendar d = Calendar.getInstance();
        d.setTimeInMillis(ms);
        if (c.get(Calendar.YEAR) == d.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == d.get(Calendar.DAY_OF_YEAR)) return "Today";
        c.add(Calendar.DAY_OF_YEAR, -1);
        if (c.get(Calendar.YEAR) == d.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == d.get(Calendar.DAY_OF_YEAR)) return "Yesterday";
        return new SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()).format(new Date(ms));
    }

    // -------------------------------------------------------------- settings

    private void setupSettingsPage() {
        final Prefs p = monitor.prefs;
        bindSwitch(R.id.sw_popup, "popup", p.popup());
        bindSwitch(R.id.sw_notify, "notify", p.notifications());
        bindSwitch(R.id.sw_vibrate, "vibrate", p.vibrate());
        Switch bg = findViewById(R.id.sw_background);
        bg.setChecked(p.background());
        bg.setOnCheckedChangeListener((b, on) -> {
            p.setBool("background", on);
            if (on) MonitorService.start(this); else MonitorService.stop(this);
        });

        final EditText pin = findViewById(R.id.in_pin);
        pin.setText(p.piPin());
        Button savePin = findViewById(R.id.btn_save_pi);
        savePin.setOnClickListener(v -> {
            String value = pin.getText().toString().trim();
            if (value.isEmpty()) {
                Toast.makeText(this, "Enter the system PIN", Toast.LENGTH_SHORT).show();
                return;
            }
            p.setPin(value);
            Toast.makeText(this, "PIN saved", Toast.LENGTH_SHORT).show();
        });

        Button test = findViewById(R.id.btn_test);
        test.setOnClickListener(v -> monitor.testAlert());

        TextView about = findViewById(R.id.about);
        about.setText("Drive Guard 1.0\n"
                + "Live driver status from the in-car Raspberry Pi monitor (camera + AI) via Firebase.\n"
                + "Alerts: eyes closed, head nod, drowsy, yawning, looking away, head tilt, no driver.");
    }

    private void bindSwitch(int id, String key, boolean value) {
        Switch sw = findViewById(id);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((b, on) -> monitor.prefs.setBool(key, on));
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        }
    }

    // ----------------------------------------------------------- alert popup

    @Override
    public void onAlert(StatusInfo s) {
        showAlert(s);
    }

    private void showAlert(StatusInfo s) {
        if (isFinishing() || isDestroyed()) return;
        try {
            if (alertDialog == null || !alertDialog.isShowing()) {
                alertDialog = new Dialog(this, R.style.AlertDialogTheme);
                alertDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
                alertDialog.setContentView(R.layout.dialog_alert);
                alertDialog.setCanceledOnTouchOutside(true);
                alertDialog.findViewById(R.id.alert_ok).setOnClickListener(v -> dismissAlert(true));
                alertDialog.setOnDismissListener(d -> { if (wobble != null) wobble.cancel(); });
                alertDialog.show();
                View card = alertDialog.findViewById(R.id.alert_card);
                card.setScaleX(0.6f);
                card.setScaleY(0.6f);
                card.setAlpha(0f);
                card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(380)
                        .setInterpolator(new OvershootInterpolator(1.6f)).start();
            }
            fillAlert(s);
        } catch (Exception ignored) {
            // never let a pop-up crash the app
        }
    }

    private void fillAlert(StatusInfo s) {
        View card = alertDialog.findViewById(R.id.alert_card);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{s.color(), darker(s.color())});
        bg.setCornerRadius(dp(28));
        card.setBackground(bg);
        ((TextView) alertDialog.findViewById(R.id.alert_emoji)).setText(s.emoji);
        ((TextView) alertDialog.findViewById(R.id.alert_title)).setText(s.title);
        ((TextView) alertDialog.findViewById(R.id.alert_sub)).setText(s.subtitle);
        ((TextView) alertDialog.findViewById(R.id.alert_time)).setText(
                new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()));

        View emoji = alertDialog.findViewById(R.id.alert_emoji);
        if (wobble != null) wobble.cancel();
        wobble = ObjectAnimator.ofFloat(emoji, "rotation", -14f, 14f);
        wobble.setDuration(s.isDanger() ? 160 : 320);
        wobble.setRepeatCount(ValueAnimator.INFINITE);
        wobble.setRepeatMode(ValueAnimator.REVERSE);
        wobble.start();
    }

    private void dismissAlert(boolean animate) {
        final Dialog d = alertDialog;
        if (d == null || !d.isShowing()) return;
        alertDialog = null;
        try {
            View card = d.findViewById(R.id.alert_card);
            if (animate && card != null) {
                card.animate().scaleX(0.85f).scaleY(0.85f).alpha(0f).setDuration(180)
                        .withEndAction(() -> safeDismiss(d)).start();
            } else {
                safeDismiss(d);
            }
        } catch (Exception e) {
            safeDismiss(d);
        }
    }

    private void safeDismiss(Dialog d) {
        try { if (d.isShowing()) d.dismiss(); } catch (Exception ignored) { }
    }

    private static int darker(int c) {
        return Color.rgb((int) (Color.red(c) * 0.55f), (int) (Color.green(c) * 0.55f), (int) (Color.blue(c) * 0.55f));
    }
}
