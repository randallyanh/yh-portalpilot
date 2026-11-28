// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/** The app's only way of talking while in the background. Quiet unless it needs you. */
final class Notifier {

    private static final String QUIET = "signed_in";
    private static final String ATTENTION = "needs_you";
    private static final int ID_RESULT = 1;
    private static final int ID_ASK = 2;

    private Notifier() {}

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel quiet = new NotificationChannel(QUIET,
                c.getString(R.string.channel_signed_in), NotificationManager.IMPORTANCE_LOW);
        quiet.setDescription(c.getString(R.string.channel_signed_in_desc));
        NotificationChannel attention = new NotificationChannel(ATTENTION,
                c.getString(R.string.channel_needs_you), NotificationManager.IMPORTANCE_DEFAULT);
        attention.setDescription(c.getString(R.string.channel_needs_you_desc));
        nm.createNotificationChannel(quiet);
        nm.createNotificationChannel(attention);
    }

    /** Text that came from a web page: one line, no control characters, short. */
    static String clean(String s) {
        if (s == null) return "";
        String t = s.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
        return t.length() > 40 ? t.substring(0, 39) + "…" : t;
    }

    static void show(Context c, Engine.Result r, long networkHandle) {
        channels(c);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        Store store = new Store(c);
        String title = r.key.isEmpty() ? "" : clean(store.title(r.key));
        switch (r.outcome) {
            case SIGNED_IN:
                nm.cancel(ID_ASK);
                nm.notify(ID_RESULT, base(c, QUIET)
                        .setContentTitle(c.getString(R.string.n_signed_in, title))
                        .setContentText(c.getString(R.string.n_signed_in_text))
                        .setTimeoutAfter(10 * 60_000L)
                        .build());
                break;
            case ASK:
                nm.notify(ID_ASK, base(c, ATTENTION)
                        .setContentTitle(c.getString(R.string.n_ask, title))
                        .setStyle(new Notification.BigTextStyle().bigText(c.getString(R.string.n_ask_text, clean(r.detail))))
                        .setContentText(c.getString(R.string.n_ask_text, clean(r.detail)))
                        .addAction(action(c, ActionReceiver.ACCEPT, r.key, networkHandle, R.string.a_accept))
                        .addAction(action(c, ActionReceiver.NEVER, r.key, networkHandle, R.string.a_never))
                        .build());
                break;
            case NEEDS_YOU:
                nm.notify(ID_ASK, base(c, ATTENTION)
                        .setContentTitle(c.getString(R.string.n_needs_you, title))
                        .setContentText(c.getString(reason(r.detail)))
                        .setTimeoutAfter(30 * 60_000L)
                        .build());
                break;
            case FAILED:
                if (r.key.isEmpty()) break; // nothing useful to say
                nm.notify(ID_RESULT, base(c, QUIET)
                        .setContentTitle(c.getString(R.string.n_failed, title))
                        .setContentText(c.getString(R.string.n_failed_text))
                        .setTimeoutAfter(30 * 60_000L)
                        .build());
                break;
            default:
                break;
        }
    }

    static void clearAsk(Context c) {
        c.getSystemService(NotificationManager.class).cancel(ID_ASK);
    }

    /** Stable code for a blocker, stored in history and mapped back by {@link #reason}. */
    static String code(io.github.randallyanh.portalpilot.core.Planner.Blocker b) {
        return b.name().toLowerCase(java.util.Locale.ROOT);
    }

    static int reason(String code) {
        for (io.github.randallyanh.portalpilot.core.Planner.Blocker b : io.github.randallyanh.portalpilot.core.Planner.Blocker.values()) {
            if (!code(b).equals(code)) continue;
            switch (b) {
                case PASSWORD: return R.string.why_password;
                case PERSONAL_INFO: return R.string.why_personal;
                case ACCESS_CODE: return R.string.why_code;
                case PAYMENT: return R.string.why_payment;
                case CONSENT: return R.string.why_consent;
                default: return R.string.why_unknown;
            }
        }
        return R.string.why_unknown;
    }

    private static Notification.Builder base(Context c, String channel) {
        PendingIntent open = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true);
    }

    private static Notification.Action action(Context c, String what, String key, long handle, int label) {
        Intent i = new Intent(c, ActionReceiver.class).setAction(what)
                .putExtra(ActionReceiver.EXTRA_KEY, key)
                .putExtra(ActionReceiver.EXTRA_NETWORK, handle);
        PendingIntent pi = PendingIntent.getBroadcast(c, what.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, c.getString(label), pi).build();
    }
}
