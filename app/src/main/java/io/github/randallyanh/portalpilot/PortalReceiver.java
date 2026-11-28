// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;

/** Woken by Android when a Wi-Fi network needs a sign-in. */
public final class PortalReceiver extends BroadcastReceiver {

    /** Ignore repeat wake-ups for the same network within this window (unless the person asked). */
    private static final long SAME_NETWORK_WINDOW = 90_000;
    /** If this process dies mid-attempt, the watch still comes back after this long. */
    private static final long SAFETY_REARM = 3 * 60_000L;
    /** Waits before trying a network again that PortalPilot could not finish. */
    private static final long[] BACKOFF = {2 * 60_000L, 10 * 60_000L, 30 * 60_000L};
    private static final Object LOCK = new Object();

    @Override
    public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        Watcher.delivered(app, Watcher.slotOf(intent));
        // Safety net first: whatever happens below, watching resumes.
        Watcher.rearmLater(app, SAFETY_REARM);
        final Network network = network(intent);
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                Long wait = waitingFor(app, network);
                if (wait != null) {
                    // Still the network we gave up on: no traffic, no notification, just keep watching.
                    Watcher.rearmLater(app, wait);
                    return;
                }
                Engine.Result r = handle(app, network, false, false);
                afterwards(app, network, r);
            } catch (RuntimeException e) {
                Log.w("unexpected error", e);
            } finally {
                pending.finish();
            }
        }, "portalpilot").start();
    }

    /** How long to stay quiet for this network, or null when it should be tried now. */
    private static Long waitingFor(Context app, Network network) {
        if (network == null) return null;
        Store store = new Store(app);
        if (store.gaveUpHandle() != network.getNetworkHandle()) return null;
        long now = System.currentTimeMillis();
        long until = store.gaveUpUntil();
        // A clock that jumped (backwards, or far forwards) simply ends the wait.
        if (until <= now || until - now > BACKOFF[BACKOFF.length - 1]) return null;
        return until - now;
    }

    /** Decide how to keep watching after one attempt. */
    static void afterwards(Context app, Network network, Engine.Result r) {
        Store store = new Store(app);
        if (r == null) {                      // skipped: handled moments ago
            Watcher.rearmLater(app, SAME_NETWORK_WINDOW + 30_000);
            return;
        }
        // Without a network from the caller, wait on the Wi-Fi Android still flags as needing
        // sign-in, if any. None flagged means it is already clear (or there is no Wi-Fi).
        if (network == null) network = Watcher.captiveWifi(app);
        boolean fine = r.outcome == Engine.Outcome.SIGNED_IN || r.outcome == Engine.Outcome.ONLINE
                || r.outcome == Engine.Outcome.DISABLED;
        // Re-arm straight away once Android agrees the network is fine; a fresh registration
        // on a network still flagged as needing sign-in would fire again at once.
        if (fine && (network == null || Watcher.waitUntilClear(app, network, 15_000))) {
            store.clearGiveUp();
            Watcher.cancelRearm(app);
            Watcher.arm(app);
            return;
        }
        if (network == null) {
            Watcher.rearmLater(app, BACKOFF[0]);
            return;
        }
        // Not finished (needs the person, failed, or Android still disagrees): back off.
        long handle = network.getNetworkHandle();
        int level = store.gaveUpHandle() == handle ? Math.min(store.gaveUpLevel() + 1, BACKOFF.length - 1) : 0;
        if (level == 0 && r.outcome != Engine.Outcome.FAILED) level = 1;   // the person decides; no hurry
        long wait = BACKOFF[level];
        store.giveUp(handle, level, System.currentTimeMillis() + wait);
        Watcher.rearmLater(app, wait);
    }

    @SuppressWarnings("deprecation")
    private static Network network(Intent intent) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(ConnectivityManager.EXTRA_NETWORK, Network.class);
        }
        return intent.getParcelableExtra(ConnectivityManager.EXTRA_NETWORK);
    }

    /**
     * Runs one sign-in attempt. Only one attempt runs at a time, from any entry point.
     *
     * @param approved the person just allowed this login page (notification button)
     * @param force    the person or a session check asked: skip the repeat guard
     * @return the result, or null when skipped because the network was handled moments ago
     */
    static Engine.Result handle(Context app, Network network, boolean approved, boolean force) {
        if (network == null) network = Watcher.captiveWifi(app);
        if (network == null) return new Engine.Result(Engine.Outcome.FAILED, "", Engine.NO_WIFI);
        Store store = new Store(app);
        long handle = network.getNetworkHandle();
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            long last = store.lastRunTime();
            if (!approved && !force && store.lastRunHandle() == handle
                    && now >= last && now - last < SAME_NETWORK_WINDOW) {
                Log.i("already handled this network moments ago");
                return null;
            }
            store.setLastRun(handle, now);
            Engine.Result r = new Engine(app, network).run(approved);
            Log.i("result: " + r.outcome + " " + r.detail);
            Notifier.show(app, r, handle);
            if (r.outcome == Engine.Outcome.SIGNED_IN) SessionJob.scheduleAfterSignIn(app, r.key);
            store.pruneTitles(r.key);
            return r;
        }
    }
}
