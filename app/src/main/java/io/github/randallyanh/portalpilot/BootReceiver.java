// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Android forgets the watch on reboot; set it again. Arrival is also recorded: if these
 * broadcasts never arrive, the phone is blocking background starts (see MainActivity).
 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context.getApplicationContext();
        String a = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)) {
            new Store(app).markSeen("boot");
            Watcher.arm(app);
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            new Store(app).markSeen("update");
            Watcher.arm(app);
        }
    }
}
