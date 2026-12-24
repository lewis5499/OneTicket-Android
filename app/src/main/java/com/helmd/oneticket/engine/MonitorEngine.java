package com.helmd.oneticket.engine;

import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.JsonExt;
import com.helmd.oneticket.core.MonitorRules;
import com.helmd.oneticket.core.MonitorRules.StockState;
import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskContext;
import com.helmd.oneticket.core.TicketException;
import com.helmd.oneticket.net.BilibiliClient;
import com.helmd.oneticket.net.DamaiClient;
import com.helmd.oneticket.net.MonitorPlatformsClient;

import org.json.JSONArray;
import org.json.JSONObject;

/** Five-platform stock monitor: read-only official APIs, exponential back-off, bounded failures. */
public final class MonitorEngine {
    private MonitorEngine() {}

    public static Outcome run(TaskContext ctx, TaskConfig cfg, String credential) throws Exception {
        long intervalMs = Math.max(5, cfg.monitorIntervalSec) * 1000L;
        int attempt = 0;
        int errors = 0;
        while (true) {
            if (ctx.isCancelled()) throw new InterruptedException("cancelled");
            if (cfg.monitorEndAt > 0 && ClockSync.nowMs() >= cfg.monitorEndAt) {
                return complete(ctx, "监控已到结束时间，未发现可购余票", attempt);
            }
            attempt++;
            StockState state;
            try {
                state = query(cfg, credential);
                errors = 0;
                if (state == StockState.AVAILABLE) {
                    String url = projectUrl(cfg.platform, cfg.projectId);
                    Outcome o = new Outcome(Outcome.FOUND, "发现可购票档，监控已结束，请前往官方页面确认", url);
                    ctx.progress(Outcome.FOUND, o.message, attempt, url);
                    ctx.log("INFO", "发现可购票档，监控结束");
                    return o;
                }
                String msg = state == StockState.UNAVAILABLE ? "暂无可购余票，继续监控" : "票档状态未知，等待下一次查询";
                ctx.progress(Outcome.RUNNING, "第 " + attempt + " 次查询：" + msg, attempt, null);
                ctx.log("INFO", "第 " + attempt + " 次查询：" + msg);
            } catch (TicketException e) {
                if (!MonitorRules.canRetry(e.kind)) throw e;
                errors++;
                String msg = "查询失败（连续 " + errors + "/5）：" + e.getMessage();
                ctx.progress(Outcome.RUNNING, msg, attempt, null);
                ctx.log("WARN", msg);
                if (errors >= 5) {
                    throw new TicketException(e.kind, "连续 5 次查询失败，监控已停止；请检查网络、Cookie / Token 和官方页面是否需要验证", e);
                }
            }
            if (cfg.monitorMaxAttempts > 0 && attempt >= cfg.monitorMaxAttempts) {
                return complete(ctx, "监控已结束，未发现可购余票（共查询 " + attempt + " 次）", attempt);
            }
            long delay = intervalMs;
            if (errors > 0) {
                int shift = Math.min(errors, 10);
                delay = Math.min(300_000L, intervalMs * (1L << shift));
                delay = Math.max(intervalMs, delay);
            }
            if (cfg.monitorEndAt > 0) {
                long remaining = cfg.monitorEndAt - ClockSync.nowMs();
                if (remaining <= 0) continue;
                delay = Math.min(delay, remaining);
            }
            ctx.sleep(delay);
        }
    }

    private static Outcome complete(TaskContext ctx, String message, int attempt) {
        Outcome o = new Outcome(Outcome.COMPLETED, message, null);
        ctx.progress(Outcome.COMPLETED, message, attempt, null);
        return o;
    }

    public static StockState query(TaskConfig cfg, String credential) throws TicketException {
        String p = cfg.platform;
        String projectId = cfg.projectId;
        String screenId = cfg.screenId;
        String skuId = cfg.skuId;
        if ("dm".equals(p)) {
            DamaiClient client = new DamaiClient(credential);
            JSONObject raw = client.getTicketsRaw(projectId, screenId);
            return MonitorRules.damaiAvailability(raw, skuId);
        }
        if ("bilibili".equals(p)) {
            BilibiliClient client = new BilibiliClient(credential);
            JSONObject raw;
            if (cfg.date == null || cfg.date.trim().isEmpty()) raw = client.getProject(Long.parseLong(projectId));
            else raw = client.getScreens(Long.parseLong(projectId), cfg.date.trim());
            // ClockSync.nowMs() already includes the server offset; offset argument is therefore 0.
            return MonitorRules.biliAvailability(raw, screenId, skuId, ClockSync.nowMs(), 0L);
        }
        if ("maoyan".equals(p)) {
            JSONObject raw = MonitorPlatformsClient.maoyanTickets(projectId, screenId, credential);
            JSONArray tickets = raw.optJSONArray("ticketsVO");
            if (tickets == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的票档数据无效");
            for (int i = 0; i < tickets.length(); i++) {
                JSONObject t = tickets.optJSONObject(i);
                if (t != null && JsonExt.str(t, "ticketId").equals(skuId)) return MonitorRules.maoyanState(t);
            }
            return StockState.UNKNOWN;
        }
        if ("fenwandao".equals(p)) {
            Long countdown = MonitorPlatformsClient.fenwandaoCountdown(projectId, credential);
            if (countdown != null && countdown > 0) return StockState.UNAVAILABLE;
            JSONObject raw = MonitorPlatformsClient.fenwandaoPerforms(projectId, credential);
            return MonitorRules.fenwandaoAvailability(raw, screenId, skuId, countdown);
        }
        if ("piaoxingqiu".equals(p)) {
            JSONObject sessions = MonitorPlatformsClient.pxqSessions(projectId, credential);
            JSONObject dyn = sessions.optJSONObject("dynamic");
            JSONArray sessionVOs = dyn == null ? null : dyn.optJSONArray("sessionVOs");
            if (sessionVOs == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的场次数据无效");
            JSONObject session = null;
            for (int i = 0; i < sessionVOs.length(); i++) {
                JSONObject s = sessionVOs.optJSONObject(i);
                if (s != null && JsonExt.str(s, "bizShowSessionId").equals(screenId)) { session = s; break; }
            }
            if (session == null) return StockState.UNKNOWN;
            Long cd = JsonExt.numOrNull(session, "sessionSaleTimeCountdown");
            if (cd != null && cd > 0) return StockState.UNAVAILABLE;
            JSONObject inventory = MonitorPlatformsClient.pxqInventory(projectId, screenId, credential);
            return MonitorRules.pxqAvailability(inventory, session, skuId);
        }
        throw new TicketException(TicketException.Kind.VALIDATION, "不支持的监控平台");
    }

    public static String projectUrl(String platform, String projectId) {
        if ("dm".equals(platform)) return "https://m.damai.cn/damai/detail/item.html?itemId=" + projectId;
        if ("bilibili".equals(platform)) return "https://show.bilibili.com/platform/detail.html?id=" + projectId;
        if ("maoyan".equals(platform)) return "https://show.maoyan.com/qqw/#/detail/" + projectId;
        if ("fenwandao".equals(platform)) return "https://m.livelab.com.cn/";
        if ("piaoxingqiu".equals(platform)) return "https://m.piaoxingqiu.com/content/" + projectId;
        return "";
    }
}
