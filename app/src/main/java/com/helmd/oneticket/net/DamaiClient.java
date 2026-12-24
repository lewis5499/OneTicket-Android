package com.helmd.oneticket.net;

import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.HttpClient;
import com.helmd.oneticket.core.JsonExt;
import com.helmd.oneticket.core.TicketException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Port of tickets-master dm.rs read paths (project / tickets / buyers). The write paths
 * (order.build / order.create) require Alibaba Baxia device credentials supplied by the
 * official H5 page; on Android those are deliberately not forged. Purchases therefore go
 * through the native Damai App accessibility flow, while this client powers discovery and
 * five-platform monitoring.
 */
public final class DamaiClient {
    public static final String ORIGIN = "https://m.damai.cn";
    public static final String ORDERS_URL = "https://orders.damai.cn/orderList";
    private static final String APP_KEY = "12574478";
    private static final String MTOR = "https://mtop.damai.cn/h5/";

    private final String cookie;
    private final String h5Token;

    public DamaiClient(String cookie) throws TicketException {
        this.cookie = cookie == null ? "" : cookie.trim();
        String tk = JsonExt.cookieValue(this.cookie, "_m_h5_tk");
        this.h5Token = tk.contains("_") ? tk.substring(0, tk.indexOf('_')) : tk;
        if (this.h5Token.isEmpty()) {
            throw new TicketException(TicketException.Kind.AUTH, "Cookie 缺少 _m_h5_tk，请从大麦 H5 页面重新获取");
        }
    }

    public static String md5Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sign(String h5Token, long timestampMs, String data, String appKey) {
        return md5Hex(h5Token + "&" + timestampMs + "&" + appKey + "&" + data);
    }

