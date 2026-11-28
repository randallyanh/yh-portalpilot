// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.randallyanh.portalpilot.core.Html;
import io.github.randallyanh.portalpilot.core.Planner;

/**
 * One sign-in attempt on one captive network:
 * check internet, find the login page, decide, press accept, confirm internet works.
 * The whole attempt is limited to {@link #BUDGET_MS}, so it always finishes inside the time
 * Android gives a background broadcast.
 */
final class Engine {

    enum Outcome { ONLINE, SIGNED_IN, ASK, NEEDS_YOU, BLOCKED, FAILED, DISABLED }

    static final class Result {
        final Outcome outcome;
        final String key;      // which login page, "" if unknown
        final String detail;
        Result(Outcome outcome, String key, String detail) { this.outcome = outcome; this.key = key; this.detail = detail; }
        @Override public String toString() { return outcome + " " + key + " " + detail; }
    }

    // Failure codes kept in history; the screen turns them into words.
    static final String NOT_FOUND = "not_found";
    static final String NO_INTERNET = "no_internet";
    static final String NO_WIFI = "no_wifi";

    /** Upper bound for one attempt (Android allows a background broadcast about a minute). */
    static final long BUDGET_MS = 40_000;

    // Plain-HTTP addresses that a login page intercepts (the same ones Android and other systems use).
    private static final String[] PROBES = {
            "http://connectivitycheck.gstatic.com/generate_204",
            "http://www.google.com/gen_204",
            "http://cp.cloudflare.com/generate_204",
            "http://captive.apple.com/hotspot-detect.html",
    };
    // HTTPS addresses that only answer correctly when there is real internet access.
    private static final String[] CHECKS = {
            "https://www.google.com/generate_204",
            "https://cp.cloudflare.com/generate_204",
    };
    private static final int CHECK_TIMEOUT = 5000;
    private static final int MAX_HOPS = 8;
    private static final int MAX_STEPS = 3;

    private final Context context;
    private final Store store;
    private final Network network;
    private final Http http;
    private final long deadline;

    Engine(Context context, Network network) {
        this.context = context.getApplicationContext();
        this.store = new Store(context);
        this.network = network;
        this.deadline = SystemClock.elapsedRealtime() + BUDGET_MS;
        this.http = new Http(network, deadline);
    }

    /** @param approved the person just said yes to this login page (from the notification). */
    Result run(boolean approved) {
        long start = SystemClock.elapsedRealtime();
        if (!store.enabled()) return new Result(Outcome.DISABLED, "", "");
        if (online()) {
            // Internet works; ask Android to re-check so it clears its "sign in" state.
            context.getSystemService(ConnectivityManager.class).reportNetworkConnectivity(network, true);
            return new Result(Outcome.ONLINE, "", "");
        }

        Html.Page page = discover();
        if (page == null) {
            return done(new Result(Outcome.FAILED, "", NOT_FOUND));
        }
        String key = key(page);
        store.setTitle(key, displayTitle(page));
        store.log(key, Store.DETECTED, page.url.getHost());

        if (store.blocked(key)) return new Result(Outcome.BLOCKED, key, "");

        Planner.Verdict v = Planner.plan(page);
        if (!v.ok()) return done(new Result(Outcome.NEEDS_YOU, key, Notifier.code(v.blocker)));
        if (!store.trusted(key) && !approved && !store.acceptNew()) {
            return done(new Result(Outcome.ASK, key, v.plan.control));
        }
        if (approved) store.trust(key);

        Planner.Plan plan = v.plan;
        for (int step = 0; step < MAX_STEPS && remaining() > 3000; step++) {
            // Log what is pressed, never the form contents (they can include tokens and the device MAC).
            Log.i("submit: " + plan.method + " " + plan.url.getHost() + plan.url.getPath() + " via '" + plan.control + "'");
            Html.Page next;
            try {
                next = follow(plan.method, plan.url, plan.body, page.url, null);
            } catch (IOException e) {
                next = null;
                Log.i("submit: " + e.getClass().getSimpleName());
            }
            if (waitOnline()) {
                if (!store.trusted(key)) store.trust(key);
                long ms = SystemClock.elapsedRealtime() - start;
                ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
                cm.reportNetworkConnectivity(network, true); // let Android re-check now
                return done(new Result(Outcome.SIGNED_IN, key, String.valueOf(ms)));
            }
            if (next == null) break;
            Planner.Verdict again = Planner.plan(next);
            if (!again.ok()) break;
            page = next;
            plan = again.plan;
        }
        return done(new Result(Outcome.FAILED, key, NO_INTERNET));
    }

    private long remaining() { return deadline - SystemClock.elapsedRealtime(); }

    private Result done(Result r) {
        switch (r.outcome) {
            case SIGNED_IN: store.log(r.key, Store.SIGNED_IN, r.detail); break;
            case ASK: store.log(r.key, Store.ASKED, r.detail); break;
            case NEEDS_YOU: store.log(r.key, Store.NEEDS_YOU, r.detail); break;
            case FAILED: store.log(r.key, Store.FAILED, r.detail); break;
            default: break;
        }
        return r;
    }

