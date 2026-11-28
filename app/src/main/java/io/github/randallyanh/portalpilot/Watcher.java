// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.SystemClock;

/**
 * Asks Android to wake the app when a Wi-Fi network needs a sign-in. No polling and no
 * background service: Android delivers a broadcast, the app handles it and exits.
 *
 * Android delivers such a broadcast once, then drops that registration five seconds
 * later (ConnectivityService releases PendingIntent requests after sending; verified on
 * Android 16). Registering the same PendingIntent again inside that window would be
 * dropped too, so the watch alternates between two PendingIntents ("slots"): after a
 * delivery on one slot, the other slot is registered.
 */
final class Watcher {

    /**
     * One action per slot. ConnectivityService finds the registration to drop by comparing
     * intents with {@code filterEquals}, which ignores request codes and extras, so the
     * slots must differ in their action to be told apart.
     */
    private static final String[] ACTIONS = {"io.github.randallyanh.portalpilot.PORTAL_0", "io.github.randallyanh.portalpilot.PORTAL_1"};
    private static final int JOB_REARM = 1;

    private Watcher() {}

    private static PendingIntent intent(Context c, int slot) {
        Intent i = new Intent(c, PortalReceiver.class).setAction(ACTIONS[slot]);
        // Mutable: Android adds the network to the intent when it delivers it.
        return PendingIntent.getBroadcast(c, slot, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
    }

    /** The slot an intent from {@link #intent} belongs to, or -1. */
    static int slotOf(Intent intent) {
        String a = intent.getAction();
        for (int s = 0; s < ACTIONS.length; s++) if (ACTIONS[s].equals(a)) return s;
        return -1;
    }

    private static NetworkRequest request() {
        return new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                .build();
    }

    /** Start (or renew) watching on the current slot. Safe to call any number of times. */
    static void arm(Context c) {
        Store store = new Store(c);
        if (!store.enabled()) return;
        int slot = store.slot();
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        try {
            cm.registerNetworkCallback(request(), intent(c, slot));
        } catch (RuntimeException e) {
            Log.w("could not register network callback", e);
        }
        try {
            cm.unregisterNetworkCallback(intent(c, 1 - slot));
        } catch (RuntimeException ignored) {
            // not registered: fine
        }
    }

    /** A delivery arrived on {@code slot}: from now on use the other one. */
    static void delivered(Context c, int slot) {
        if (slot >= 0) new Store(c).setSlot(1 - slot);
    }

    static void cancelRearm(Context c) {
        c.getSystemService(JobScheduler.class).cancel(JOB_REARM);
    }

    static void disarm(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        for (int slot = 0; slot < 2; slot++) {
            try {
                cm.unregisterNetworkCallback(intent(c, slot));
            } catch (RuntimeException ignored) { }
        }
        c.getSystemService(JobScheduler.class).cancel(JOB_REARM);
        SessionJob.cancel(c);
    }

    /** Re-arm later: used while a network still needs the person (re-arming now would fire at once). */
    static void rearmLater(Context c, long delayMs) {
        JobInfo job = new JobInfo.Builder(JOB_REARM, new ComponentName(c, RearmJob.class))
                .setMinimumLatency(delayMs)
                .setOverrideDeadline(delayMs + 60_000)
                .build();
        c.getSystemService(JobScheduler.class).schedule(job);
    }

    /** Waits (briefly) for Android to stop flagging this network as needing a sign-in. */
    static boolean waitUntilClear(Context c, Network network, long timeoutMs) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < end) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(network);
            if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) return true;
            SystemClock.sleep(500);
        }
        return false;
    }

    /**
     * The Wi-Fi network that currently wants a sign-in, if any. getAllNetworks is deprecated in
     * favour of callbacks, but this is a one-off lookup from short-lived code, where a callback
     * would only add a race.
     */
    @SuppressWarnings("deprecation")
    static Network captiveWifi(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) return n;
        }
        return null;
    }

    /** Any connected Wi-Fi network (for "Check now" and session checks). */
    @SuppressWarnings("deprecation")
    static Network wifi(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return n;
        }
        return null;
    }
}
