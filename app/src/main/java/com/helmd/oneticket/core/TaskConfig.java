package com.helmd.oneticket.core;

import org.json.JSONObject;

/** Persistent task configuration. Credentials are deliberately NOT part of this object. */
public class TaskConfig {
    public String platform = "damai_app"; // dm, bilibili, damai_app, maoyan, fenwandao, piaoxingqiu
    public String mode = "purchase";      // purchase, monitor
    public String eventInput = "";
    public String projectId = "";
    public String projectName = "";
    public String venue = "";
    public String screenId = "";
    public String screenName = "";
    public String skuId = "";
    public String skuName = "";
    public long priceCents = 0;
    public long feeCents = 0;
    public int limit = 20;
    public String signKey = "";
    public String date = "";
    public boolean requiresDelivery = false;
    public String deliverInfo = "{}";
    public int count = 1;
    public String buyers = "[]"; // Bilibili raw buyer objects; Damai API stores selected masked IDs as JSON array
    public String buyerDisplay = "";
    public String contactName = "";
    public String contactPhone = "";
    public String preferenceText = "";
    public String preferenceMode = "auto"; // auto, saver, middle, close, manual
    public String priceOrder = "";
    public long budgetYuan = 0;
    public String screenOrder = "";
    public String dateOrder = "1";
    public long startAt = 0;
    public int maxAttempts = 60;
    public int intervalMs = 300;
    public int monitorIntervalSec = 30;
    public int monitorMaxAttempts = 0;
    public long monitorEndAt = 0;
    public boolean autoSubmit = false;
    public String appEvent = "";
    public String appDay = "";
    public long appBudgetYuan = 0;
    public String appCity = "";
    public String appDateText = "";
    public int appPriceIndex = 0;
    public String appPriceText = "";
    public String appViewers = "";
    public boolean appAutoPick = true;
    public long updatedAt = 0;

    public TaskConfig() {}

