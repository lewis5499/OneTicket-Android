package com.helmd.oneticket.core;

import org.json.JSONArray;
import org.json.JSONObject;

/** Pure Bilibili response/availability rules ported from bilibili.rs, testable on the JVM. */
public final class BilibiliRules {
    private BilibiliRules() {}

    public static int code(JSONObject response) {
        if (response == null) return -1;
        Long v = JsonExt.numOrNull(response, "errno", "code");
        return v == null ? -1 : v.intValue();
    }

    /** Mirrors order_code(): both errno and code must agree when both are present. */
    public static Integer orderCode(JSONObject response) {
        if (response == null) return null;
        Long a = null, b = null;
        if (response.has("errno") && response.opt("errno") != JSONObject.NULL) a = JsonExt.numOrNull(response, "errno");
        if (response.has("code") && response.opt("code") != JSONObject.NULL) b = JsonExt.numOrNull(response, "code");
        if (a == null && b == null) return null;
        if (a != null && b != null && !a.equals(b)) return null;
        return (a != null ? a : b).intValue();
    }

    public static String message(JSONObject response) {
        int code = code(response);
        String raw = JsonExt.str(response, "msg", "message");
        String hint;
        switch (code) {
            case -101: hint = "登录已过期，请重新填写 Cookie"; break;
            case 100044: case -352: hint = "请在官方购票页完成人机验证，再重新启动任务"; break;
            case 100003: case 100079: hint = "已存在购买订单或达到限购数量"; break;
            case 100048: hint = "已有未完成订单，请先前往支付"; break;
            case 100051: hint = "订单凭证已过期"; break;
            case 100034: hint = "票价已变化，请重新加载票档并确认价格"; break;
            case 100041: hint = "尚未到开售时间"; break;
            case 100009: hint = "库存不足"; break;
            case 100001: hint = "暂无可售票或登录状态异常"; break;
            case 100016: case 100017: case 100039: hint = "当前项目或票档已停止销售"; break;
            case 3: case 221: case 900001: case 900002: hint = "请求较多，稍后重试"; break;
            default: hint = "购票请求未成功";
        }
        return raw.isEmpty() ? hint + "（" + code + "）" : hint + "：" + raw + "（" + code + "）";
    }

    public static boolean isTerminal(int errno) {
        switch (errno) {
            case -101: case -111: case -352: case 100044: case 100003: case 100048:
            case 100079: case 100034: case 100016: case 100017: case 100039:
                return true;
            default:
                return false;
        }
    }

    public static boolean isTransient(int errno) {
        return errno == 3 || errno == 221 || errno == 900001 || errno == 900002;
    }

    public static boolean requiresReview(JSONObject response) {
        String[] hints = {"defaultBBR", "限购", "未支付", "重复下单", "人机", "验证码", "请验证", "风控", "登录"};
        for (String key : new String[]{"msg", "message"}) {
            String msg = response.optString(key, "");
            for (String hint : hints) if (msg.contains(hint)) return true;
        }
        return false;
    }

    public static String orderId(JSONObject response) {
        if (response == null) return null;
        JSONObject data = response.optJSONObject("data");
        if (data == null) return null;
        String a = data.has("orderId") ? JsonExt.str(data, "orderId") : null;
        String b = data.has("order_id") ? JsonExt.str(data, "order_id") : null;
        String id = JsonExt.str(data, "orderId", "order_id");
        if (a != null && b != null && !a.equals(b)) return null;
        if (!id.matches("\\d+") || id.matches("0+")) return null;
        return id;
    }

    public static String createdOrder(JSONObject response) {
        Integer oc = orderCode(response);
        if (oc == null || oc != 0) return null;
        if (response.has("success") && response.optBoolean("success", true) == false) return null;
        if (requiresReview(response)) return null;
        return orderId(response);
    }

    public static boolean explicitlyFalse(JSONObject item, String... keys) {
        if (item == null) return false;
        for (String key : keys) {
            if (!item.has(key)) continue;
            Boolean b = JsonExt.boolOrNull(item, key);
            if (b != null && !b) return true;
        }
        return false;
    }

    public static boolean unavailable(JSONObject item) {
        if (item == null) return false;
        Boolean clickable = JsonExt.boolOrNull(item, "clickable", "canClick");
        if (clickable != null) return !clickable;
        JSONObject flag = JsonExt.obj(item, "sale_flag", "saleFlag");
        Long status = flag == null ? null : JsonExt.numOrNull(flag, "number", "sale_flag_number", "saleFlagNumber");
        if (status == null) status = JsonExt.numOrNull(item, "sale_flag_number", "saleFlagNumber");
        if (status == null) return false;
        switch (status.intValue()) {
            case 1: case 3: case 4: case 5: case 7: case 8: case 9: case 101: case 102: case 103: case 105: case 106:
                return true;
            default:
                return false;
        }
    }

    public static long ticketPriceCents(JSONObject screen, JSONObject ticket) {
        long price = JsonExt.num(ticket, "price", "ticketPrice", "ticket_price");
        long fee = Math.max(0L, JsonExt.num(screen, "expressFee", "express_fee"));
        return price + fee;
    }

    public static long timestamp(Object value) {
        return JsonExt.timestampMs(value);
    }
}
