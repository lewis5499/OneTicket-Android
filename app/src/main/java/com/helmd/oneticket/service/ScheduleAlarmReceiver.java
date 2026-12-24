package com.helmd.oneticket.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.ConfigStore;
import com.helmd.oneticket.core.RunPlan;
import com.helmd.oneticket.core.TaskRepository;
import com.helmd.oneticket.util.Notifications;

/** Ignore stale alarms, including pre-migration alarms without a matching plan id. */
public final class ScheduleAlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_FIRE = "com.helmd.oneticket.action.SCHEDULE_FIRE";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_FIRE.equals(intent.getAction())) return;
        String id = intent.getStringExtra(RunPlan.EXTRA_ID);
        RunPlan plan = ConfigStore.active();
        if (plan == null || !plan.scheduled || plan.claimed || !plan.id.equals(id)) return;
        try {
            if (!plan.accepts(id, ClockSync.nowMs())) throw new IllegalStateException();
            Intent start = new Intent(context, TicketTaskService.class)
                    .setAction(TicketTaskService.ACTION_START).putExtra(RunPlan.EXTRA_ID, id);
            ContextCompat.startForegroundService(context, start);
        } catch (RuntimeException denied) {
            ConfigStore.clear(context, id);
            String message = "未能按时启动，请检查时间与系统权限，重新核对任务";
            TaskRepository.INSTANCE.resetIdle(message);
            Notifications.notifyAlert(context, "OneTicket · 定时任务未启动", message, "");
        }
    }
}