    /**
     * Real internet: an HTTPS check with a valid certificate gets the expected answer.
     * Both checks run at once, so one blocked or slow service (Google in some countries)
     * does not slow it down.
     */
    boolean online() {
        final AtomicBoolean ok = new AtomicBoolean(false);
        final CountDownLatch done = new CountDownLatch(CHECKS.length);
        final CountDownLatch success = new CountDownLatch(1);
        for (final String c : CHECKS) {
            new Thread(() -> {
                try {
                    Http.Response r = http.get(java.net.URI.create(c).toURL(), CHECK_TIMEOUT);
                    if (r.code == 204) {
                        ok.set(true);
                        success.countDown();
                    }
                } catch (IOException e) {
                    Log.i("check " + c + ": " + e.getClass().getSimpleName());
                } finally {
                    done.countDown();
                    if (done.getCount() == 0) success.countDown();
                }
            }, "portalpilot-check").start();
        }
        try {
            success.await(Math.max(0, Math.min(CHECK_TIMEOUT + 1000, remaining())), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ok.get();
    }

    private boolean waitOnline() {
        long[] waits = {400, 1000, 1500, 2500, 4000};
        for (long w : waits) {
            if (remaining() < w + 1000) return online();
            SystemClock.sleep(w);
            if (online()) return true;
        }
        return false;
    }

    /** Ask a plain-HTTP address; the network's login system answers instead. */
    private Html.Page discover() {
        for (String p : PROBES) {
            if (remaining() < 2000) break;
            try {
                URL url = java.net.URI.create(p).toURL();
                Http.Response r = http.portal("GET", url, null, null);
                if (r.code == 204) continue;               // not intercepted
                if (r.isRedirect() || (isPage(r.code) && !looksNormal(p, r.body))) {
                    Html.Page page = follow("GET", url, null, null, r);
                    if (page != null) return page;
                }
            } catch (IOException e) {
                Log.i("probe " + p + ": " + e.getClass().getSimpleName());
            }
        }
        return null;
    }

    /** 511 is the standard "network sign-in required" answer; some portals use 401/403. */
    private static boolean isPage(int code) {
        return code == 200 || code == 511 || code == 401 || code == 403;
    }

    private static boolean looksNormal(String probe, String body) {
        if (probe.contains("captive.apple.com")) return body.contains("<TITLE>Success</TITLE>");
        return body.trim().isEmpty();
    }

    /** Request and follow redirects (HTTP, meta refresh, simple script) to the final page. */
    private Html.Page follow(String method, URL url, String body, URL referer, Http.Response first) throws IOException {
        URL current = url;
        Http.Response r = first;
        for (int hop = 0; hop < MAX_HOPS; hop++) {
            if (!current.getProtocol().equals("http") && !current.getProtocol().equals("https")) return null;
            if (r == null) r = http.portal(method, current, body, referer);
            if (r.isRedirect()) {
                referer = current;
                current = Html.resolve(current, r.location);
                if (current == null) return null;
                if (r.code != 307 && r.code != 308) {    // 307/308 repeat the same request
                    method = "GET";
                    body = null;
                }
                r = null;
                continue;
            }
            keep(current, r.code, r.body);
            Html.Page page = Html.parse(current, r.body);
            if (page.refresh != null && page.forms.isEmpty()) {
                URL next = page.resolve(page.refresh);
                if (next != null && !next.equals(current)) {
                    referer = current;
                    current = next;
                    method = "GET";
                    body = null;
                    r = null;
                    continue;
                }
            }
            return page;
        }
        return null;
    }

    /**
     * Debug builds keep the latest login page (private app storage) so problems can be
     * reported. Release builds keep nothing: a page can contain a guest's name or room.
     */
    private void keep(URL url, int code, String body) {
        if ((context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        File f = new File(context.getFilesDir(), Store.LAST_PAGE);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(("<!-- " + url + " HTTP " + code + " " + new Date() + " -->\n").getBytes(StandardCharsets.UTF_8));
            out.write(body.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w("could not keep page", e);
        }
    }

    /**
     * Identifies a login page: where it is served from, plus its title. Pages without a
     * title are told apart by the address their form posts to.
     */
    static String key(Html.Page page) {
        URL u = page.url;
        int port = u.getPort();
        String host = u.getHost() + (port > 0 && port != u.getDefaultPort() ? ":" + port : "");
        String title = page.title.replaceAll("\\s+", " ").trim();
        if (title.length() > 60) title = title.substring(0, 60);
        if (title.isEmpty()) {
            String path = u.getPath();
            if (!page.forms.isEmpty() && !page.forms.get(0).action.isEmpty()) {
                URL action = page.resolve(page.forms.get(0).action);
                if (action != null) path = action.getPath();
            }
            title = path.length() > 60 ? path.substring(0, 60) : path;
        }
        return host + "|" + title;
    }

    static String displayTitle(Html.Page page) {
        String t = page.title.replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? page.url.getHost() : t;
    }
}
