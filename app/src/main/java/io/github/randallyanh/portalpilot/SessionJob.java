// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.Network;
import android.os.PersistableBundle;

/**
 * Many login pages expire after a fixed time (two hours, for example). Android may take
 * up to ten minutes to notice. Once PortalPilot has learned how long a page's sessions last,
 * it checks around that moment and signs in again straight away.
 *
 * Cost: a handful of small HTTPS requests per session, only on networks it signed in to.
 */
public final class SessionJob extends JobService {

    private static final int JOB_ID = 2;
    private static final String KEY = "key";
    private static final String UNTIL = "until";
    private static final long EARLY = 90_000;        // start checking this long before the expected end
    private static final long STEP = 60_000;         // then once a minute
    private static final long LATE = 15 * 60_000L;   // and give up this long after it

    /** Called after a successful sign-in. */
    static void scheduleAfterSignIn(Context c, String key) {
        long length = new Store(c).sessionLength(key);
        if (length <= 0) return;                      // not learned yet: rely on Android
        long first = Math.max(STEP, length - EARLY);
        schedule(c, key, first, System.currentTimeMillis() + length + LATE);
    }

    private static void schedule(Context c, String key, long delay, long until) {
        PersistableBundle extras = new PersistableBundle();
        extras.putString(KEY, key);
        extras.putLong(UNTIL, until);
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(c, SessionJob.class))
                .setMinimumLatency(delay)
                .setOverrideDeadline(delay + 30_000)
                .setExtras(extras)
                .build();
        c.getSystemService(JobScheduler.class).schedule(job);
    }

    static void cancel(Context c) {
        c.getSystemService(JobScheduler.class).cancel(JOB_ID);
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        final Context app = getApplicationContext();
        final String key = params.getExtras().getString(KEY, "");
        final long until = params.getExtras().getLong(UNTIL, 0);
        new Thread(() -> {
            try {
                Network wifi = Watcher.wifi(app);
                if (wifi == null || !new Store(app).enabled()) return;
                if (new Engine(app, wifi).online()) {
                    if (System.currentTimeMillis() + STEP < until) schedule(app, key, STEP, until);
                    return;
                }
                Log.i("session ended; signing in again");
                Engine.Result r = PortalReceiver.handle(app, wifi, false, true);
                PortalReceiver.afterwards(app, wifi, r);
            } catch (RuntimeException e) {
                Log.w("session check failed", e);
            } finally {
                jobFinished(params, false);
            }
        }, "portalpilot-session").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
