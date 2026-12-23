package com.helmd.oneticket.engine;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.helmd.oneticket.automation.AppAutomationCoordinator;
import com.helmd.oneticket.automation.DamaiAccessibilityService;
import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.HttpClient;
import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.SubmissionGuard;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskControl;
import com.helmd.oneticket.core.TaskValidator;
import com.helmd.oneticket.core.TicketException;
import com.helmd.oneticket.net.BilibiliClient;
import com.helmd.oneticket.net.DamaiClient;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Orchestrates validation, clock sync, high-priority scheduled start, pre-strike re-sync,
 * network/app pre-warm and engine dispatch. T-30s: fast re-sync; T-5s: pre-warm; T0: fire.
 */
public final class TaskRunner {
    public static final long PREWARM_LEAD_MS = 5000L;
    public static final long RESYNC_LEAD_MS = 30_000L;

    private TaskRunner() {}

    public static void run(Context context, TaskConfig cfg, String credential, TaskControl control, File guardDir) {
        boolean appPrewarmed = false;
        try {
            if (control.isCancelled()) throw new InterruptedException("cancelled");
            control.log("SYSTEM", "任务启动：" + cfg.channelName());
            String invalid = TaskValidator.validate(cfg, credential);
            if (invalid != null) {
                control.finish(Outcome.failed("配置校验失败：" + invalid, ""));
                return;
            }

            // Time calibration. Normally full 3-sample sync; near T0 use a bounded fast sync so the
            // calibration itself can never eat the pre-warm/fire window.
            long remaining = cfg.startAt > 0 ? cfg.startAt - ClockSync.nowMs() : Long.MAX_VALUE;
            if (cfg.startAt <= 0 || remaining > 10_000L) {
                control.progress(Outcome.WAITING, "正在校准时间", 0, null);
                try {
                    ClockSync.Sample sample = ClockSync.sync();
                    control.log("INFO", "时间校准完成：偏差 " + sample.offsetMs + " 毫秒，网络延迟 " + sample.rttMs + " 毫秒（" + sample.source + "）");
                } catch (TicketException e) {
                    control.log("WARN", "时间校准失败，继续使用上次的偏差 " + ClockSync.offsetMs() + " 毫秒");
                }
            } else if (remaining > 2200L) {
                control.progress(Outcome.WAITING, "即将开售，快速校准时间", 0, null);
                try {
                    ClockSync.Sample sample = ClockSync.syncFast();
                    control.log("INFO", "快速校准完成：偏差 " + sample.offsetMs + " 毫秒，网络延迟 " + sample.rttMs + " 毫秒");
                } catch (TicketException e) {
                    control.log("WARN", "快速校准失败，继续使用上次的偏差 " + ClockSync.offsetMs() + " 毫秒");
                }
            } else {
                control.log("WARN", "距离开始不到 2 秒，跳过校时直接开抢");
            }
            if (control.isCancelled()) throw new InterruptedException("cancelled");

            if (cfg.startAt > 0 && ClockSync.nowMs() < cfg.startAt) {
                long target = cfg.startAt;
                control.log("INFO", "已设定开售时间：" + formatBeijing(target));
                long now = ClockSync.nowMs();
                long resyncAt = target - RESYNC_LEAD_MS;
                if (now < resyncAt) {
                    waitPhase(resyncAt, target, control);
                    if (!control.isCancelled() && ClockSync.nowMs() < target - 8000L) {
                        control.log("INFO", "开售前 30 秒：重新校准时间");
                        try {
                            ClockSync.Sample s = ClockSync.syncFast();
                            control.log("INFO", "重新校准完成：偏差 " + s.offsetMs + " 毫秒，网络延迟 " + s.rttMs + " 毫秒");
                        } catch (TicketException e) {
                            control.log("WARN", "重新校准失败，继续使用上次的偏差 " + ClockSync.offsetMs() + " 毫秒");
                        }
                    }
                }
                if (control.isCancelled()) throw new InterruptedException("cancelled");
                long prewarmAt = target - PREWARM_LEAD_MS;
                if (ClockSync.nowMs() < prewarmAt) waitPhase(prewarmAt, target, control);
                if (!control.isCancelled() && ClockSync.nowMs() < target - 120L) {
                    control.log("SYSTEM", "开售前 5 秒：" + prewarmPlan(cfg));
                    appPrewarmed = performPrewarm(context, cfg, credential, control);
                }
                waitPhase(target, target, control);
                if (!control.isCancelled()) control.log("SYSTEM", "已到开售时间，开始抢票");
            }
            if (control.isCancelled()) throw new InterruptedException("cancelled");
            control.progress(Outcome.RUNNING, "开始抢票：" + cfg.channelName(), 0, null);

            Outcome outcome;
            if ("damai_app".equals(cfg.platform)) {
                AppAutomationCoordinator.Session session = AppAutomationCoordinator.get().begin(cfg, control);
                final boolean alreadyPrewarmed = appPrewarmed;
                if (alreadyPrewarmed) {
                    control.log("INFO", "继续使用刚才切到前台的大麦页面");
                } else if (DamaiAccessibilityService.isRecentlyActive(10 * 60_000L)) {
                    // Real Damai's launcher target is a splash activity that routes to the home feed and
                    // finishes the detail page. If Damai was just in use, keep its task intact and let the
                    // user switch back manually; the engine keeps watching for it.
                    control.log("INFO", "大麦刚才已打开，为避免重置页面，这次不会自动切换；请手动切回大麦详情页，工具会自动继续");
                } else {
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (AppAutomationCoordinator.get().isServiceConnected()) {
                            if (!AppAutomationCoordinator.launchDamai(context)) {
                                control.log("WARN", "没有找到大麦 App，请安装后打开演出详情页");
                            }
                        }
                    });
                }
                outcome = AppAutomationCoordinator.get().await(session, control);
                if (!control.isFinished()) control.finish(outcome);
            } else if ("bilibili".equals(cfg.platform) && "purchase".equals(cfg.mode)) {
                BilibiliClient client = new BilibiliClient(credential);
                SubmissionGuard guard = new SubmissionGuard(new File(guardDir, "bilibili"));
                outcome = BilibiliBuyEngine.run(control, cfg, client, guard);
                if (!control.isFinished()) control.finish(outcome);
            } else {
                outcome = MonitorEngine.run(control, cfg, credential);
                if (!control.isFinished()) control.finish(outcome);
            }
        } catch (InterruptedException e) {
            if (!control.isFinished()) {
                String url = "damai_app".equals(cfg.platform) ? DamaiClient.ORDERS_URL
                        : ("bilibili".equals(cfg.platform) ? BilibiliClient.ORDERS_URL : "");
                control.finish(Outcome.stopped("任务已停止。如已提交订单，请到官方订单页确认。", url));
            }
        } catch (TicketException e) {
            if (!control.isFinished()) {
                boolean action = e.kind == TicketException.Kind.AUTH || e.kind == TicketException.Kind.RISK
                        || e.kind == TicketException.Kind.UNKNOWN || e.kind == TicketException.Kind.TERMINAL;
                String status = action ? Outcome.ACTION_REQUIRED : Outcome.FAILED;
                String url = "";
                if ("bilibili".equals(cfg.platform)) url = BilibiliClient.ORDERS_URL;
                else if ("damai_app".equals(cfg.platform)) url = DamaiClient.ORDERS_URL;
                control.log(action ? "WARN" : "ERROR", e.getMessage());
                control.finish(new Outcome(status, e.getMessage(), url));
            }
        } catch (Exception e) {
            if (!control.isFinished()) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                control.log("ERROR", "任务出错：" + msg);
                control.finish(Outcome.failed("任务出错：" + msg, ""));
            }
        }
    }

    /** Sleeps until untilEpoch while reporting the remaining time to the target on-sale instant. */
    private static void waitPhase(long untilEpoch, long targetEpoch, TaskControl control) throws InterruptedException {
        long lastEmit = -1;
        while (!control.isCancelled()) {
            long now = ClockSync.nowMs();
            long remaining = untilEpoch - now;
            if (remaining <= 0) return;
            long targetRemaining = targetEpoch - now;
            boolean emitDue = lastEmit < 0 || (targetRemaining > 60_000L ? now - lastEmit >= 30_000L : now - lastEmit >= 1000L);
            if (emitDue) {
                lastEmit = now;
                control.progress(Outcome.WAITING, "等待开售，还剩 " + formatRemaining(Math.max(0L, targetRemaining)), 0, null);
            }
            if (remaining > 1200L) {
                long slice;
                if (targetRemaining > 90_000L) slice = Math.min(30_000L, remaining - 300L);
                else slice = Math.min(500L, remaining - 150L);
                if (slice > 20L) control.sleep(slice);
                else ClockSync.awaitTarget(untilEpoch, now, 0L);
            } else {
                ClockSync.awaitTarget(untilEpoch, now, 0L);
            }
        }
    }

    private static String prewarmPlan(TaskConfig cfg) {
        if ("damai_app".equals(cfg.platform)) return "尽量保留大麦当前页面；需要时请手动切回详情页";
        if ("bilibili".equals(cfg.platform)) return "提前连接哔哩哔哩购票接口";
        if ("dm".equals(cfg.platform)) return "提前连接大麦网页版";
        return "无需预热网络";
    }

    private static boolean performPrewarm(Context context, TaskConfig cfg, String credential, TaskControl control) {
        long remaining = cfg.startAt - ClockSync.nowMs();
        if ("damai_app".equals(cfg.platform)) {
            if (DamaiAccessibilityService.isRecentlyActive(10 * 60_000L)) {
                control.log("INFO", "大麦刚才已打开，为避免重置页面，这次不会自动切换；开售前请保持大麦详情页在前台");
                return false;
            }
            final boolean[] ok = {false};
            final CountDownLatch latch = new CountDownLatch(1);
            new Handler(Looper.getMainLooper()).post(() -> {
                ok[0] = AppAutomationCoordinator.launchDamai(context);
                latch.countDown();
            });
            try { latch.await(700L, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (ok[0]) {
                control.log("INFO", "已尝试把大麦 App 切到前台，请确认停在演出详情页并保持屏幕亮起");
            } else {
                control.log("WARN", "没能自动切到大麦，请在开售前手动把演出详情页切到前台");
            }
            return ok[0];
        }
        if ("bilibili".equals(cfg.platform) && "purchase".equals(cfg.mode)) {
            if (remaining < 1200L) {
                control.log("INFO", "距离开始不到 2 秒，跳过网络预热直接开抢");
                return false;
            }
            try {
                Map<String, String> h = new LinkedHashMap<>();
                h.put("Cookie", credential == null ? "" : credential.trim());
                h.put("Origin", BilibiliClient.SHOW);
                h.put("Referer", BilibiliClient.SHOW + "/");
                String id = cfg.projectId;
                String url = BilibiliClient.SHOW + "/api/ticket/project/getV2?version=134&id=" + HttpClient.enc(id) + "&project_id=" + HttpClient.enc(id);
                boolean ok = HttpClient.warm(url, h);
                control.log(ok ? "INFO" : "WARN", ok ? "已提前连上哔哩哔哩购票接口" : "提前连接没有成功，到点后会正常连接");
                return ok;
            } catch (Exception e) {
                control.log("WARN", "提前连接出错，到点后会正常连接");
                return false;
            }
        }
        if ("dm".equals(cfg.platform)) {
            try {
                boolean ok = HttpClient.warm(DamaiClient.ORIGIN + "/", null);
                control.log(ok ? "INFO" : "WARN", ok ? "已提前连上大麦网页版" : "提前连接没有成功，到点后会正常连接");
                return ok;
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    private static String formatBeijing(long epochMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date(epochMs)) + "（北京时间）";
    }

    private static String formatRemaining(long ms) {
        if (ms < 60_000L) return String.format(Locale.US, "%.1f 秒", ms / 1000.0);
        long sec = ms / 1000L;
        long h = sec / 3600L, m = (sec % 3600L) / 60L, s = sec % 60L;
        return (h > 0 ? h + " 小时 " : "") + m + " 分 " + s + " 秒";
    }
}
