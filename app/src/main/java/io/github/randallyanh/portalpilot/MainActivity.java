// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The one screen: what is happening now, the one option, setup, remembered login pages and
 * recent activity. Built in code (no layout files, no libraries) from a small set of tokens:
 * five text sizes, a 4 dp spacing grid, 48 dp touch targets, and colours that follow the
 * wallpaper on Android 12+.
 */
public final class MainActivity extends Activity {

    // Type scale (sp).
    private static final int T_APP = 22, T_HERO = 18, T_BODY = 16, T_SMALL = 14, T_LABEL = 12;
    private static final int MAX_ACTIVITY = 15;

    private Store store;
    private LinearLayout root;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String checkResult;
    private boolean checking;
    private Palette c;
    private List<Store.Event> events = new ArrayList<>();

    /** Colour roles. Android 12+: taken from the system's wallpaper-based palette. */
    static final class Palette {
        int bg, card, text, muted, divider, outline;
        int accent, onAccent, container, onContainer, toggleOff;
        int good, warn, bad, warnContainer;

        static Palette of(Context ctx, boolean dark) {
            Palette p = dynamic(ctx, dark);
            if (p == null) p = fixed(dark);
            p.good = dark ? 0xFF6DD58C : 0xFF1E8E3E;
            p.warn = dark ? 0xFFFDD663 : 0xFFB06000;
            p.bad = dark ? 0xFFF28B82 : 0xFFC5221F;
            p.warnContainer = dark ? 0xFF3B2F12 : 0xFFFEF3DC;
            return p;
        }

        private static Palette fixed(boolean dark) {
            Palette p = new Palette();
            p.bg = dark ? 0xFF111318 : 0xFFF3F4F8;
            p.card = dark ? 0xFF1D2026 : 0xFFFFFFFF;
            p.text = dark ? 0xFFE3E3E8 : 0xFF1A1C20;
            p.muted = dark ? 0xFFA9ADB6 : 0xFF5A5F69;
            p.divider = dark ? 0xFF33363D : 0xFFE4E6EB;
            p.outline = dark ? 0xFF8E929B : 0xFF767A84;
            p.accent = dark ? 0xFFAEC6FF : 0xFF2A5BD7;
            p.onAccent = dark ? 0xFF002E6B : 0xFFFFFFFF;
            p.container = dark ? 0xFF1A3A78 : 0xFFDDE6FF;
            p.onContainer = dark ? 0xFFDBE5FF : 0xFF001A43;
            p.toggleOff = dark ? 0xFF33363D : 0xFFE2E3EA;
            return p;
        }

