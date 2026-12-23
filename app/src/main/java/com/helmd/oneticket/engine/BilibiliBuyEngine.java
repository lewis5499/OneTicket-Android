package com.helmd.oneticket.engine;

import android.os.Process;

import com.helmd.oneticket.core.BilibiliRules;
import com.helmd.oneticket.core.JsonExt;
import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.SubmissionGuard;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskContext;
import com.helmd.oneticket.core.TicketException;
import com.helmd.oneticket.net.BilibiliClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Safe port of tickets-master bilibili.rs. Definite stock rejections retry with a fresh order
 * token; any ambiguous submit response (timeout, 5xx, redirect, conflicting fields) keeps the
 * fsynced submission marker and stops for manual order review. It never blindly re-submits.
 */
public final class BilibiliBuyEngine {
    public static final String CHECK_ORDER = "订单结果未确认，请先在会员购官方订单页核对，再手动确认已核对";
    private BilibiliBuyEngine() {}

    public static Outcome run(TaskContext ctx, TaskConfig cfg, BilibiliClient client, SubmissionGuard guard) throws Exception {
        JSONArray buyers = JsonExt.parseArray(cfg.buyers);
        long projectId = BilibiliClient.parseId(cfg.projectId);
        String page = BilibiliClient.MALL + "/neul-next/ticket-renovation/detail.html?id=" + projectId;

        SubmissionGuard.Pending pending = guard.pending("bilibili");
        if (pending != null) {
            return Outcome.action("上次订单提交结果尚未确认，请先到会员购官方订单页核对并清除待核对标记", BilibiliClient.ORDERS_URL);
        }

        // Aggressive-but-safe latency cut: validate current availability/price/limit in parallel
        // with requesting the order-preparation token. The create POST is only reachable after
        // BOTH finish successfully, so stale price/status can never be submitted. Typical T0
        // path drops from validate -> prepare -> create (3 serial RTTs) to max(validate, prepare) -> create.
        ctx.progress(Outcome.RUNNING, "正在核对票档并准备订单", 0, null);
        ExecutorService aux = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "oneticket-bili-validation");
            t.setPriority(Thread.MAX_PRIORITY);
            return t;
        });
        final long pid = projectId;
        Future<Outcome> validationFuture = aux.submit(() -> {
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO); } catch (Throwable ignored) {}
            return preflightOutcome(cfg, client, page, pid);
        });
        JSONObject prefetchedPrepare = null;
        TicketException prefetchedPrepareError = null;
        try {
            prefetchedPrepare = client.prepare(cfg, buyers);
        } catch (TicketException e) {
            prefetchedPrepareError = e;
        }
        Outcome validationOutcome;
        try {
            validationOutcome = validationFuture.get();
        } catch (InterruptedException e) {
            aux.shutdownNow();
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof TicketException) throw (TicketException) cause;
            throw new TicketException(TicketException.Kind.TRANSIENT, "复核可售状态失败：" + (cause == null ? "未知错误" : cause.getMessage()));
        } finally {
            aux.shutdownNow();
        }
        if (validationOutcome != null) {
            ctx.log("INFO", "核对未通过：" + validationOutcome.message);
            return validationOutcome;
        }
        if (prefetchedPrepareError != null && (prefetchedPrepareError.kind == TicketException.Kind.AUTH
                || prefetchedPrepareError.kind == TicketException.Kind.RISK)) {
            return Outcome.action(prefetchedPrepareError.getMessage(), page);
        }
        ctx.log("INFO", "核对通过，开始提交订单");

        JSONObject prepared = null;
        String lastError = "";
        boolean prefetchConsumed = false;
        boolean prefetchErrorConsumed = false;
        for (int attempt = 1; attempt <= cfg.maxAttempts; attempt++) {
            if (ctx.isCancelled()) throw new InterruptedException("cancelled");
            if (prepared == null || prepared.optString("token", "").isEmpty()) {
                ctx.progress(Outcome.RUNNING, "正在准备订单", attempt, null);
                JSONObject response = null;
                try {
                    if (attempt == 1 && !prefetchErrorConsumed && prefetchedPrepareError != null) {
                        // Do not repeat an order-prepare request that already failed at the same instant.
                        prefetchErrorConsumed = true;
                        lastError = prefetchedPrepareError.getMessage();
                    } else if (attempt == 1 && !prefetchConsumed && prefetchedPrepare != null) {
                        response = prefetchedPrepare;
                        prefetchConsumed = true;
                    } else {
                        response = client.prepare(cfg, buyers);
                    }
                } catch (TicketException e) {
                    lastError = e.getMessage();
                    if (e.kind == TicketException.Kind.AUTH || e.kind == TicketException.Kind.RISK) {
                        return Outcome.action(lastError, page);
                    }
                    response = null;
                }
                if (response != null) {
                    int code = BilibiliRules.code(response);
                    boolean successNotFalse = !response.has("success") || response.optBoolean("success", true);
                    JSONObject data = response.optJSONObject("data");
                    if (code == 0 && successNotFalse && !BilibiliRules.requiresReview(response)
                            && data != null && !data.optString("token", "").isEmpty()) {
                        prepared = data;
                        lastError = "";
                    } else {
                        lastError = BilibiliRules.message(response);
                        if (BilibiliRules.isTerminal(code) || BilibiliRules.requiresReview(response)
                                || code == -101 || code == 100044 || code == -352) {
                            return Outcome.action(lastError, page);
                        }
                    }
                }
            }

            if (prepared != null) {
                if (!cfg.autoSubmit) {
                    return Outcome.action("已确认当前票档可售并成功准备订单凭证，但“自动提交订单”已关闭，因此没有提交订单。如需接口抢票请开启自动提交；或改用大麦 App 抢票。", page);
                }
                int attemptNo = attempt;
                ctx.progress(Outcome.RUNNING, "正在提交订单", attempt, null);
                String marker;
                try {
                    marker = guard.reserve("bilibili");
                } catch (TicketException e) {
                    if (e.kind == TicketException.Kind.TERMINAL) return Outcome.action(e.getMessage(), BilibiliClient.ORDERS_URL);
                    throw e;
                }
                JSONObject response;
                try {
                    response = client.createOrder(cfg, prepared, buyers);
                } catch (TicketException e) {
                    // Ambiguous: the request may have reached Bilibili. Keep the fsynced marker.
                    return Outcome.action(CHECK_ORDER, BilibiliClient.ORDERS_URL);
                }

                String messageText = JsonExt.firstNonEmpty(response.optString("msg", ""), response.optString("message", ""));
                if (messageText.contains("defaultBBR")) {
                    return Outcome.action(CHECK_ORDER, BilibiliClient.ORDERS_URL);
                }
                String created = BilibiliRules.createdOrder(response);
                if (created != null) {
                    if (!guard.confirm("bilibili", marker)) {
                        ctx.log("WARN", "订单已创建，但本地待核对标记清除失败，请手动确认已核对");
                    }
                    try {
                        JSONObject pay = client.getPayParam(created);
                        if (pay == null || BilibiliRules.code(pay) != 0) ctx.log("WARN", "订单已创建，但支付参数暂不可用，请到官方订单详情确认");
                    } catch (Exception e) {
                        ctx.log("WARN", "订单已创建，但支付信息查询失败，请到官方订单详情确认");
                    }
                    String url = orderDetailUrl(created);
                    ctx.progress(Outcome.SUCCEEDED, "订单已创建，请前往会员购完成支付", attemptNo, url);
                    return new Outcome(Outcome.SUCCEEDED, "订单已创建，请前往会员购完成支付", url);
                }

                boolean successNotFalse = response.has("success") && response.optBoolean("success", true);
                if (successNotFalse) {
                    return Outcome.action(CHECK_ORDER, BilibiliClient.ORDERS_URL);
                }
                Integer orderCode = BilibiliRules.orderCode(response);
                JSONObject data = response.optJSONObject("data");
                boolean hasOrderField = data != null && ((data.has("orderId") && !data.isNull("orderId"))
                        || (data.has("order_id") && !data.isNull("order_id")));
                if (hasOrderField) {
                    String oid = BilibiliRules.orderId(response);
                    if (orderCode != null && orderCode == 100048 && oid != null) {
                        // Existing unpaid order: leave marker in place so the user acknowledges after checking.
                        return Outcome.action("已有未支付订单，请前往订单详情核对并处理，再手动确认已核对", orderDetailUrl(oid));
                    }
                    return Outcome.action(CHECK_ORDER, BilibiliClient.ORDERS_URL);
                }
                int code = orderCode == null ? -1 : orderCode;
                if (code == 100009 && !BilibiliRules.requiresReview(response)) {
                    guard.confirm("bilibili", marker);
                    lastError = "库存不足";
                    prepared = null; // refresh token and ptoken before the next attempt
                    ctx.log("INFO", "第 " + attempt + " 次提交返回库存不足（明确未建单），已清理标记并刷新订单凭证");
                } else if (BilibiliRules.isTerminal(code)) {
                    boolean orderCheck = code == 100003 || code == 100048 || code == 100079;
                    if (!orderCheck) guard.confirm("bilibili", marker);
                    return Outcome.action(BilibiliRules.message(response), orderCheck ? BilibiliClient.ORDERS_URL : page);
                } else {
                    // Conflicting/unknown payload: never retry automatically.
                    return Outcome.action(CHECK_ORDER, BilibiliClient.ORDERS_URL);
                }
            }

            if (attempt < cfg.maxAttempts) {
                ctx.progress(Outcome.RUNNING, lastError.isEmpty() ? "等待下一次尝试" : lastError + "；等待下一次尝试", attempt, null);
                ctx.log("INFO", lastError + "；等待 " + cfg.intervalMs + " ms 后重试");
                ctx.sleep(cfg.intervalMs);
            }
        }
        throw new TicketException(TicketException.Kind.TRANSIENT, "已达到尝试次数上限：" + lastError);
    }

    /** Returns null when the selected session/ticket is currently valid for this order, else an action outcome. */
    private static Outcome preflightOutcome(TaskConfig cfg, BilibiliClient client, String page, long projectId) throws TicketException {
        JSONObject detail;
        if (cfg.date == null || cfg.date.trim().isEmpty()) detail = client.getProject(projectId);
        else detail = client.getScreens(projectId, cfg.date.trim());
        JSONObject screen = null, ticket = null;
        JSONArray screens = JsonExt.arr(detail, "screenList", "screen_list");
        if (screens != null) {
            for (int i = 0; i < screens.length(); i++) {
                JSONObject s = screens.optJSONObject(i);
                if (s != null && JsonExt.str(s, "id", "screen_id", "screenId").equals(cfg.screenId)) { screen = s; break; }
            }
        }
        if (screen != null) {
            JSONArray tickets = JsonExt.arr(screen, "ticketList", "ticket_list");
            if (tickets != null) {
                for (int i = 0; i < tickets.length(); i++) {
                    JSONObject t = tickets.optJSONObject(i);
                    if (t != null && JsonExt.str(t, "id", "skuId", "sku_id").equals(cfg.skuId)) { ticket = t; break; }
                }
            }
        }
        if (screen == null || ticket == null) {
            return Outcome.action("所选场次或票档已变化，请重新加载商品", page);
        }
        if (BilibiliRules.unavailable(screen) || BilibiliRules.unavailable(ticket)) {
            return Outcome.action("所选场次或票档当前不可购买，请重新加载商品确认状态", page);
        }
        if (BilibiliRules.ticketPriceCents(screen, ticket) != cfg.priceCents) {
            return Outcome.action("票价或配送费已变化，请重新加载票档并确认价格", page);
        }
        JSONObject lim = JsonExt.obj(ticket, "static_limit", "staticLimit");
        long limit = lim == null ? 0 : JsonExt.num(lim, "num");
        if (limit > 0 && cfg.count > limit) {
            throw new TicketException(TicketException.Kind.VALIDATION, "当前票档限购 " + limit + " 张");
        }
        Boolean seat = JsonExt.boolOrNull(screen, "is_seat", "isSeat");
        if (seat != null && seat) {
            return Outcome.action("该场次需要选座，请在官方页面完成购票", page);
        }
        if (cfg.requiresDelivery) {
            JSONObject d = JsonExt.parseObject(cfg.deliverInfo);
            if (JsonExt.num(d, "addr_id") <= 0 || JsonExt.str(d, "addr").isEmpty()) {
                return Outcome.action("该票档需要配送，请选择收货地址", page);
            }
        }
        return null;
    }

    private static String orderDetailUrl(String orderId) {
        return BilibiliClient.SHOW + "/platform/orderDetail.html?order_id=" + orderId;
    }
}