    private Map<String, String> headers() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Cookie", cookie);
        h.put("Origin", ORIGIN);
        h.put("Referer", ORIGIN + "/");
        return h;
    }

    private Object resultValue(JSONObject response) throws TicketException {
        String ret = "";
        JSONArray arr = response.optJSONArray("ret");
        if (arr != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) {
                if (i > 0) sb.append("；");
                sb.append(arr.optString(i, ""));
            }
            ret = sb.toString();
        } else {
            ret = response.optString("ret", "");
        }
        if (!ret.startsWith("SUCCESS::")) {
            String lower = ret.toLowerCase(java.util.Locale.ROOT);
            String message = ret.isEmpty() ? "大麦返回的数据格式无效" : ret;
            if (ret.contains("TOKEN") || ret.contains("SESSION") || ret.contains("令牌") || ret.contains("登录")) {
                throw new TicketException(TicketException.Kind.AUTH, "大麦登录状态失效，请重新获取 Cookie：" + message);
            }
            if (ret.contains("VALIDATE") || ret.contains("RGV587") || ret.contains("验证") || ret.contains("限制")) {
                throw new TicketException(TicketException.Kind.RISK, "大麦要求验证或访问受限，请在官方页面处理后重试：" + message);
            }
            if (lower.contains("timeout") || ret.contains("流量") || ret.contains("FAIL_SYS")) {
                throw new TicketException(TicketException.Kind.TRANSIENT, "大麦接口暂时不可用：" + message);
            }
            throw new TicketException(TicketException.Kind.TERMINAL, message);
        }
        JSONObject data = response.optJSONObject("data");
        if (data == null) throw new TicketException(TicketException.Kind.TRANSIENT, "大麦接口未返回有效数据");
        Object result = data.opt("result");
        if (result == null || result == JSONObject.NULL) return data;
        if (result instanceof JSONObject || result instanceof JSONArray) return result;
        if (result instanceof String) {
            String raw = ((String) result).trim();
            if (raw.isEmpty()) return data;
            try {
                return new JSONTokener(raw).nextValue();
            } catch (Exception e) {
                throw new TicketException(TicketException.Kind.TERMINAL, "无法解析大麦商品数据");
            }
        }
        return data;
    }

    private JSONObject get(String api, String version, JSONObject data) throws TicketException {
        String dataStr = data.toString();
        long t = ClockSync.nowMs();
        String sign = sign(h5Token, t, dataStr, APP_KEY);
        Map<String, String> q = new LinkedHashMap<>();
        q.put("jsv", "2.7.2");
        q.put("appKey", APP_KEY);
        q.put("t", Long.toString(t));
        q.put("sign", sign);
        q.put("type", "originaljson");
        q.put("dataType", "json");
        q.put("v", version);
        q.put("api", api);
        q.put("H5Request", "true");
        q.put("AntiCreep", "true");
        q.put("AntiFlood", "true");
        q.put("globalCode", "ali.china.damai");
        q.put("ttid", "#t#ip##_h5_2014");
        q.put("data", dataStr);
        String url = MTOR + api + "/" + version + "/?" + HttpClient.query(q);
        JSONObject response = HttpClient.getJson(url, headers());
        return response;
    }

    private static JSONObject detailPayload(String itemId, String performId) throws TicketException {
        JSONObject ex = new JSONObject();
        try {
            ex.put("dataType", performId == null || performId.isEmpty() ? 4 : 2);
            ex.put("dataId", performId == null ? "" : performId);
            ex.put("privilegeActId", "");
            JSONObject o = new JSONObject();
            o.put("itemId", itemId);
            o.put("bizCode", "ali.china.damai");
            o.put("scenario", "itemsku");
            o.put("exParams", ex.toString());
            o.put("dmChannel", "damai@damaih5_h5");
            return o;
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.TRANSIENT, "构造大麦请求失败");
        }
    }

    private static void validId(String id) throws TicketException {
        if (id == null || !id.matches("[1-9]\\d{0,18}")) {
            throw new TicketException(TicketException.Kind.VALIDATION, "请输入有效的大麦商品或场次编号");
        }
    }

    /** Returns detailViewComponentMap.item, matching dm.rs's dm_project. */
    public JSONObject getProjectItem(String projectId) throws TicketException {
        validId(projectId);
        Object value = resultValue(get("mtop.alibaba.damai.detail.getdetail", "1.2", detailPayload(projectId, null)));
        if (!(value instanceof JSONObject)) throw new TicketException(TicketException.Kind.TRANSIENT, "大麦未返回有效商品信息");
        JSONObject root = (JSONObject) value;
        JSONObject map = root.optJSONObject("detailViewComponentMap");
        JSONObject item = map == null ? null : map.optJSONObject("item");
        if (item == null) throw new TicketException(TicketException.Kind.TERMINAL, "未找到商品信息，请检查商品链接");
        return item;
    }

    public JSONObject getTicketsRaw(String projectId, String screenId) throws TicketException {
        validId(projectId);
        validId(screenId);
        Object value = resultValue(get("mtop.alibaba.detail.subpage.getdetail", "2.0", detailPayload(projectId, screenId)));
        if (!(value instanceof JSONObject)) throw new TicketException(TicketException.Kind.TRANSIENT, "大麦未返回有效票档数据");
        return (JSONObject) value;
    }

    public JSONArray getBuyers() throws TicketException {
        Object value = resultValue(get("mtop.damai.wireless.user.customerlist.get", "2.0", buyersPayload()));
        if (value instanceof JSONArray) return (JSONArray) value;
        if (value instanceof JSONObject) {
            JSONObject o = (JSONObject) value;
            JSONArray a = JsonExt.arr(o, "viewerList", "list", "viewers", "data");
            if (a != null) return a;
        }
        return new JSONArray();
    }

    private static JSONObject buyersPayload() throws TicketException {
        JSONObject o = new JSONObject();
        try {
            o.put("customerType", "default");
            o.put("platform", "8");
            o.put("comboChannel", "2");
            o.put("dmChannel", "damai@damaih5_h5");
            return o;
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.TRANSIENT, "构造大麦请求失败");
        }
    }
}
