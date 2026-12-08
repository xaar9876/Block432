package com.norman.block432;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.role.RoleManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.Calendar;

/**
 * Daily summary, Sunday weekly report, and health alerts.
 * Uses inexact alarms (no special permission). Re-scheduled on boot and after every app update.
 */
public final class Notifier extends BroadcastReceiver {
    static final String CH_SUMMARY = "summary";
    static final String CH_HEALTH = "health";
    static final String ACTION_DAILY = "com.norman.block432.DAILY";
    static final String ACTION_HEALTH = "com.norman.block432.HEALTH";
    private static final int ID_SUMMARY = 1, ID_WEEKLY = 2, ID_HEALTH = 3;
    private static final String KEY_HEALTH_LAST = "health_last_alert";

    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        try {
            if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
                DebugLog.i(c, "ALARM", "Re-scheduling after " + a);
                schedule(c);
                checkHealth(c, false);
                if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) Backup.writeAuto(c);
            } else if (ACTION_DAILY.equals(a)) {
                dailyJobs(c);
            } else if (ACTION_HEALTH.equals(a)) {
                checkHealth(c, false);
            }
        } catch (Exception e) {
            DebugLog.e(c, "ALARM", "Receiver failed for " + a, e);
        }
    }

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_SUMMARY, "Blocked-call summaries",
                NotificationManager.IMPORTANCE_LOW));
        NotificationChannel h = new NotificationChannel(CH_HEALTH, "Problems (blocking stopped)",
                NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(h);
    }

    static void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, Rules.notifyHour(c));
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), AlarmManager.INTERVAL_DAY, pi(c, ACTION_DAILY));
        am.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + AlarmManager.INTERVAL_HOUR,
                3 * AlarmManager.INTERVAL_HOUR, pi(c, ACTION_HEALTH));
    }

    private static PendingIntent pi(Context c, String action) {
        Intent i = new Intent(c, Notifier.class).setAction(action);
        return PendingIntent.getBroadcast(c, action.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent open(Context c, String tab) {
        Intent i = new Intent(c, MainActivity.class).putExtra("tab", tab)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, tab.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static boolean canPost(Context c) {
        return Build.VERSION.SDK_INT < 33
                || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private static void post(Context c, int id, String channel, String title, String text, String tab) {
        if (!canPost(c)) {
            DebugLog.w(c, "NOTIFY", "Notifications not allowed; skipped: " + title);
            return;
        }
        channels(c);
        Notification n = new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open(c, tab))
                .setAutoCancel(true)
                .build();
        c.getSystemService(NotificationManager.class).notify(id, n);
        DebugLog.i(c, "NOTIFY", title + " | " + text.replace('\n', ' '));
    }

    private static void dailyJobs(Context c) {
        Backup.writeAuto(c);
        checkHealth(c, false);
        long now = System.currentTimeMillis();
        CallStore s = CallStore.get(c);
        if (Rules.notifySummary(c)) {
            int[] day = s.countSince(now - AlarmManager.INTERVAL_DAY);
            if (day[0] > 0) {
                String top = s.topBlockedAreas(now - AlarmManager.INTERVAL_DAY, 3);
                post(c, ID_SUMMARY, CH_SUMMARY,
                        "Blocked " + day[0] + " call" + (day[0] == 1 ? "" : "s") + " today",
                        (top.isEmpty() ? "" : "From: " + top + "\n") + day[1] + " other call" + (day[1] == 1 ? "" : "s")
                                + " rang through. Tap to review.", "calls");
            } else {
                DebugLog.i(c, "NOTIFY", "Daily summary: nothing blocked today, no notification");
            }
        }
        if (Rules.notifyWeekly(c) && Calendar.getInstance().get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
            long week = now - 7 * AlarmManager.INTERVAL_DAY;
            int[] w = s.countSince(week);
            String top = s.topBlockedAreas(week, 5);
            post(c, ID_WEEKLY, CH_SUMMARY, "Weekly report: " + w[0] + " blocked, " + w[1] + " allowed",
                    (top.isEmpty() ? "No blocked calls this week." : "Top blocked area codes: " + top)
                            + "\nTap for the full report.", "report");
        }
    }

    /** Alerts if blocking can't work. At most one alert per 20 hours while the problem lasts. */
    static void checkHealth(Context c, boolean fromApp) {
        RoleManager rm = c.getSystemService(RoleManager.class);
        boolean role = rm != null && rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
        boolean contacts = c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
        SharedPreferences p = Rules.prefs(c);
        if (role && contacts) {
            if (p.getLong(KEY_HEALTH_LAST, 0) != 0) {
                p.edit().putLong(KEY_HEALTH_LAST, 0).apply();
                c.getSystemService(NotificationManager.class).cancel(ID_HEALTH);
                DebugLog.i(c, "HEALTH", "Problem resolved");
            }
            return;
        }
        String problem = !role ? "Block 432 is no longer your Caller ID & spam app, so calls are NOT being screened."
                : "Contacts access was turned off, so blocked area codes are being let through.";
        DebugLog.w(c, "HEALTH", problem);
        if (fromApp) return;
        long last = p.getLong(KEY_HEALTH_LAST, 0);
        if (System.currentTimeMillis() - last < 20 * AlarmManager.INTERVAL_HOUR) return;
        p.edit().putLong(KEY_HEALTH_LAST, System.currentTimeMillis()).apply();
        post(c, ID_HEALTH, CH_HEALTH, "Call blocking stopped", problem + " Tap to fix.", "home");
    }

    /** For the "Send a test notification" button. */
    static void test(Context c) {
        post(c, ID_SUMMARY, CH_SUMMARY, "Test notification", "Notifications from Block 432 are working.", "home");
    }
}
