package com.helmd.oneticket.automation;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.provider.Settings;

import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.SubmissionGuard;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskControl;
import com.helmd.oneticket.core.TicketException;
import com.helmd.oneticket.net.DamaiClient;

import java.util.List;

/** The task worker owns every decision. Service callbacks only wake it up. */
public final class AppAutomationCoordinator {
    private static final AppAutomationCoordinator INSTANCE = new AppAutomationCoordinator();
    public static AppAutomationCoordinator get() { return INSTANCE; }
    private volatile Session current;
    private volatile DamaiAccessibilityService service;
    private AppAutomationCoordinator() {}

    static final class Session {
        final TaskControl control;
        final DamaiAccessibilityService owner;
        volatile boolean stopped;
        private boolean dirty;
        Session(TaskControl control, DamaiAccessibilityService owner) {
            this.control = control;
            this.owner = owner;
        }
        boolean live(DamaiAccessibilityService svc) {
            return !stopped && svc != null && owner == svc && get().service == svc && get().current == this
                    && !control.isCancelled() && !control.isFinished();
        }
        synchronized void wake() { dirty = true; notifyAll(); }
        synchronized void pause(long timeout) throws InterruptedException {
            if (!dirty && !stopped) wait(timeout);
            dirty = false;
        }
    }

    public boolean isServiceConnected() { return service != null; }
    synchronized void attachService(DamaiAccessibilityService svc) {
        if (service != svc) cancelCurrent();
        service = svc;
    }
    synchronized void detachService(DamaiAccessibilityService svc) {
        if (service == svc) {
            service = null;
            cancelCurrent();
        }
    }
    public void cancelCurrent() {
        Session s = current;
        if (s != null) {
            s.stopped = true;
            s.wake();
        }
    }
    void onAccessibilityEvent() {
        Session s = current;
        if (s != null) s.wake();
    }

    static boolean samePage(List<UiNode> a, List<UiNode> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).sameAs(b.get(i))) return false;
        return true;
    }

    static UiNode clickable(List<UiNode> nodes, DamaiFlowEngine.Decision decision) {
        UiNode n = decision.node;
        if (n.clickable) return n;
        if (decision.step == DamaiFlowEngine.Step.SUBMIT) return null;
        // Only the named purchase controls may delegate their label to a clickable parent.
        for (UiNode parent : nodes) {
            if (!parent.enabled || !parent.clickable || !PageChoices.below(n, parent)) continue;
            if (decision.step == DamaiFlowEngine.Step.ENTRY && parent.idEndsWith(PageChoices.ENTRY)) return parent;
            if (decision.step == DamaiFlowEngine.Step.CONFIRM && parent.idEndsWith("btn_buy_view")) return parent;
        }
        return null;
    }

    public Outcome run(TaskConfig task, TaskControl control, SubmissionGuard guard)
            throws InterruptedException, TicketException {
        if (guard.pending("damai_app") != null)
            return Outcome.action("上次提交待核对，请先检查官方订单", DamaiClient.ORDERS_URL);
        final Session s;
        synchronized (this) {
            if (current != null) return Outcome.action("已有任务正在执行", "");
            if (service == null) return Outcome.action("无障碍服务未连接，请重新启用后再开始", "");
            current = s = new Session(control, service);
        }
        long started = SystemClock.elapsedRealtime();
        DamaiFlowEngine engine = new DamaiFlowEngine(DamaiFlowEngine.Config.from(task), started);
        int samples = 0, actions = 0;
        long scanMs = 0, maxScanMs = 0;
        String previous = "";
        boolean reserved = false;
        try {
            while (s.live(s.owner)) {
                long tick = SystemClock.elapsedRealtime();
                List<UiNode> page = s.owner.captureNodes();
                long now = SystemClock.elapsedRealtime();
                scanMs += now - tick;
                maxScanMs = Math.max(maxScanMs, now - tick);
                samples++;
                DamaiFlowEngine.Decision d = engine.evaluate(page, now);
                if (d.terminal()) {
                    if (d.ready) return new Outcome(Outcome.READY, d.message, "");
                    if (d.type == DamaiFlowEngine.DecisionType.SUCCEEDED)
                        return new Outcome(Outcome.SUBMITTED, d.message, DamaiClient.ORDERS_URL);
                    return Outcome.action(d.message, reserved ? DamaiClient.ORDERS_URL : "");
                }
                if (d.type == DamaiFlowEngine.DecisionType.CLICK) {
                    UiNode target = clickable(page, d);
                    if (target == null) {
                        engine.onTapResult(d.sequence, false);
                        continue;
                    }
                    if (d.step == DamaiFlowEngine.Step.SUBMIT) {
                        guard.reserve("damai_app");
                        reserved = true;
                    }
                    boolean ok = s.live(s.owner) && samePage(page, s.owner.captureNodes())
                            && SystemClock.elapsedRealtime() - tick < 1200L && s.owner.clickVerified(target, s);
                    engine.onTapResult(d.sequence, ok);
                    if (!ok) continue;
                    actions++;
                    control.log("INFO", "已派发操作，等待页面确认 · " + d.step);
                }
                if (!previous.equals(d.message)) {
                    previous = d.message;
                    control.progress(Outcome.RUNNING, previous, actions, null);
                }
                s.pause(page.isEmpty() ? 300 : 180);
                long remaining = 50L - (SystemClock.elapsedRealtime() - tick);
                if (remaining > 0) Thread.sleep(remaining);
            }
            if (control.isCancelled()) throw new InterruptedException();
            return Outcome.action("无障碍服务中断，请本人核对当前页面", reserved ? DamaiClient.ORDERS_URL : "");
        } catch (RuntimeException e) {
            return Outcome.action("页面已变化，已停止操作，请本人核对", reserved ? DamaiClient.ORDERS_URL : "");
        } finally {
            synchronized (this) { if (current == s) current = null; }
            control.log("INFO", "采集 " + samples + " 次，平均 " + scanMs / Math.max(1, samples)
                    + " ms，最长 " + maxScanMs + " ms，派发 " + actions + " 次");
        }
    }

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

    public static boolean launchDamai(Context context) {
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage("cn.damai");
            if (intent == null) return false;
            // Keep the user's already-open detail page: do NOT reset the task to the launcher activity.
            intent.setFlags(intent.getFlags() & ~Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
