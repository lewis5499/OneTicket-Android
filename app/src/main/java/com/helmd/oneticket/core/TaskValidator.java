package com.helmd.oneticket.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** Central validation so UI, service and unit tests agree on every precondition. */
public final class TaskValidator {
    private TaskValidator() {}

    public static String validate(TaskConfig c, String credential) {
        if (c == null) return "还没有配置任务";
        String p = c.platform == null ? "" : c.platform;
        String m = c.mode == null ? "" : c.mode;
        boolean purchase = "purchase".equals(m);
        if (!"purchase".equals(m) && !"monitor".equals(m)) return "任务类型不对";

        if (purchase) {
            if (!"bilibili".equals(p) && !"damai_app".equals(p)) {
                return "这个渠道只能监控余票。买票请选“大麦 App”或“哔哩哔哩”";
            }
        } else {
            if ("damai_app".equals(p)) return "大麦 App 只能用来抢票，不能监控余票";
            if (!"dm".equals(p) && !"bilibili".equals(p) && !"maoyan".equals(p)
                    && !"fenwandao".equals(p) && !"piaoxingqiu".equals(p)) {
                return "不支持这个平台";
            }
        }
        if (c.startAt < 0) return "开售时间不对";
        if (c.startAt > 0 && c.startAt < ClockSync.nowMs() - 90_000L) return "开售时间已经过了，请关闭定时或重新选择";

        if ("damai_app".equals(p)) {
            if (!purchase) return "大麦 App 只能用来抢票";
            int viewers = appViewers(c.appViewers).size();
            int entered = 0;
            for (String name : c.appViewers.split("[\\n,，、;；]+")) if (!name.trim().isEmpty()) entered++;
            if (entered != viewers) return "观演人姓名有重复，请核对或改用人工确认";
            if (viewers > 0 && viewers != c.count) return "观演人有 " + viewers + " 位，购买数量填了 " + c.count + " 张，两者要一致";
            if (c.count < 1 || c.count > 20) return "购买数量要在 1 到 20 之间";
            if (!c.appAutoPick && c.appPriceText.isEmpty() && (c.appPriceIndex < 0 || c.appPriceIndex > 99)) return "票档序号要在 0 到 99 之间";
            if (c.appBudgetYuan < 0 || c.appBudgetYuan > 100000000) return "总额上限无效";
            if (!c.appDay.isEmpty() && !TicketTarget.validDay(c.appDay)) return "观演日期请填有效的 yyyy-MM-dd";
            if (!TicketTarget.validChoices(c.appDateText) || !TicketTarget.validChoices(c.appPriceText))
                return "备选用 | 分隔，不可重复或留空";
            if (c.autoSubmit && (c.appEvent.isEmpty() || c.appDateText.isEmpty() || c.appPriceText.isEmpty()
                    || c.appBudgetYuan <= 0 || viewers == 0))
                return "自动提交需填写演出、场次、票档、总额上限和指定观演人。也可以关闭自动提交，由本人核对";
            if (c.autoSubmit && !TicketTarget.allPriced(c.appPriceText))
                return "自动提交时每个票档须写明唯一单价，例如 680元";
            return null;
        }

        if (c.projectId == null || c.projectId.trim().isEmpty()) return "请先填写演出链接或编号";
        if (c.projectId.length() > 128) return "演出编号太长了";
        if ("dm".equals(p) || "bilibili".equals(p) || "maoyan".equals(p)) {
            if (!c.projectId.matches("[1-9]\\d{0,18}")) return "演出编号应该是数字";
        } else if (!c.projectId.matches("[A-Za-z0-9_-]{1,128}") || "0".equals(c.projectId)) {
            return "演出编号里有不支持的字符";
        }
        if (credential == null || credential.trim().isEmpty()) {
            if (!("piaoxingqiu".equals(p) && !purchase)) return "请先填写" + TaskConfig.tokenName(p);
        }
        if ("dm".equals(p) && !credential.isEmpty() && JsonExt.cookieValue(credential, "_m_h5_tk").isEmpty()) {
            return "大麦网页版 Cookie 里缺少 _m_h5_tk，请重新复制完整的 Cookie";
        }
        if ("bilibili".equals(p) && !credential.isEmpty()) {
            if (JsonExt.cookieValue(credential, "SESSDATA").isEmpty() || JsonExt.cookieValue(credential, "bili_jct").isEmpty()) {
                return "哔哩哔哩 Cookie 里需要包含 SESSDATA 和 bili_jct，请重新复制完整的 Cookie";
            }
        }

        if (c.screenId == null || c.screenId.trim().isEmpty()) return "请先点“查询场次和票档”，选好场次";
        if (c.skuId == null || c.skuId.trim().isEmpty()) return "请先选好票档";
        if (!"dm".equals(p) && !"bilibili".equals(p) && !"maoyan".equals(p)) {
            if (!c.screenId.matches("[A-Za-z0-9_-]{1,128}") || !c.skuId.matches("[A-Za-z0-9_-]{1,128}")) {
                return "场次或票档编号不对";
            }
        } else if ("bilibili".equals(p)) {
            if (!c.screenId.matches("[1-9]\\d{0,18}") || !c.skuId.matches("[1-9]\\d{0,18}")) return "场次或票档编号不对";
        }

        if (purchase) {
            // Bilibili API purchase
            if (!"bilibili".equals(p)) return "当前渠道不能直接买票";
            if (c.priceCents <= 0 || c.priceCents > 10_000_000_000L) return "票价不对，请重新查询票档";
            if (c.count < 1 || c.count > 20) return "购买数量要在 1 到 20 之间";
            if (c.limit > 0 && c.count > c.limit) return "这个票档最多买 " + c.limit + " 张";
            if (c.maxAttempts < 1 || c.maxAttempts > 100) return "最多尝试次数要在 1 到 100 之间";
            if (c.intervalMs < 300 || c.intervalMs > 60_000) return "重试间隔要在 300 到 60000 毫秒之间";
            JSONArray buyers = JsonExt.parseArray(c.buyers);
            if (buyers.length() != c.count) return "请选择 " + c.count + " 位观演人，和购买数量保持一致";
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < buyers.length(); i++) {
                JSONObject b = buyers.optJSONObject(i);
                if (b == null) return "观演人信息不对，请重新查询";
                String id = JsonExt.str(b, "id");
                if (id.isEmpty() || !ids.add(id) || JsonExt.str(b, "name").isEmpty() || JsonExt.str(b, "personal_id").isEmpty()) {
                    return "观演人信息不完整或有重复，请重新查询";
                }
            }
            if (c.contactName.trim().isEmpty()) return "请填写联系人";
            String tel = c.contactPhone == null ? "" : c.contactPhone.trim();
            if (tel.length() < 6 || tel.length() > 20 || !tel.matches("\\+?\\d+")) return "请填写正确的手机号（6 到 20 位数字）";
            if (c.requiresDelivery) {
                JSONObject d = JsonExt.parseObject(c.deliverInfo);
                if (JsonExt.num(d, "addr_id") <= 0 || JsonExt.str(d, "addr").isEmpty()) return "这个票档需要邮寄，请选择收货地址";
            }
        } else {
            int interval = c.monitorIntervalSec;
            if (interval < 5 || interval > 3600) return "查询间隔要在 5 到 3600 秒之间";
            if (c.monitorMaxAttempts < 0 || c.monitorMaxAttempts > 100_000) return "最多查询次数要在 0 到 100000 之间，填 0 表示不限";
            if (c.monitorEndAt < 0 || (c.monitorEndAt > 0 && c.monitorEndAt <= Math.max(c.startAt, ClockSync.nowMs())))
                return "监控结束时间必须晚于开始时间和当前时间";
        }
        return null;
    }

    public static java.util.List<String> appViewers(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        for (String s : raw.split("[\\n,，、;；]+")) {
            String t = s.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }
}
