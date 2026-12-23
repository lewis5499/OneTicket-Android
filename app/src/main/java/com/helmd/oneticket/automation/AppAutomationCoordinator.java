package com.helmd.oneticket.automation;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskControl;
import com.helmd.oneticket.net.DamaiClient;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Bridges DamaiFlowEngine to AccessibilityService with an event-driven hot path.
 * Accessibility events pull the next decision in ~12 ms; a periodic tick is only a fallback
 * for pages that emit no content-change events.
 */
public final class AppAutomationCoordinator {
    private static final AppAutomationCoordinator INSTANCE = new AppAutomationCoordinator();
    public static AppAutomationCoordinator get() { return INSTANCE; }

    private static final long EVENT_COALESCE_MS = 12L;
    private static final long MIN_CLICK_GAP_MS = 16L;
    private static final long CLICK_FALLBACK_MS = 140L;
    private static final long ACTIVE_FALLBACK_MS = 45L;
    private static final long IDLE_PAGE_FALLBACK_MS = 220L;

    public static final class Session {
        public final DamaiFlowEngine engine;
        public final TaskControl control;
        public final ConfigSnapshot snapshot;
        public final CountDownLatch done = new CountDownLatch(1);
        public volatile Outcome outcome = null;
        public volatile boolean active = true;

        Session(DamaiFlowEngine engine, TaskControl control, ConfigSnapshot snapshot) {
            this.engine = engine;
            this.control = control;
            this.snapshot = snapshot;
        }
    }

