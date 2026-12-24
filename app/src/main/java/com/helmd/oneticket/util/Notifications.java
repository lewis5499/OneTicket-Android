package com.helmd.oneticket.util;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.helmd.oneticket.MainActivity;
import com.helmd.oneticket.R;
import com.helmd.oneticket.core.TaskSnapshot;
import com.helmd.oneticket.service.TicketTaskService;

public final class Notifications {
    public static final String CHANNEL_TASK = "oneticket_task";
    public static final String CHANNEL_ALERT = "oneticket_alert";
    public static final int ONGOING_ID = 2001;

    private Notifications() {}

    public static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel task = new NotificationChannel(CHANNEL_TASK, "任务运行状态", NotificationManager.IMPORTANCE_LOW);
        task.setDescription("显示 OneTicket 抢票或余票监控任务的当前状态");
        task.setShowBadge(false);
        nm.createNotificationChannel(task);
        NotificationChannel alert = new NotificationChannel(CHANNEL_ALERT, "开售与订单提醒", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("发现余票、订单已创建或需要人工处理时提醒");
        nm.createNotificationChannel(alert);
    }

    private static int pendingFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    }

    private static PendingIntent openApp(Context c) {
        Intent intent = new Intent(c, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 10, intent, pendingFlags());
    }

    private static PendingIntent openUrl(Context c, String url, String fallbackText) {
        if (url != null && !url.isEmpty()) {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (intent.resolveActivity(c.getPackageManager()) != null) {
                    return PendingIntent.getActivity(c, 11, intent, pendingFlags());
                }
            } catch (Exception ignored) {}
        }
        // If no browser is available, open the app's URL box through MainActivity.
        Intent app = new Intent(c, MainActivity.class);
        app.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 12, app, pendingFlags());
    }

    public static Notification buildOngoing(Context c, TaskSnapshot s) {
        ensureChannels(c);
        Intent stop = new Intent(c, TicketTaskService.class).setAction(TicketTaskService.ACTION_STOP)
                .putExtra(com.helmd.oneticket.core.RunPlan.EXTRA_ID, s.taskId);
        PendingIntent stopPi = PendingIntent.getService(c, s.taskId.hashCode(), stop, pendingFlags());
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL_TASK)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("OneTicket · " + s.statusLabel())
                .setContentText(com.helmd.oneticket.core.TaskRepository.redact(s.message))
                .setContentIntent(openApp(c))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .addAction(0, "停止任务", stopPi);
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    public static void notifyAlert(Context c, String title, String text, String url) {
        try {
            text = com.helmd.oneticket.core.TaskRepository.redact(text);
            ensureChannels(c);
            NotificationManagerCompat nm = NotificationManagerCompat.from(c);
            if (!nm.areNotificationsEnabled()) return;
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL_ALERT)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setDefaults(NotificationCompat.DEFAULT_ALL)
                    .setContentIntent(openUrl(c, url, text));
            if (url != null && !url.isEmpty()) b.addAction(0, "打开官方页面", openUrl(c, url, text));
            nm.notify((int) ((System.currentTimeMillis() / 1000L) % 100000L) + 3000, b.build());
        } catch (SecurityException ignored) {
            // POST_NOTIFICATIONS not granted on Android 13+; the in-app result remains visible.
        } catch (Exception ignored) {}
    }

    public static void cancelOngoing(Context c) {
        try {
            NotificationManagerCompat.from(c).cancel(ONGOING_ID);
        } catch (Exception ignored) {}
    }
}
