// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

/** Logcat helper. Read with: adb logcat -s PortalPilot */
final class Log {
    private static final String TAG = "PortalPilot";
    private Log() {}
    static void i(String msg) { android.util.Log.i(TAG, msg); }
    static void w(String msg, Throwable t) { android.util.Log.w(TAG, msg, t); }
}
