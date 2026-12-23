package com.helmd.oneticket.util;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.helmd.oneticket.MainActivity;
import com.helmd.oneticket.service.ScheduleAlarmReceiver;

/**
 * Highest-priority backup wake-up for scheduled tasks. When exact-alarm access is granted it
 * uses setAlarmClock(), which is exempt from Doze/app-standby throttling and wakes the device a
 * few seconds before the on-sale instant so the service can re-sync the clock and pre-warm the
 * target network path / bring Damai to the foreground.
 */
public final class AlarmScheduler {
    private static final int REQUEST_CODE = 4001;
    public static final long PREWARM_LEAD_MS = 5000L;

    private AlarmScheduler() {}

    private static PendingIntent operation(Context c, boolean create) {
        Intent intent = new Intent(c, ScheduleAlarmReceiver.class).setAction(ScheduleAlarmReceiver.ACTION_FIRE);
        int flags = PendingIntent.FLAG_IMMUTABLE | (create ? PendingIntent.FLAG_UPDATE_CURRENT : PendingIntent.FLAG_NO_CREATE);
        return PendingIntent.getBroadcast(c, REQUEST_CODE, intent, flags);
    }

    private static PendingIntent showIntent(Context c, boolean create) {
        Intent intent = new Intent(c, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_IMMUTABLE | (create ? PendingIntent.FLAG_UPDATE_CURRENT : PendingIntent.FLAG_NO_CREATE);
        return PendingIntent.getActivity(c, REQUEST_CODE + 1, intent, flags);
    }

    public static boolean canScheduleExact(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        }
        return true;
    }

    /** Returns true when an exact alarm was registered; false means rely on the foreground service. */
    public static boolean schedule(Context c, long triggerAtMs) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            long now = System.currentTimeMillis();
            if (am == null || triggerAtMs <= now) return false;
            if (!canScheduleExact(c)) return false;
            PendingIntent pi = operation(c, true);
            if (pi == null) return false;
            long wakeAt = triggerAtMs - PREWARM_LEAD_MS;
            if (wakeAt <= now + 50L) wakeAt = now + 100L;
            if (Build.VERSION.SDK_INT >= 21) {
                try {
                    PendingIntent show = showIntent(c, true);
                    AlarmManager.AlarmClockInfo info = new AlarmManager.AlarmClockInfo(wakeAt, show);
                    am.setAlarmClock(info, pi);
                    return true;
                } catch (SecurityException denied) {
                    // Some OEMs only allow the older exact API even when canScheduleExactAlarms() is true.
                }
            }
            if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wakeAt, pi);
            else am.setExact(AlarmManager.RTC_WAKEUP, wakeAt, pi);
            return true;
        } catch (SecurityException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public static void cancel(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = operation(c, false);
            if (am != null && pi != null) am.cancel(pi);
        } catch (Exception ignored) {}
    }
}
