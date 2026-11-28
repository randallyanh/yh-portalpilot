// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Renews the watch a little after Android delivered (and dropped) it. */
public final class RearmJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        Watcher.arm(getApplicationContext());
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
