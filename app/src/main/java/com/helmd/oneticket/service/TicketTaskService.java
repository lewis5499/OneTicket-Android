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
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.helmd.oneticket.automation.AppAutomationCoordinator;
import com.helmd.oneticket.core.ConfigStore;
import com.helmd.oneticket.core.RunPlan;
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
    private String activeId = "";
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
            if (activeId.equals(intent.getStringExtra(RunPlan.EXTRA_ID))) requestStop();
            stopSelfIfIdle(startId);
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action)) {
            stopSelfIfIdle(startId);
            return START_NOT_STICKY;
        }
        if (running.get()) return START_NOT_STICKY;
        String id = intent.getStringExtra(RunPlan.EXTRA_ID);
        RunPlan pending = ConfigStore.active();
        if (pending == null || pending.claimed || !pending.id.equals(id)) {
            stopSelfIfIdle(startId);
            return START_NOT_STICKY;
        }
        try {
            RunPlan plan = ConfigStore.claim(this, id);
            if (plan == null) throw new IllegalStateException();
            activeId = plan.id;
            stopRequested = false;
            running.set(true);
            TaskSnapshot initial = plan.waiting();
            startForegroundCompat(Notifications.buildOngoing(this, initial));
            TaskRepository.INSTANCE.onSnapshot(initial);
            acquirePerformanceResources();
            executor.execute(() -> executeTask(plan));
        } catch (Exception e) {
            ConfigStore.clear(this, id);
            TaskRepository.INSTANCE.resetIdle("启动失败，请检查系统权限和定时任务");
            running.set(false);
            releasePerformanceResources();
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    private void executeTask(RunPlan plan) {
        TaskConfig cfg = plan.task();
        String credential = plan.credential();
        String taskId = plan.id;
        TaskControl ctl = null;
        try {
            int maxAttempts = "damai_app".equals(cfg.platform) ? 0
                    : (cfg.isPurchase() ? cfg.maxAttempts : cfg.monitorMaxAttempts);
            ctl = new TaskControl(TaskRepository.INSTANCE, taskId, cfg.platform, cfg.mode, cfg.summaryTitle(), maxAttempts);
            control = ctl;
            ctl.attach(Thread.currentThread());
            if (stopRequested) ctl.cancel();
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
            failed.message = "任务启动失败，请检查配置和系统权限";
            failed.updatedAt = System.currentTimeMillis();
            TaskRepository.INSTANCE.onSnapshot(failed);
        } finally {
            if (ctl != null) control = null;
        }
        main.post(() -> { if (!destroyed && running.get() && taskId.equals(activeId)) finishTask(); });
    }

    private void finishTask() {
        TaskSnapshot snapshot = TaskRepository.INSTANCE.current();
        try {
            boolean alert = Outcome.FOUND.equals(snapshot.status) || Outcome.SUCCEEDED.equals(snapshot.status)
                    || Outcome.SUBMITTED.equals(snapshot.status) || Outcome.READY.equals(snapshot.status)
                    || Outcome.ACTION_REQUIRED.equals(snapshot.status) || Outcome.FAILED.equals(snapshot.status);
            if (alert) {
                Notifications.notifyAlert(this, "OneTicket · " + snapshot.statusLabel(), snapshot.message, snapshot.orderUrl);
            }
        } catch (Exception ignored) {}
        releasePerformanceResources();
        ConfigStore.clear(this, activeId);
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

    @Override public void onTimeout(int startId, int fgsType) {
        requestStop();
        TaskControl ctl = control;
        if (ctl != null) ctl.finish(Outcome.action("系统限制了后台运行时间，请核对任务", ""));
        if (running.get()) finishTask();
        else stopSelf();
    }

    @SuppressWarnings("deprecation")
    private void acquirePerformanceResources() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && (cpuWakeLock == null || !cpuWakeLock.isHeld())) {
                cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OneTicket:TaskCpu");
                cpuWakeLock.setReferenceCounted(false);
                cpuWakeLock.acquire(5L * 60_000L);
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
        if (!running.get() || !activeId.equals(snapshot.taskId)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastNotifyAt < 250 && snapshot.active() && !snapshot.message.contains("请本人")) return;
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
        if (running.get() && ConfigStore.clear(this, activeId)) TaskRepository.INSTANCE.resetIdle("任务意外中断，请先核对订单");
        executor.shutdownNow();
        releasePerformanceResources();
        running.set(false);
        super.onDestroy();
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }
}
