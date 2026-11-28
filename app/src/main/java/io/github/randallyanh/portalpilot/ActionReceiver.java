// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Network;

/** Buttons on the "new login page" notification. */
public final class ActionReceiver extends BroadcastReceiver {

    static final String ACCEPT = "io.github.randallyanh.portalpilot.ACCEPT";
    static final String NEVER = "io.github.randallyanh.portalpilot.NEVER";
    static final String EXTRA_KEY = "key";
    static final String EXTRA_NETWORK = "network";

    @Override
    public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        String key = intent.getStringExtra(EXTRA_KEY);
        if (key == null) return;
        Store store = new Store(app);
        Notifier.clearAsk(app);
        if (NEVER.equals(intent.getAction())) {
            store.block(key);
            return;
        }
        if (!ACCEPT.equals(intent.getAction())) return;
        store.trust(key);
        store.clearGiveUp();
        long handle = intent.getLongExtra(EXTRA_NETWORK, 0);
        final Network network = handle != 0 ? Network.fromNetworkHandle(handle) : null;
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                Engine.Result r = PortalReceiver.handle(app, network, true, false);
                PortalReceiver.afterwards(app, network, r);
            } catch (RuntimeException e) {
                Log.w("unexpected error", e);
            } finally {
                pending.finish();
            }
        }, "portalpilot-accept").start();
    }
}
