package com.helmd.oneticket.service;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;

import androidx.annotation.Nullable;

import com.helmd.oneticket.automation.AppAutomationCoordinator;
import com.helmd.oneticket.core.ConfigStore;
import com.helmd.oneticket.core.CredentialVault;
import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskControl;
import com.helmd.oneticket.core.TaskListener;
import com.helmd.oneticket.core.TaskRepository;
import com.helmd.oneticket.core.TaskSnapshot;
import com.helmd.oneticket.engine.TaskRunner;
import com.helmd.oneticket.util.AlarmScheduler;
import com.helmd.oneticket.util.Notifications;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Foreground task host. Keeps the CPU/network alive during a task and stops cleanly on cancel. */
public class TicketTaskService extends Service implements TaskListener {
    public static final String ACTION_START = "com.helmd.oneticket.action.START";
    public static final String ACTION_STOP = "com.helmd.oneticket.action.STOP";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile TaskControl control;
    private volatile boolean stopRequested = false;
    private volatile long lastNotifyAt = 0;
    private volatile boolean destroyed = false;
    private PowerManager.WakeLock cpuWakeLock;
    private WifiManager.WifiLock wifiLock;

    @Override public void onCreate() {
        super.onCreate();
        Notifications.ensureChannels(this);
        TaskRepository.INSTANCE.addListener(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            requestStop();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action)) {
            stopSelfIfIdle(startId);
            return START_NOT_STICKY;
        }
        if (!running.compareAndSet(false, true)) {
            TaskRepository.INSTANCE.log("INFO", "任务已在运行，忽略重复启动或定时备份唤醒");
            return START_NOT_STICKY;
        }
        stopRequested = false;
        acquirePerformanceResources();
        TaskConfig cfg = ConfigStore.load(this);
        TaskSnapshot initial = new TaskSnapshot();
        initial.taskId = "task-" + UUID.randomUUID().toString().substring(0, 8);
        initial.platform = cfg.platform;
        initial.mode = cfg.mode;
        initial.title = cfg.summaryTitle();
        initial.status = TaskSnapshot.WAITING;
        initial.message = "正在启动任务…";
        initial.updatedAt = System.currentTimeMillis();
        TaskRepository.INSTANCE.onSnapshot(initial);
        startForegroundCompat(Notifications.buildOngoing(this, initial));