        /** The system palette (Android 12+), or null on older versions. */
        private static Palette dynamic(Context ctx, boolean dark) {
            if (Build.VERSION.SDK_INT < 31) return null;
            Palette p = new Palette();
            p.bg = col(ctx, dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_50);
            p.card = dark ? Toggle.blend(col(ctx, android.R.color.system_neutral1_900),
                    col(ctx, android.R.color.system_neutral1_800), 0.55f)
                    : col(ctx, android.R.color.system_neutral1_10);
            p.text = col(ctx, dark ? android.R.color.system_neutral1_100 : android.R.color.system_neutral1_900);
            p.muted = col(ctx, dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700);
            p.divider = col(ctx, dark ? android.R.color.system_neutral2_800 : android.R.color.system_neutral2_100);
            p.outline = col(ctx, dark ? android.R.color.system_neutral2_400 : android.R.color.system_neutral2_500);
            p.accent = col(ctx, dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
            p.onAccent = col(ctx, dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
            p.container = col(ctx, dark ? android.R.color.system_accent1_700 : android.R.color.system_accent1_100);
            p.onContainer = col(ctx, dark ? android.R.color.system_accent1_100 : android.R.color.system_accent1_900);
            p.toggleOff = col(ctx, dark ? android.R.color.system_neutral2_800 : android.R.color.system_neutral2_100);
            return p;
        }

        private static int col(Context ctx, int id) { return ctx.getColor(id); }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        Notifier.channels(this);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        c = Palette.of(this, dark);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(c.bg);
        scroll.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(32));
        scroll.addView(root);
        setContentView(scroll);
        systemBars(dark);   // needs the window's views, so after setContentView
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = legacyTop(insets);
                bottom = legacyBottom(insets);
            }
            v.setPadding(0, top, 0, bottom);
            return insets;
        });
    }

    /** Content draws behind the system bars (insets are applied as padding); bar icons follow the theme. */
    @SuppressWarnings("deprecation") // setDecorFitsSystemWindows: only called where it still applies
    private void systemBars(boolean dark) {
        getWindow().getDecorView().setBackgroundColor(c.bg);
        if (Build.VERSION.SDK_INT >= 30) {
            if (Build.VERSION.SDK_INT < 35) getWindow().setDecorFitsSystemWindows(false); // automatic from 15
            WindowInsetsController w = getWindow().getInsetsController();
            if (w != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                w.setSystemBarsAppearance(dark ? 0 : light, light);
            }
        } else {
            legacyBars(dark);
        }
    }

    @SuppressWarnings("deprecation")
    private void legacyBars(boolean dark) {
        getWindow().setStatusBarColor(c.bg);
        getWindow().setNavigationBarColor(c.bg);
        if (!dark) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    @SuppressWarnings("deprecation")
    private static int legacyTop(WindowInsets i) { return i.getSystemWindowInsetTop(); }

    @SuppressWarnings("deprecation")
    private static int legacyBottom(WindowInsets i) { return i.getSystemWindowInsetBottom(); }

    @Override
    protected void onResume() {
        super.onResume();
        Watcher.arm(this);
        render();
    }

    private void render() {
        events = store.events();          // read once per screen update
        root.removeAllViews();
        header();
        hero();
        options();
        setupCard();
        pagesSection();
        blockedSection();
        activitySection();
        footer();
    }

    // --- sections -----------------------------------------------------------------------

    private void header() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(12), dp(4), dp(16));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout titles = vertical();
        titles.setPadding(dp(12), 0, 0, 0);
        TextView name = text(getString(R.string.app_name), T_APP, c.text, true);
        name.setAccessibilityHeading(true);
        titles.addView(name);
        titles.addView(text(getString(R.string.tagline), T_SMALL, c.muted, false));
        row.addView(titles, weight());
        root.addView(row);
    }

    /** The big card: what is going on right now, the main switch and "Check now". */
    private void hero() {
        boolean on = store.enabled();
        Network captive = Watcher.captiveWifi(this);
        Network wifi = Watcher.wifi(this);
        long now = System.currentTimeMillis();
        Store.Event lastSignIn = null, lastProblem = null;
        for (Store.Event e : events) {
            if (e.type.equals(Store.SIGNED_IN)) lastSignIn = e;
            else if (e.type.equals(Store.ASKED) || e.type.equals(Store.NEEDS_YOU) || e.type.equals(Store.FAILED)) lastProblem = e;
        }

        int bg = c.container, fg = c.onContainer, badgeBg = c.accent, badgeFg = c.onAccent;
        String title, sub;
        if (!on) {
            title = getString(R.string.status_off);
            sub = getString(R.string.hero_paused_sub);
            bg = c.card;
            fg = c.text;
            badgeBg = c.outline;
            badgeFg = c.card;
        } else if (captive != null && lastProblem != null && now - lastProblem.time < 30 * 60_000L
                && (lastSignIn == null || lastSignIn.time < lastProblem.time)) {
            title = getString(R.string.n_needs_you, pageName(lastProblem.key));
            sub = problemText(lastProblem);
            bg = c.warnContainer;
            fg = c.text;
            badgeBg = c.warn;
            badgeFg = c.card;
        } else if (wifi != null && captive == null && lastSignIn != null && fresh(lastSignIn, now)) {
            title = getString(R.string.n_signed_in, pageName(lastSignIn.key));
            long session = Store.sessionLength(events, lastSignIn.key);
            sub = session > 0
                    ? getString(R.string.hero_until, DateFormat.getTimeFormat(this).format(new Date(lastSignIn.time + session)))
                    : getString(R.string.hero_renews);
        } else {
            title = getString(R.string.status_on);
            sub = getString(R.string.status_how);
        }

        LinearLayout card = card(bg);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView badge = new ImageView(this);
        badge.setImageResource(R.drawable.ic_stat);
        badge.setImageTintList(ColorStateList.valueOf(badgeFg));
        badge.setBackground(oval(badgeBg));
        badge.setPadding(dp(9), dp(9), dp(9), dp(9));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(badge, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout texts = vertical();
        texts.setPadding(dp(14), 0, dp(8), 0);
        TextView t = text(title, T_HERO, fg, true);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        texts.addView(t);
        TextView s = text(sub, T_SMALL, Toggle.withAlpha(fg, 0.8f), false);
        s.setPadding(0, dp(4), 0, 0);
        s.setLineSpacing(0, 1.15f);
        texts.addView(s);
        top.addView(texts, weight());
        Toggle enabled = toggle(on, getString(R.string.switch_enabled));
        enabled.setOnCheckedChangeListener((b, v) -> {
            store.setEnabled(v);
            if (v) Watcher.arm(this); else Watcher.disarm(this);
            render();
        });
        top.addView(enabled);
        card.addView(top);

        if (on) {
            TextView check = button(getString(checking ? R.string.checking : R.string.check_now), true);
            check.setEnabled(!checking);
            check.setAlpha(checking ? 0.6f : 1f);
            check.setOnClickListener(v -> checkNow());
            LinearLayout.LayoutParams lp = wrap();
            lp.topMargin = dp(16);
            card.addView(check, lp);
        }
        if (checkResult != null) {
            TextView r = text(checkResult, T_SMALL, fg, false);
            r.setPadding(dp(2), dp(10), 0, 0);
            r.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            card.addView(r);
        }
        root.addView(card);
    }

    /** A sign-in still counts as current until shortly after its expected end. */
    private boolean fresh(Store.Event signIn, long now) {
        long session = Store.sessionLength(events, signIn.key);
        long window = session > 0 ? session + 10 * 60_000L : 3 * 3600_000L;
        return now - signIn.time < window;
    }

    private void options() {
        LinearLayout card = card(c.card);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = vertical();
        col.addView(text(getString(R.string.accept_new), T_BODY, c.text, false));
        TextView hint = text(getString(R.string.accept_new_hint), T_SMALL, c.muted, false);
        hint.setPadding(0, dp(2), 0, 0);
        col.addView(hint);
        row.addView(col, weight());
        Toggle t = toggle(store.acceptNew(), getString(R.string.accept_new));
        t.setOnCheckedChangeListener((b, v) -> store.setAcceptNew(v));
        row.addView(t);
        row.setOnClickListener(v -> t.toggle());
        card.addView(row);
        root.addView(card);
    }

    private void setupCard() {
        boolean notifications = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        boolean battery = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        boolean xiaomi = "xiaomi".equalsIgnoreCase(Build.MANUFACTURER);
        int starts = backgroundStarts();
        boolean autostart = starts > 0 || (starts == 0 && store.autostartAcknowledged());
        boolean showStart = xiaomi || starts < 0;
        if (notifications && battery && (!showStart || autostart)) return;

        section(getString(R.string.setup_title));
        LinearLayout card = card(c.card);
        TextView why = text(getString(R.string.setup_why), T_SMALL, c.muted, false);
        why.setPadding(0, 0, 0, dp(4));
        card.addView(why);
        card.addView(setupRow(getString(R.string.setup_notifications), notifications, v -> {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }));
        card.addView(setupRow(getString(R.string.setup_battery), battery, v -> open(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))));
        if (showStart) {
            int label = xiaomi ? (starts < 0 ? R.string.setup_autostart_blocked : R.string.setup_autostart)
                    : R.string.setup_background_blocked;
            card.addView(setupRow(getString(label), autostart, v -> {
                store.acknowledgeAutostart();
                Intent i = new Intent().setClassName("com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity");
                if (!open(i)) open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            }));
        }
        root.addView(card);
    }

    /**
     * Whether Android can start PortalPilot in the background: 1 yes, -1 no, 0 not known yet.
     * Judged from the system broadcasts that should have arrived after the last update or
     * restart. Some phones (Xiaomi "Auto-start") silently block them, and then they also
     * block the "Wi-Fi needs sign-in" wake-up.
     */
    private int backgroundStarts() {
        PackageInfo pi;
        try {
            pi = getPackageManager().getPackageInfo(getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
        long now = System.currentTimeMillis();
        long boot = now - SystemClock.elapsedRealtime();
        long grace = 2 * 60_000L;          // give Android time to deliver
        int verdict = 0;
        if (pi.firstInstallTime < boot && now - boot > grace) {
            verdict = store.seen("boot") >= boot - 60_000 ? 1 : -1;
        }
        if (pi.lastUpdateTime > pi.firstInstallTime && pi.lastUpdateTime > boot && now - pi.lastUpdateTime > grace) {
            verdict = store.seen("update") >= pi.lastUpdateTime - 5_000 ? 1 : -1;   // the newer evidence
        }
        return verdict;
    }

    private void pagesSection() {
        section(getString(R.string.pages_title));
        List<String> keys = new ArrayList<>(store.trustedKeys());
        LinearLayout card = card(c.card);
        if (keys.isEmpty()) {
            card.addView(text(getString(R.string.pages_empty), T_SMALL, c.muted, false));
            root.addView(card);
            return;
        }
        Collections.sort(keys, (a, b) -> pageName(a).compareToIgnoreCase(pageName(b)));
        for (int i = 0; i < keys.size(); i++) {
            final String key = keys.get(i);
            if (i > 0) card.addView(divider());
            int n = Store.count(events, key, Store.SIGNED_IN);
            long session = Store.sessionLength(events, key);
            String line = getResources().getQuantityString(R.plurals.signed_in_times, n, n);
            if (session > 0) line += " · " + getString(R.string.session_length, duration(session));
            TextView forget = button(getString(R.string.forget), false);
            forget.setOnClickListener(v -> { store.forget(key); render(); });
            card.addView(listRow(pageName(key), line, forget));
        }
        root.addView(card);
    }

    private void blockedSection() {
        List<String> keys = new ArrayList<>(store.blockedKeys());
        if (keys.isEmpty()) return;
        Collections.sort(keys, (a, b) -> pageName(a).compareToIgnoreCase(pageName(b)));
        section(getString(R.string.blocked_title));
        LinearLayout card = card(c.card);
        for (int i = 0; i < keys.size(); i++) {
            final String key = keys.get(i);
            if (i > 0) card.addView(divider());
            TextView again = button(getString(R.string.allow_again), false);
            again.setOnClickListener(v -> { store.forget(key); store.clearGiveUp(); render(); });
            card.addView(listRow(pageName(key), host(key), again));
        }
        root.addView(card);
    }

    private void activitySection() {
        section(getString(R.string.activity_title));
        LinearLayout card = card(c.card);
        List<Store.Event> shown = new ArrayList<>();
        for (int i = events.size() - 1; i >= 0 && shown.size() < MAX_ACTIVITY; i--) {
            Store.Event e = events.get(i);
            if (!e.type.equals(Store.DETECTED)) shown.add(e);   // "page appeared" is implied by the rest
        }
        if (shown.isEmpty()) {
            card.addView(text(getString(R.string.activity_empty), T_SMALL, c.muted, false));
            root.addView(card);
            return;
        }
        for (int i = 0; i < shown.size(); i++) {
            Store.Event e = shown.get(i);
            if (i > 0) card.addView(divider());
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.TOP);
            row.setPadding(0, dp(12), 0, dp(12));
            View dot = dot(colour(e.type));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
            dlp.topMargin = dp(7);
            row.addView(dot, dlp);
            LinearLayout col = vertical();
            col.setPadding(dp(12), 0, 0, 0);
            col.addView(text(describe(e), T_BODY, c.text, false));
            String when = DateUtils.getRelativeDateTimeString(this, e.time, DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.WEEK_IN_MILLIS, DateUtils.FORMAT_SHOW_TIME).toString();
            TextView meta = text(when + (e.key.isEmpty() ? "" : " · " + pageName(e.key)), T_SMALL, c.muted, false);
            meta.setPadding(0, dp(2), 0, 0);
            col.addView(meta);
            row.addView(col, weight());
            card.addView(row);
        }
        root.addView(card);
    }

    private void footer() {
        if (!events.isEmpty() || !store.trustedKeys().isEmpty() || !store.blockedKeys().isEmpty()) {
            TextView clear = button(getString(R.string.clear_data), false);
            clear.setOnClickListener(v -> {
                store.clearData();
                checkResult = getString(R.string.clear_data_done);
                render();
            });
            LinearLayout.LayoutParams lp = wrap();
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.topMargin = dp(20);
            root.addView(clear, lp);
        }
        TextView foot = text(getString(R.string.footer, versionName()), T_LABEL, c.muted, false);
        foot.setGravity(Gravity.CENTER_HORIZONTAL);
        foot.setPadding(dp(16), dp(12), dp(16), 0);
        root.addView(foot);
    }

    // --- words --------------------------------------------------------------------------

    private String pageName(String key) {
        String t = key.isEmpty() ? "" : Notifier.clean(store.title(key));
        return t.isEmpty() ? "Wi-Fi" : t;
    }

    private static String host(String key) { return key.split("\\|", 2)[0]; }

    private int colour(String type) {
        switch (type) {
            case Store.SIGNED_IN: return c.good;
            case Store.ASKED:
            case Store.NEEDS_YOU: return c.warn;
            case Store.FAILED: return c.bad;
            default: return c.outline;
        }
    }

    private String describe(Store.Event e) {
        switch (e.type) {
            case Store.SIGNED_IN: {
                String took = seconds(e.detail);
                return getString(R.string.ev_signed_in) + (took == null ? "" : " · " + getString(R.string.ev_took, took));
            }
            case Store.ASKED: return getString(R.string.ev_asked);
            case Store.NEEDS_YOU: return getString(Notifier.reason(e.detail));
            case Store.FAILED: return failure(e.detail);
            default: return e.type;
        }
    }

    private String problemText(Store.Event e) {
        switch (e.type) {
            case Store.ASKED: return getString(R.string.hero_ask_sub);
            case Store.NEEDS_YOU: return getString(Notifier.reason(e.detail));
            default: return failure(e.detail);
        }
    }

    private String failure(String code) {
        switch (code) {
            case Engine.NOT_FOUND: return getString(R.string.fail_not_found);
            case Engine.NO_INTERNET: return getString(R.string.fail_no_internet);
            case Engine.NO_WIFI: return getString(R.string.check_no_wifi);
            default: return getString(R.string.ev_failed);
        }
    }

    /** "1234" (or the older "1234 ms") -> "1.2"; null if not a duration. */
    private static String seconds(String detail) {
        String digits = detail.replaceAll("[^0-9]", "");
        if (digits.isEmpty() || digits.length() > 7) return null;
        return String.format(Locale.getDefault(), "%.1f", Long.parseLong(digits) / 1000.0);
    }

    private String duration(long ms) {
        long min = Math.round(ms / 60_000.0);
        if (min < 60) return getString(R.string.minutes, min);
        return min % 60 == 0 ? getString(R.string.hours, min / 60) : getString(R.string.hours_minutes, min / 60, min % 60);
    }

    private void checkNow() {
        checking = true;
        checkResult = null;
        render();
        final Context app = getApplicationContext();
        new Thread(() -> {
            Network n = Watcher.captiveWifi(app);
            if (n == null) n = Watcher.wifi(app);
            String msg;
            Engine.Result r = null;
            if (n == null) {
                msg = getString(R.string.check_no_wifi);
            } else {
                r = PortalReceiver.handle(app, n, false, true);
                switch (r.outcome) {
                    case ONLINE: msg = getString(R.string.check_online); break;
                    case SIGNED_IN: msg = getString(R.string.ev_signed_in); break;
                    case ASK: msg = getString(R.string.check_ask); break;
                    case NEEDS_YOU: msg = getString(Notifier.reason(r.detail)); break;
                    case BLOCKED: msg = getString(R.string.check_blocked); break;
                    case DISABLED: msg = getString(R.string.status_off); break;
                    default: msg = failure(r.detail);
                }
            }
            final String m = msg;
            ui.post(() -> {
                checking = false;
                checkResult = m;
                if (!isFinishing()) render();
            });
            if (r != null) PortalReceiver.afterwards(app, n, r);   // keep watching after this check
        }, "portalpilot-check").start();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        render();
    }

    // --- view helpers ---------------------------------------------------------------------

    private boolean open(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView text(String s, int sp, int colour, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(colour);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return t;
    }

    private void section(String s) {
        TextView t = text(s.toUpperCase(Locale.getDefault()), T_LABEL, c.muted, true);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(8), dp(24), 0, dp(8));
        t.setAccessibilityHeading(true);
        root.addView(t);
    }

    private LinearLayout card(int colour) {
        LinearLayout card = vertical();
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        bg.setColor(colour);
        card.setBackground(bg);
        card.setPadding(dp(20), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(c.divider);
        d.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return d;
    }

    private GradientDrawable oval(int colour) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(colour);
        return g;
    }

    private View dot(int colour) {
        View v = new View(this);
        v.setBackground(oval(colour));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    private Toggle toggle(boolean checked, String label) {
        Toggle t = new Toggle(this, checked, c.accent, c.onAccent, c.toggleOff, c.outline);
        t.setContentDescription(label);
        return t;
    }

    /** A rounded button, at least 48 dp tall: filled (primary) or text-only. */
    private TextView button(String label, boolean filled) {
        TextView b = text(label, T_SMALL + 1, filled ? c.onAccent : c.accent, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(48));
        b.setMinWidth(dp(48));
        b.setPadding(dp(filled ? 24 : 12), 0, dp(filled ? 24 : 12), 0);
        b.setClickable(true);
        b.setFocusable(true);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(24));
        shape.setColor(filled ? c.accent : 0x00000000);
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(24));
        mask.setColor(0xFFFFFFFF);
        int ripple = filled ? Toggle.withAlpha(c.onAccent, 0.2f) : Toggle.withAlpha(c.accent, 0.15f);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, mask));
        return b;
    }

    /** Title, secondary line, and an action on the right. */
    private View listRow(String title, String secondary, View action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = vertical();
        col.addView(text(title, T_BODY, c.text, true));
        if (!secondary.isEmpty()) {
            TextView s = text(secondary, T_SMALL, c.muted, false);
            s.setPadding(0, dp(2), 0, 0);
            col.addView(s);
        }
        row.addView(col, weight());
        row.addView(action);
        return row;
    }

    private View setupRow(String label, boolean done, View.OnClickListener action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        TextView mark = new TextView(this);
        mark.setGravity(Gravity.CENTER);
        mark.setTextSize(T_LABEL);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        if (done) {
            ring.setColor(c.good);
            mark.setText("✓");
            mark.setTextColor(c.card);
        } else {
            ring.setColor(0x00000000);
            ring.setStroke(dp(2), c.outline);
        }
        mark.setBackground(ring);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(mark, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = text(label, T_BODY, done ? c.muted : c.text, false);
        t.setPadding(dp(12), 0, dp(8), 0);
        row.addView(t, weight());
        if (!done) {
            TextView go = button(getString(R.string.setup_fix), false);
            go.setContentDescription(label);
            go.setOnClickListener(action);
            row.addView(go);
        }
        return row;
    }
}
