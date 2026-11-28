// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Everything the app remembers. All of it stays on the phone, in the app's private storage. */
final class Store {

    static final String SIGNED_IN = "signed_in";
    static final String DETECTED = "detected";
    static final String ASKED = "asked";
    static final String NEEDS_YOU = "needs_you";
    static final String FAILED = "failed";
    static final String ONLINE = "online";

    /** One line of history. */
    static final class Event {
        final long time;
        final String key;
        final String type;
        final String detail;
        Event(long time, String key, String type, String detail) {
            this.time = time; this.key = key; this.type = type; this.detail = detail;
        }
    }

    static final String LAST_PAGE = "last_page.html";
    private static final int MAX_EVENTS = 300;
    /** Every read-modify-write of preferences or the history file, from any thread or entry point. */
    private static final Object LOCK = new Object();
    private final SharedPreferences prefs;
    private final File history;
    private final File lastPage;

    Store(Context c) {
        prefs = c.getSharedPreferences("portalpilot", Context.MODE_PRIVATE);
        history = new File(c.getFilesDir(), "history.tsv");
        lastPage = new File(c.getFilesDir(), LAST_PAGE);
    }

    boolean enabled() { return prefs.getBoolean("enabled", true); }
    void setEnabled(boolean on) { prefs.edit().putBoolean("enabled", on).apply(); }

    /** Accept simple pages the first time they are seen, without asking. Off by default. */
    boolean acceptNew() { return prefs.getBoolean("accept_new", false); }
    void setAcceptNew(boolean on) { prefs.edit().putBoolean("accept_new", on).apply(); }

    boolean autostartAcknowledged() { return prefs.getBoolean("autostart_ack", false); }

    /** When a system broadcast last reached the app ("boot", "update"); 0 if never. */
    long seen(String what) { return prefs.getLong("seen_" + what, 0); }
    void markSeen(String what) { prefs.edit().putLong("seen_" + what, System.currentTimeMillis()).apply(); }
    void acknowledgeAutostart() { prefs.edit().putBoolean("autostart_ack", true).apply(); }

    boolean trusted(String key) { return prefs.getStringSet("trusted", Collections.<String>emptySet()).contains(key); }
    boolean blocked(String key) { return prefs.getStringSet("blocked", Collections.<String>emptySet()).contains(key); }

    void trust(String key) { synchronized (LOCK) { edit("trusted", key, true); edit("blocked", key, false); } }
    void block(String key) { synchronized (LOCK) { edit("blocked", key, true); edit("trusted", key, false); } }

    /** Forget a login page completely: trust, block and its stored title. */
    void forget(String key) {
        synchronized (LOCK) {
            edit("trusted", key, false);
            edit("blocked", key, false);
            prefs.edit().remove("title:" + key).apply();
        }
    }

    Set<String> trustedKeys() { return new HashSet<>(prefs.getStringSet("trusted", Collections.<String>emptySet())); }
    Set<String> blockedKeys() { return new HashSet<>(prefs.getStringSet("blocked", Collections.<String>emptySet())); }

    /** Delete everything the app has stored (settings stay). */
    void clearData() {
        synchronized (LOCK) {
            SharedPreferences.Editor e = prefs.edit();
            for (String k : prefs.getAll().keySet()) {
                if (k.startsWith("title:") || k.equals("trusted") || k.equals("blocked") || k.startsWith("gaveup_")
                        || k.startsWith("last_run_")) e.remove(k);
            }
            e.apply();
            if (history.exists() && !history.delete()) Log.w("could not delete history", null);
            if (lastPage.exists() && !lastPage.delete()) Log.w("could not delete last page", null);
        }
    }

    void setTitle(String key, String title) {
        // Titles are kept only for pages the person decided about or that are being asked about now.
        synchronized (LOCK) { prefs.edit().putString("title:" + key, title).apply(); }
    }

    /** Remove titles of pages that are neither trusted nor blocked, except {@code keep}. */
    void pruneTitles(String keep) {
        synchronized (LOCK) {
            Set<String> wanted = trustedKeys();
            wanted.addAll(blockedKeys());
            SharedPreferences.Editor e = prefs.edit();
            for (String k : prefs.getAll().keySet()) {
                if (k.startsWith("title:") && !wanted.contains(k.substring(6)) && !k.substring(6).equals(keep)) e.remove(k);
            }
            e.apply();
        }
    }
    String title(String key) {
        String t = prefs.getString("title:" + key, "");
        return t.isEmpty() ? key.split("\\|", 2)[0] : t;
    }