        executor.execute(() -> executeTask(initial.taskId));
        return START_NOT_STICKY;
    }

    private void executeTask(String taskId) {
        TaskConfig cfg = ConfigStore.load(this);
        String credential = "";
        TaskControl ctl = null;
        String boostMessage = boostWorkerThread();
        try {
            if (cfg.needsCredential()) {
                credential = CredentialVault.load(this, cfg.platform);
            }
            int maxAttempts = "damai_app".equals(cfg.platform) ? 0
                    : (cfg.isPurchase() ? cfg.maxAttempts : cfg.monitorMaxAttempts);
            ctl = new TaskControl(TaskRepository.INSTANCE, taskId, cfg.platform, cfg.mode, cfg.summaryTitle(), maxAttempts);
            control = ctl;
            if (boostMessage != null) ctl.log("INFO", boostMessage);
            if (stopRequested) ctl.cancel();
            ctl.attach(Thread.currentThread());
            if ("damai_app".equals(cfg.platform) && !AppAutomationCoordinator.isAccessibilityEnabled(this)) {
                ctl.finish(Outcome.action("请先在“工具”页开启 OneTicket 大麦自动选票无障碍服务，再启动 App 抢票", ""));
            } else {
                TaskRunner.run(this, cfg, credential, ctl, new File(getFilesDir(), "order_guard"));
            }
        } catch (Exception e) {
            TaskSnapshot failed = new TaskSnapshot();
            failed.taskId = taskId;
            failed.platform = cfg.platform;
            failed.mode = cfg.mode;
            failed.title = cfg.summaryTitle();
            failed.status = Outcome.FAILED;
            failed.message = "任务启动失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            failed.updatedAt = System.currentTimeMillis();
            TaskRepository.INSTANCE.onSnapshot(failed);
        } finally {
            if (ctl != null) control = null;
        }
        main.post(this::finishTask);
    }

    private void finishTask() {
        TaskSnapshot snapshot = TaskRepository.INSTANCE.current();
        try {
            boolean alert = Outcome.FOUND.equals(snapshot.status) || Outcome.SUCCEEDED.equals(snapshot.status)
                    || Outcome.SUBMITTED.equals(snapshot.status)
                    || Outcome.ACTION_REQUIRED.equals(snapshot.status) || Outcome.FAILED.equals(snapshot.status);
            if (alert) {
                Notifications.notifyAlert(this, "OneTicket · " + snapshot.statusLabel(), snapshot.message, snapshot.orderUrl);
            }
        } catch (Exception ignored) {}
        releasePerformanceResources();
        AlarmScheduler.cancel(this);
        running.set(false);
        stopRequested = false;
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
        Notifications.cancelOngoing(this);
        stopSelf();
    }

    private void requestStop() {
        stopRequested = true;
        TaskControl c = control;
        if (c != null) c.cancel();
        AppAutomationCoordinator.get().cancelCurrent();
        AlarmScheduler.cancel(this);
        TaskRepository.INSTANCE.log("SYSTEM", "正在停止任务…");
        if (!running.get()) stopSelf();
    }

    private void stopSelfIfIdle(int startId) {
        if (!running.get()) stopSelf(startId);
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(Notifications.ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(Notifications.ONGOING_ID, notification);
        }
    }

    /**
     * Maximum-priority execution posture: the app requests URGENT_AUDIO (Linux nice -19) for the
     * task worker; if the OEM denies it, falls back to the highest permitted UI/display priority.
     */
    private String boostWorkerThread() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            Thread.currentThread().setPriority(Thread.MAX_PRIORITY);
            return "已把任务线程调到最高优先级";
        } catch (Throwable denied) {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
                Thread.currentThread().setPriority(Thread.MAX_PRIORITY);
                return "系统不允许最高优先级，已尽量提高任务线程优先级";
            } catch (Throwable ignored) {
                return "系统限制了线程优先级，沿用当前优先级";
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void acquirePerformanceResources() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && (cpuWakeLock == null || !cpuWakeLock.isHeld())) {
                cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OneTicket:TaskCpu");
                cpuWakeLock.setReferenceCounted(false);
                cpuWakeLock.acquire(6L * 60L * 60L * 1000L);
                TaskRepository.INSTANCE.log("SYSTEM", "任务期间保持 CPU 运行");
            }
        } catch (Throwable t) {
            TaskRepository.INSTANCE.log("WARN", "无法保持 CPU 运行");
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && (wifiLock == null || !wifiLock.isHeld())) {
                int mode = Build.VERSION.SDK_INT >= 29
                        ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                wifiLock = wm.createWifiLock(mode, "OneTicket:LowLatency");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
                TaskRepository.INSTANCE.log("SYSTEM", "已开启低延迟网络");
            }
        } catch (Throwable t) {
            TaskRepository.INSTANCE.log("WARN", "无法开启低延迟网络，不影响任务运行");
        }
    }

    private void releasePerformanceResources() {
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Throwable ignored) {}
        wifiLock = null;
        try {
            if (cpuWakeLock != null && cpuWakeLock.isHeld()) cpuWakeLock.release();
        } catch (Throwable ignored) {}
        cpuWakeLock = null;
    }

    @Override public void onSnapshot(TaskSnapshot snapshot) {
        long now = System.currentTimeMillis();
        if (now - lastNotifyAt < 250 && snapshot.active()) return;
        lastNotifyAt = now;
        try {
            Notification n = Notifications.buildOngoing(this, snapshot);
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(Notifications.ONGOING_ID, n);
        } catch (Exception ignored) {}
    }

    @Override public void onLog(String level, String message) {
        // TaskRepository already stores logs; the notification reads the latest snapshot.
    }

    @Override public void onDestroy() {
        destroyed = true;
        TaskRepository.INSTANCE.removeListener(this);
        TaskControl c = control;
        if (c != null) c.cancel();
        AppAutomationCoordinator.get().cancelCurrent();
        executor.shutdownNow();
        releasePerformanceResources();
        running.set(false);
        super.onDestroy();
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }
}
