package com.helmd.oneticket.net;

import com.helmd.oneticket.core.BiliSignals;
import com.helmd.oneticket.core.BilibiliRules;
import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.HttpClient;
import com.helmd.oneticket.core.JsonExt;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TicketException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

/** Port of tickets-master bilibili.rs: project/screens/buyers/addresses plus prepare & createV2. */
public final class BilibiliClient {
    public static final String SHOW = "https://show.bilibili.com";
    public static final String MALL = "https://mall.bilibili.com";
    public static final String ORDERS_URL = "https://show.bilibili.com/platform/orderList.html";

    private final String cookie;
    private final String csrf;
    private final String buvid3;

    public BilibiliClient(String cookie) throws TicketException {
        this.cookie = cookie == null ? "" : cookie.trim();
        this.csrf = JsonExt.cookieValue(this.cookie, "bili_jct");
        this.buvid3 = JsonExt.cookieValue(this.cookie, "buvid3");
        if (JsonExt.cookieValue(this.cookie, "SESSDATA").isEmpty() || csrf.isEmpty()) {
            throw new TicketException(TicketException.Kind.AUTH, "Cookie 缺少 SESSDATA 或 bili_jct，请从已登录的 B 站页面复制完整 Cookie");
        }
    }

    private Map<String, String> headers(String origin) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Cookie", cookie);
        h.put("Origin", origin);
        h.put("Referer", origin + "/");
        return h;
    }

    private static TicketException error(JSONObject response) {
        int code = BilibiliRules.code(response);
        String msg = BilibiliRules.message(response);
        if (code == -101) return new TicketException(TicketException.Kind.AUTH, msg);
        if (code == 100044 || code == -352) return new TicketException(TicketException.Kind.RISK, msg);
        if (BilibiliRules.isTransient(code)) return new TicketException(TicketException.Kind.TRANSIENT, msg);
        return new TicketException(TicketException.Kind.TERMINAL, msg);
    }

    private static JSONObject data(JSONObject response) throws TicketException {
        if (BilibiliRules.code(response) != 0 || (response.has("success") && !response.optBoolean("success", true))) {
            throw error(response);
        }
        JSONObject data = response.optJSONObject("data");
        if (data == null) throw new TicketException(TicketException.Kind.TRANSIENT, "接口未返回有效数据");
        return data;
    }

    private static JSONObject projectData(JSONObject response) throws TicketException {
        if (!response.has("code") && !response.has("errno") && response.optBoolean("success", false)
                && response.optJSONObject("data") != null) {
            return response.optJSONObject("data");
        }
        return data(response);
    }

    /** New mall detail API first, then legacy getV2 when the new payload lacks screens. */
    public JSONObject getProject(long projectId) throws TicketException {
        JSONObject payload = new JSONObject();
        try {
            payload.put("itemsId", projectId);
            payload.put("itemsDetailPageType", 3);
        } catch (Exception ignored) {}
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Cookie", cookie);
        h.put("Origin", MALL);
        h.put("Referer", MALL + "/neul-next/ticket-renovation/detail.html?id=" + projectId);
        try {
            JSONObject fresh = HttpClient.postJson(MALL + "/mall-search-items/items_detail/info", h, payload.toString());
            JSONObject value = projectData(fresh);
            JSONArray screens = JsonExt.arr(value, "screenList", "screen_list");
            if (screens != null && screens.length() > 0) return value;
        } catch (TicketException e) {
            if (e.kind == TicketException.Kind.AUTH || e.kind == TicketException.Kind.RISK) throw e;
        }
        String url = SHOW + "/api/ticket/project/getV2?" + HttpClient.query(mapOf(
                "version", "134", "id", Long.toString(projectId), "project_id", Long.toString(projectId)));
        return data(HttpClient.getJson(url, headers(SHOW)));
    }

    public JSONObject getScreens(long projectId, String date) throws TicketException {
        String url = SHOW + "/api/ticket/project/infoByDate?" + HttpClient.query(mapOf(
                "id", Long.toString(projectId), "date", date == null ? "" : date));
        return data(HttpClient.getJson(url, headers(SHOW)));
    }

    public JSONArray getBuyers(long projectId) throws TicketException {
        String url = SHOW + "/api/ticket/buyer/list?" + HttpClient.query(mapOf(
                "is_default", "", "projectId", Long.toString(projectId)));
        JSONObject value = data(HttpClient.getJson(url, headers(SHOW)));
        JSONArray list = value.optJSONArray("list");
        if (list == null) throw new TicketException(TicketException.Kind.TERMINAL, "未返回观演人列表，请先在会员购添加实名信息");
        return list;
    }

    public JSONArray getAddresses() throws TicketException {
        JSONObject value = data(HttpClient.getJson(SHOW + "/api/ticket/addr/list", headers(SHOW)));
        JSONArray list = value.optJSONArray("addr_list");
        return list == null ? new JSONArray() : list;
    }

    public JSONObject prepare(TaskConfig cfg, JSONArray buyers) throws TicketException {
        long projectId = parseId(cfg.projectId);
        String url = SHOW + "/api/ticket/order/prepare?" + HttpClient.query(mapOf("project_id", Long.toString(projectId)));
        JSONObject body = new JSONObject();
        try {
            body.put("project_id", projectId);
            body.put("screen_id", parseId(cfg.screenId));
            body.put("sku_id", parseId(cfg.skuId));
            body.put("count", cfg.count);
            body.put("order_type", 1);
            body.put("buyer_info", buyers);
            body.put("ticket_agent", "");
            body.put("newRisk", true);
            body.put("requestSource", "neul-next");
            body.put("token", BiliSignals.ctoken(projectId));
            body.put("csrf", csrf);
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.VALIDATION, "构造订单准备请求失败");
        }
        return HttpClient.postJson(url, headers(SHOW), body.toString());
    }

    public JSONObject buildCreateBody(TaskConfig cfg, JSONObject prepared, JSONArray buyers) throws TicketException {
        long projectId = parseId(cfg.projectId);
        long timestamp = ClockSync.nowMs();
        String userAgent = HttpClient.USER_AGENT;
        String deviceId = DamaiClient.md5Hex(buvid3 + userAgent);
        JSONObject body = new JSONObject();
        try {
            body.put("project_id", projectId);
            body.put("screen_id", parseId(cfg.screenId));
            body.put("sku_id", parseId(cfg.skuId));
            body.put("count", cfg.count);
            body.put("pay_money", cfg.priceCents * cfg.count);
            body.put("order_type", 1);
            body.put("buyer_info", buyers.toString());
            body.put("buyer", cfg.contactName);
            body.put("tel", cfg.contactPhone);
            body.put("deliver_info", cfg.deliverInfo == null || cfg.deliverInfo.trim().isEmpty() ? "{}" : cfg.deliverInfo.trim());
            body.put("token", prepared.optString("token", ""));
            body.put("ptoken", prepared.optString("ptoken", "").replace("=", ""));
            body.put("ctoken", BiliSignals.ctoken(projectId));
            body.put("timestamp", timestamp);
            body.put("device_id", deviceId);
            body.put("again", 1);
            body.put("newRisk", true);
            body.put("requestSource", "neul-next");
            body.put("csrf", csrf);
            body.put("orderCreateUrl", SHOW + "/api/ticket/order/createV2");
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.VALIDATION, "构造订单提交请求失败");
        }
        return body;
    }

    public JSONObject createOrder(TaskConfig cfg, JSONObject prepared, JSONArray buyers) throws TicketException {
        long projectId = parseId(cfg.projectId);
        String ptoken = prepared.optString("ptoken", "").replace("=", "");
        String url = SHOW + "/api/ticket/order/createV2?" + HttpClient.query(mapOf(
                "project_id", Long.toString(projectId), "ptoken", ptoken));
        return HttpClient.postJson(url, headers(SHOW), buildCreateBody(cfg, prepared, buyers).toString());
    }

    public JSONObject getPayParam(String orderId) throws TicketException {
        String url = SHOW + "/api/ticket/order/getPayParam?" + HttpClient.query(mapOf("order_id", orderId));
        return HttpClient.getJson(url, headers(SHOW));
    }

    public static long parseId(String value) throws TicketException {
        if (value == null || !value.matches("[1-9]\\d{0,18}")) {
            throw new TicketException(TicketException.Kind.VALIDATION, "请输入有效的 B 站项目/场次/票档编号");
        }
        return Long.parseLong(value);
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    public String csrf() { return csrf; }
}
