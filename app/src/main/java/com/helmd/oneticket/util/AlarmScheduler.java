package com.helmd.oneticket.util;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.helmd.oneticket.MainActivity;
import com.helmd.oneticket.service.ScheduleAlarmReceiver;

import com.helmd.oneticket.core.RunPlan;
import com.helmd.oneticket.core.ClockSync;

/** Deferred, single-use start. The foreground service only runs near the target. */
public final class AlarmScheduler {
    private static final int REQUEST_CODE = 4001;

    private AlarmScheduler() {}

    private static PendingIntent operation(Context c, RunPlan plan) {
        Intent intent = new Intent(c, ScheduleAlarmReceiver.class).setAction(ScheduleAlarmReceiver.ACTION_FIRE);
        if (plan != null) intent.putExtra(RunPlan.EXTRA_ID, plan.id);
        int flags = PendingIntent.FLAG_IMMUTABLE | (plan != null ? PendingIntent.FLAG_UPDATE_CURRENT : PendingIntent.FLAG_NO_CREATE);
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

    public static boolean schedule(Context c, RunPlan plan) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            long wakeAt = plan.target - RunPlan.LEAD_MS - ClockSync.offsetMs();
            if (!plan.scheduled || am == null || !canScheduleExact(c) || wakeAt <= System.currentTimeMillis())
                return false;
            PendingIntent pi = operation(c, plan);
            if (pi == null) return false;
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(wakeAt, showIntent(c, true)), pi);
            return true;
        } catch (RuntimeException denied) {
            return false;
        }
    }

    public static void cancel(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = operation(c, null);
            if (am != null && pi != null) { am.cancel(pi); pi.cancel(); }
        } catch (Exception ignored) {}
    }
}
