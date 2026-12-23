package com.helmd.oneticket.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

import com.helmd.oneticket.core.ConfigStore;
import com.helmd.oneticket.core.TaskConfig;

/** Exact-alarm backup: starts the foreground service if the process was not already waiting. */
public class ScheduleAlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_FIRE = "com.helmd.oneticket.action.SCHEDULE_FIRE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_FIRE.equals(intent.getAction())) return;
        TaskConfig cfg = ConfigStore.load(context);
        if (cfg.startAt <= 0) return;
        long now = System.currentTimeMillis();
        // Allow a small early window (alarm delivery can be a few ms early) but do not revive stale schedules.
        if (cfg.startAt < now - 120_000L || cfg.startAt > now + 24L * 3600_000L) return;
        try {
            Intent start = new Intent(context, TicketTaskService.class).setAction(TicketTaskService.ACTION_START);
            ContextCompat.startForegroundService(context, start);
        } catch (Exception ignored) {}
    }
}