    public static TaskConfig fromJson(String raw) {
        TaskConfig c = new TaskConfig();
        if (raw == null || raw.trim().isEmpty()) return c;
        try {
            JSONObject o = new JSONObject(raw);
            c.platform = o.optString("platform", c.platform);
            c.mode = o.optString("mode", c.mode);
            c.eventInput = o.optString("eventInput", "");
            c.projectId = o.optString("projectId", "");
            c.projectName = o.optString("projectName", "");
            c.venue = o.optString("venue", "");
            c.screenId = o.optString("screenId", "");
            c.screenName = o.optString("screenName", "");
            c.skuId = o.optString("skuId", "");
            c.skuName = o.optString("skuName", "");
            c.priceCents = o.optLong("priceCents", 0);
            c.feeCents = o.optLong("feeCents", 0);
            c.limit = o.optInt("limit", 20);
            c.signKey = o.optString("signKey", "");
            c.date = o.optString("date", "");
            c.requiresDelivery = o.optBoolean("requiresDelivery", false);
            c.deliverInfo = o.optString("deliverInfo", "{}");
            c.count = o.optInt("count", 1);
            c.buyers = o.optString("buyers", "[]");
            c.buyerDisplay = o.optString("buyerDisplay", "");
            c.contactName = o.optString("contactName", "");
            c.contactPhone = o.optString("contactPhone", "");
            c.preferenceText = o.optString("preferenceText", "");
            c.preferenceMode = o.optString("preferenceMode", "auto");
            c.priceOrder = o.optString("priceOrder", "");
            c.budgetYuan = o.optLong("budgetYuan", 0);
            c.screenOrder = o.optString("screenOrder", "");
            c.dateOrder = o.optString("dateOrder", "1");
            c.startAt = o.optLong("startAt", 0);
            c.maxAttempts = o.optInt("maxAttempts", 60);
            c.intervalMs = o.optInt("intervalMs", 300);
            c.monitorIntervalSec = o.optInt("monitorIntervalSec", 30);
            c.monitorMaxAttempts = o.optInt("monitorMaxAttempts", 0);
            c.monitorEndAt = o.optLong("monitorEndAt", 0);
            c.autoSubmit = o.optInt("schema", 0) >= 2 && o.optBoolean("autoSubmit", false);
            c.appEvent = o.optString("appEvent", "");
            c.appDay = o.optString("appDay", "");
            c.appBudgetYuan = o.optLong("appBudgetYuan", 0);
            c.appCity = o.optString("appCity", "");
            c.appDateText = o.optString("appDateText", "");
            c.appPriceIndex = o.optInt("appPriceIndex", 0);
            c.appPriceText = o.optString("appPriceText", "");
            c.appViewers = o.optString("appViewers", "");
            c.appAutoPick = o.optBoolean("appAutoPick", true);
            c.updatedAt = o.optLong("updatedAt", 0);
        } catch (Exception ignored) {
            return new TaskConfig();
        }
        return c;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("platform", platform);
            o.put("mode", mode);
            o.put("eventInput", eventInput);
            o.put("projectId", projectId);
            o.put("projectName", projectName);
            o.put("venue", venue);
            o.put("screenId", screenId);
            o.put("screenName", screenName);
            o.put("skuId", skuId);
            o.put("skuName", skuName);
            o.put("priceCents", priceCents);
            o.put("feeCents", feeCents);
            o.put("limit", limit);
            o.put("signKey", signKey);
            o.put("date", date);
            o.put("requiresDelivery", requiresDelivery);
            o.put("deliverInfo", deliverInfo);
            o.put("count", count);
            o.put("buyers", buyers);
            o.put("buyerDisplay", buyerDisplay);
            o.put("contactName", contactName);
            o.put("contactPhone", contactPhone);
            o.put("preferenceText", preferenceText);
            o.put("preferenceMode", preferenceMode);
            o.put("priceOrder", priceOrder);
            o.put("budgetYuan", budgetYuan);
            o.put("screenOrder", screenOrder);
            o.put("dateOrder", dateOrder);
            o.put("startAt", startAt);
            o.put("maxAttempts", maxAttempts);
            o.put("intervalMs", intervalMs);
            o.put("monitorIntervalSec", monitorIntervalSec);
            o.put("monitorMaxAttempts", monitorMaxAttempts);
            o.put("monitorEndAt", monitorEndAt);
            o.put("schema", 2);
            o.put("appEvent", appEvent);
            o.put("appDay", appDay);
            o.put("appBudgetYuan", appBudgetYuan);
            o.put("autoSubmit", autoSubmit);
            o.put("appCity", appCity);
            o.put("appDateText", appDateText);
            o.put("appPriceIndex", appPriceIndex);
            o.put("appPriceText", appPriceText);
            o.put("appViewers", appViewers);
            o.put("appAutoPick", appAutoPick);
            o.put("updatedAt", updatedAt);
        } catch (Exception ignored) {
            // JSONObject.put only throws for non-finite numbers; all fields are strings/ints.
        }
        return o;
    }

    public String toJsonString() {
        return toJson().toString();
    }

    public boolean isApiPlatform() {
        return !"damai_app".equals(platform);
    }

    public boolean isPurchase() {
        return "purchase".equals(mode);
    }

    public boolean needsCredential() {
        if ("damai_app".equals(platform)) return false;
        if ("piaoxingqiu".equals(platform) && !isPurchase()) return false;
        return true;
    }

    public static String platformName(String platform) {
        switch (platform == null ? "" : platform) {
            case "dm": return "大麦网页版";
            case "bilibili": return "哔哩哔哩会员购";
            case "damai_app": return "大麦 App";
            case "maoyan": return "猫眼";
            case "fenwandao": return "纷玩岛";
            case "piaoxingqiu": return "票星球";
            default: return "还没选择";
        }
    }

    public static String tokenName(String platform) {
        switch (platform == null ? "" : platform) {
            case "dm": return "大麦网页版 Cookie";
            case "bilibili": return "哔哩哔哩 Cookie";
            case "maoyan": return "猫眼 Token";
            case "fenwandao": return "纷玩岛 Token";
            case "piaoxingqiu": return "票星球 Cookie（可不填）";
            default: return "账号凭证";
        }
    }

    public String channelName() {
        if ("bilibili".equals(platform) && "monitor".equals(mode)) return "哔哩哔哩会员购 · 余票监控";
        if ("dm".equals(platform)) return "大麦网页版 · 余票监控";
        if ("damai_app".equals(platform)) return appEvent.isEmpty() ? "大麦 App" : appEvent;
        if ("maoyan".equals(platform)) return "猫眼 · 余票监控";
        if ("fenwandao".equals(platform)) return "纷玩岛 · 余票监控";
        if ("piaoxingqiu".equals(platform)) return "票星球 · 余票监控";
        if ("bilibili".equals(platform)) return "哔哩哔哩会员购";
        return "还没选择渠道";
    }

    public String summaryTitle() {
        if ("damai_app".equals(platform)) return appEvent.isEmpty() ? "大麦 App" : appEvent;
        String target = JsonExt.firstNonEmpty(projectName, "");
        if (target.isEmpty()) return channelName();
        StringBuilder sb = new StringBuilder(target);
        if (!screenName.isEmpty()) sb.append(" · ").append(screenName);
        if (!skuName.isEmpty()) sb.append(" · ").append(skuName);
        return sb.toString();
    }

    public String summaryDetail() {
        if ("damai_app".equals(platform)) {
            String viewers = appViewers.trim().isEmpty() ? "使用大麦已选的观演人" : "已指定 " + TaskValidator.appViewers(appViewers).size() + " 位";
            StringBuilder sb = new StringBuilder();
            sb.append("观演人：").append(viewers);
            sb.append("\n共 ").append(Math.max(1, count)).append(" 张 · ");
            if (!appDay.isEmpty()) sb.append(appDay).append(" · ");
            if (!appDateText.isEmpty()) sb.append(appDateText).append(" · ");
            if (!appPriceText.isEmpty()) sb.append("票档 ").append(appPriceText);
            else if (appAutoPick) sb.append("沿用已选或唯一可用项");
            else sb.append("票档序号 ").append(appPriceIndex);
            if (appBudgetYuan > 0) sb.append(" · 总额上限 ").append(appBudgetYuan).append(" 元");
            sb.append(" · 自动提交订单：").append(autoSubmit ? "开启" : "关闭");
            if (startAt > 0) sb.append("\n开售时间：").append(shortTime(startAt));
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder(channelName());
        sb.append(" · ").append(count).append(" 张");
        if (priceCents > 0) sb.append(" · ").append(priceText());
        sb.append(startAt > 0 ? " · 定时 " + shortTime(startAt) : " · 立即开始");
        if (isPurchase()) sb.append(" · 自动提交订单：").append(autoSubmit ? "开启" : "关闭");
        else sb.append(" · 每 ").append(monitorIntervalSec).append(" 秒查询一次");
        return sb.toString();
    }

    private String priceText() {
        if (priceCents % 100 == 0) return "¥" + (priceCents / 100);
        return String.format(java.util.Locale.US, "¥%.2f", priceCents / 100.0);
    }

    private static String shortTime(long epochMs) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.CHINA);
        f.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
        return f.format(new java.util.Date(epochMs));
    }
}