    private static final class ConfigSnapshot {
        boolean autoSubmit;
        int count;
        int priceIndex;
        String priceText;
        String dateText;
        String viewers;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Session session;
    private volatile DamaiAccessibilityService service;
    private volatile String lastWaitMessage = "";
    private volatile long lastWaitAt = 0;
    private volatile String lastProgressMessage = "";
    private volatile long lastProgressAt = 0;
    private volatile long lastClickAt = 0;
    private volatile boolean eventTickPending = false;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Session s = session;
            if (s == null || !s.active) return;
            DamaiAccessibilityService svc = service;
            if (svc == null) {
                emitWait(s, "无障碍服务还没连上，请到系统设置里开启“OneTicket 大麦自动选票”");
                main.removeCallbacks(this);
                main.postDelayed(this, 250L);
                return;
            }
            List<UiNode> nodes;
            try {
                nodes = svc.captureNodes();
            } catch (Exception e) {
                emitWait(s, "读取大麦页面出错，稍后重试");
                main.removeCallbacks(this);
                main.postDelayed(this, 250L);
                return;
            }
            DamaiFlowEngine.Decision d = s.engine.evaluate(nodes, SystemClock.elapsedRealtime());
            long nextDelay = handle(s, svc, d);
            if (nextDelay > 0 && session == s && s.active) {
                main.removeCallbacks(this);
                main.postDelayed(this, nextDelay);
            }
        }
    };

    /** Triggered by an accessibility event: pull the next tick to the front of the queue. */
    private final Runnable eventTick = new Runnable() {
        @Override public void run() {
            eventTickPending = false;
            Session s = session;
            if (s == null || !s.active || service == null) return;
            main.removeCallbacks(tick);
            main.post(tick);
        }
    };

    private AppAutomationCoordinator() {}

    public static boolean isAccessibilityEnabled(Context context) {
        try {
            String enabled = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            ComponentName cn = new ComponentName(context, DamaiAccessibilityService.class);
            String flat = cn.flattenToString();
            String shortFlat = cn.flattenToShortString();
            for (String part : enabled.split(":")) {
                if (part.equalsIgnoreCase(flat) || part.equalsIgnoreCase(shortFlat)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public boolean isServiceConnected() { return service != null; }

    public void attachService(DamaiAccessibilityService svc) {
        this.service = svc;
        Session s = session;
        if (s != null && s.active) scheduleTick(0L);
    }

    public void detachService(DamaiAccessibilityService svc) {
        if (this.service == svc) {
            this.service = null;
            main.removeCallbacks(tick);
            main.removeCallbacks(eventTick);
            eventTickPending = false;
            Session s = session;
            if (s != null && s.active) {
                Session current = s;
                main.postDelayed(() -> {
                    if (session == current && current.active && service == null) {
                        finishSession(current, Outcome.action("无障碍服务已断开，任务已停止。请重新开启服务后再启动任务", ""));
                    }
                }, 3000);
            }
        }
    }

    public Session begin(TaskConfig cfg, TaskControl control) {
        cancelCurrent();
        DamaiFlowEngine.Config engineCfg = DamaiFlowEngine.Config.from(cfg);
        DamaiFlowEngine engine = new DamaiFlowEngine(engineCfg, SystemClock.elapsedRealtime());
        ConfigSnapshot snap = new ConfigSnapshot();
        snap.autoSubmit = cfg.autoSubmit;
        snap.count = cfg.count;
        snap.priceIndex = cfg.appPriceIndex;
        snap.priceText = cfg.appPriceText;
        snap.dateText = cfg.appDateText;
        snap.viewers = cfg.appViewers;
        Session s = new Session(engine, control, snap);
        lastWaitMessage = "";
        lastWaitAt = 0;
        lastProgressMessage = "";
        lastProgressAt = 0;
        lastClickAt = 0;
        eventTickPending = false;
        session = s;
        control.log("INFO", "已开始：票档序号 " + cfg.appPriceIndex + "，共 " + cfg.count + " 张，"
                + (cfg.autoSubmit ? "自动提交订单" : "提交前由你确认"));
        control.progress(Outcome.RUNNING, "正在等待大麦演出详情页", 0, null);
        main.removeCallbacks(tick);
        main.removeCallbacks(eventTick);
        scheduleTick(20L);
        return s;
    }

    public void scheduleTick(long delayMs) {
        main.removeCallbacks(tick);
        main.postDelayed(tick, Math.max(0L, delayMs));
    }

    public void onAccessibilityEvent() {
        Session s = session;
        if (s != null && s.active && !eventTickPending) {
            // Coalesce event bursts into one fast decision; fallback polling covers silent pages.
            eventTickPending = true;
            main.postDelayed(eventTick, EVENT_COALESCE_MS);
        }
    }

    /** Must be called from the service worker thread: waits until terminal or cancellation. */
    public Outcome await(Session s, TaskControl control) throws InterruptedException {
        while (!s.done.await(150, TimeUnit.MILLISECONDS)) {
            if (control.isCancelled()) {
                cancelSession(s);
                return Outcome.stopped("任务已停止；已发出的订单请求请在官方订单页确认", "");
            }
        }
        return s.outcome == null ? Outcome.action("自动流程意外结束，请核对大麦页面", "") : s.outcome;
    }

    public void cancelSession(Session s) {
        if (s == null) return;
        boolean wasActive = s.active;
        s.active = false;
        if (session == s) {
            session = null;
            clearScheduledWork();
        }
        if (wasActive && s.outcome == null) {
            s.outcome = Outcome.stopped("任务已停止；若已点击提交，请在大麦官方订单页核对", "");
            s.done.countDown();
        }
    }

    public void cancelCurrent() {
        Session s = session;
        if (s != null) cancelSession(s);
    }

    private void clearScheduledWork() {
        main.removeCallbacks(tick);
        main.removeCallbacks(eventTick);
        eventTickPending = false;
    }

    private void finishSession(Session s, Outcome outcome) {
        if (!s.active) return;
        s.active = false;
        s.outcome = outcome;
        if (session == s) {
            session = null;
            clearScheduledWork();
        }
        s.control.finish(outcome);
        s.done.countDown();
    }

    /** Returns the fallback delay in ms; 0 means terminal or already scheduled by this method. */
    private long handle(Session s, DamaiAccessibilityService svc, DamaiFlowEngine.Decision d) {
        if (d == null) return ACTIVE_FALLBACK_MS;
        switch (d.type) {
            case CLICK: {
                if (!d.message.isEmpty()) emitProgress(s, d.message);
                long now = SystemClock.elapsedRealtime();
                long gap = now - lastClickAt;
                if (gap < MIN_CLICK_GAP_MS) {
                    scheduleTick(MIN_CLICK_GAP_MS - gap + 4L);
                    return 0L;
                }
                lastClickAt = now;
                boolean ok = d.node != null && svc.tapNode(d.node);
                s.engine.onTapResult(ok);
                if (!ok) s.control.log("WARN", "点击未送达，将在下一次检查时重试");
                // The UI-change event normally pulls the next tick in ~12 ms; this is a safety fallback.
                return ok ? CLICK_FALLBACK_MS : ACTIVE_FALLBACK_MS;
            }
            case PROGRESS:
                emitProgress(s, d.message);
                return 35L;
            case WAIT:
                if (!d.message.isEmpty()) emitWait(s, d.message);
                if (d.message.contains("详情页") || d.message.contains("未检测到") || d.message.contains("窗口")) {
                    return IDLE_PAGE_FALLBACK_MS;
                }
                return ACTIVE_FALLBACK_MS;
            case SUCCEEDED:
                // Accessibility confirms that the single submit tap was accepted, not that the server
                // created an order. Never overstate this as a confirmed order.
                finishSession(s, new Outcome(Outcome.SUBMITTED, d.message, DamaiClient.ORDERS_URL));
                return 0L;
            case ACTION_REQUIRED: {
                String url = d.message.contains("订单") || d.message.contains("支付") || d.message.contains("提交")
                        ? DamaiClient.ORDERS_URL : "";
                finishSession(s, Outcome.action(d.message, url));
                return 0L;
            }
            default:
                return ACTIVE_FALLBACK_MS;
        }
    }

    private void emitWait(Session s, String message) {
        long now = SystemClock.elapsedRealtime();
        if (message.equals(lastWaitMessage) && now - lastWaitAt < 2500L) return;
        lastWaitMessage = message;
        lastWaitAt = now;
        s.control.progress(Outcome.RUNNING, message, 0, null);
        s.control.log("INFO", message);
    }

    private void emitProgress(Session s, String message) {
        long now = SystemClock.elapsedRealtime();
        if (message.equals(lastProgressMessage) && now - lastProgressAt < 500L) return;
        lastProgressMessage = message;
        lastProgressAt = now;
        s.control.progress(Outcome.RUNNING, message, 0, null);
        s.control.log("INFO", message);
    }

    /** Opens Damai's existing task if present (resumes the current page) or launches it. */
    public static boolean launchDamai(Context context) {
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage("cn.damai");
            if (intent == null) return false;
            // Keep the user's already-open detail page: do NOT reset the task to the launcher activity.
            intent.removeFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