    private void edit(String set, String key, boolean add) {
        Set<String> s = new HashSet<>(prefs.getStringSet(set, Collections.<String>emptySet()));
        if (add) s.add(key); else s.remove(key);
        prefs.edit().putStringSet(set, s).apply();
    }

    void log(String key, String type, String detail) {
        synchronized (LOCK) { write(key, type, detail); }
        Log.i(type + " " + key + " " + detail);
    }

    private void write(String key, String type, String detail) {
        List<String> lines = readLines();
        lines.add(System.currentTimeMillis() + "\t" + clean(key) + "\t" + type + "\t" + clean(detail));
        if (lines.size() > MAX_EVENTS) lines = lines.subList(lines.size() - MAX_EVENTS, lines.size());
        File tmp = new File(history.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            for (String l : lines) out.write((l + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w("could not write history", e);
            return;
        }
        if (!tmp.renameTo(history)) Log.w("could not replace history", null);
    }

    List<Event> events() {
        List<String> lines;
        synchronized (LOCK) { lines = readLines(); }
        List<Event> out = new ArrayList<>();
        for (String l : lines) {
            String[] p = l.split("\t", 4);
            if (p.length < 4) continue;
            try {
                out.add(new Event(Long.parseLong(p[0]), p[1], p[2], p[3]));
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /**
     * How long sessions last on this login page: time from a sign-in to the next time the
     * page came back. Median of recent sessions, or -1 when not known yet.
     */
    long sessionLength(String key) { return sessionLength(events(), key); }

    static long sessionLength(List<Event> events, String key) {
        List<Long> lengths = new ArrayList<>();
        long since = -1;
        for (Event e : events) {
            if (!e.key.equals(key)) continue;
            if (e.type.equals(SIGNED_IN)) since = e.time;
            else if (e.type.equals(DETECTED) && since > 0) {
                long d = e.time - since;
                if (d > 60_000 && d < 24 * 3600_000L) lengths.add(d);
                since = -1;
            }
        }
        if (lengths.isEmpty()) return -1;
        List<Long> recent = lengths.subList(Math.max(0, lengths.size() - 5), lengths.size());
        List<Long> sorted = new ArrayList<>(recent);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    static int count(List<Event> events, String key, String type) {
        int n = 0;
        for (Event e : events) if (e.key.equals(key) && e.type.equals(type)) n++;
        return n;
    }

    // The last network handled, so a burst of wake-ups for it is handled once.
    long lastRunHandle() { return prefs.getLong("last_run_handle", 0); }
    long lastRunTime() { return prefs.getLong("last_run_time", 0); }
    void setLastRun(long networkHandle, long when) {
        prefs.edit().putLong("last_run_handle", networkHandle).putLong("last_run_time", when).apply();
    }

    /**
     * A network PortalPilot could not finish (it needs the person, or it failed). While it
     * stays connected, wake-ups for it are skipped without any network traffic, and the
     * next try waits longer each time.
     */
    long gaveUpHandle() { return prefs.getLong("gaveup_handle", 0); }
    long gaveUpUntil() { return prefs.getLong("gaveup_until", 0); }
    int gaveUpLevel() { return prefs.getInt("gaveup_level", 0); }
    void giveUp(long handle, int level, long until) {
        prefs.edit().putLong("gaveup_handle", handle).putInt("gaveup_level", level).putLong("gaveup_until", until).apply();
    }
    void clearGiveUp() {
        prefs.edit().remove("gaveup_handle").remove("gaveup_level").remove("gaveup_until").apply();
    }

    /** Which of the two wake-up registrations is current (see Watcher). */
    int slot() { return prefs.getInt("slot", 0); }
    // commit, not apply: the process may be gone moments after a wake-up, and a lost write
    // here would re-register the slot Android is about to drop.
    @android.annotation.SuppressLint("ApplySharedPref")
    void setSlot(int slot) { prefs.edit().putInt("slot", slot).commit(); }

    private List<String> readLines() {
        List<String> lines = new ArrayList<>();
        if (!history.exists()) return lines;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(history), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) if (!l.isEmpty()) lines.add(l);
        } catch (IOException e) {
            Log.w("could not read history", e);
        }
        return lines;
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' '); }
}
