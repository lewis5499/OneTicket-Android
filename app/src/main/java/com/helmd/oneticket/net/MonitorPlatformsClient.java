package com.helmd.oneticket.net;

import com.helmd.oneticket.core.HttpClient;
import com.helmd.oneticket.core.JsonExt;
import com.helmd.oneticket.core.TicketException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Token/header placement and read endpoints ported from tickets-master ticket_platforms.rs.
 * Credentials never appear in URLs for Fenwandao/Piaoxingqiu; Maoyan follows the official
 * token query parameter used by the existing desktop project.
 */
public final class MonitorPlatformsClient {
    public static final String MAOYAN = "https://wx.maoyan.com";
    public static final String FENWANDAO = "https://api.livelab.com.cn";
    public static final String PIAOXINGQIU = "https://m.piaoxingqiu.com";
    private static final String PXQ_MERCHANT = "6267a80eed218542786f1494";

    private MonitorPlatformsClient() {}

    public static String token(String raw) {
        String t = raw == null ? "" : raw.trim();
        if (t.regionMatches(true, 0, "Bearer ", 0, 7)) t = t.substring(7).trim();
        return t;
    }

    private static Map<String, String> baseHeaders(String origin, String cookie) {
        Map<String, String> h = new LinkedHashMap<>();
        if (cookie != null && !cookie.trim().isEmpty()) h.put("Cookie", cookie.trim());
        h.put("Origin", origin);
        h.put("Referer", origin + "/");
        return h;
    }

    private static Map<String, String> maoyanHeaders(String token) {
        Map<String, String> h = baseHeaders(MAOYAN, "");
        h.put("X-Channel-ID", "70001");
        h.put("version", "wallet-v5.10.9");
        h.put("X-Requested-With", "wxapp");
        h.put("x-wxa-referer", "pages/show/detail/v2/index");
        h.put("x-wxa-page", "pages/showsubs/ticket-level/v2/index");
        h.put("Referer", "https://servicewechat.com/wxdbb4c5f1b8ee7da1/1557/page-frame.html");
        return h;
    }

    private static Map<String, String> fenwandaoHeaders(String token) {
        Map<String, String> h = baseHeaders(FENWANDAO, "");
        h.put("Authorization", "Bearer " + token);
        h.put("xweb_xhr", "1");
        h.put("Referer", "https://servicewechat.com/wx5a8f481d967649eb/70/page-frame.html");
        return h;
    }

    private static Map<String, String> pxqHeaders(String cookie) {
        Map<String, String> h = baseHeaders(PIAOXINGQIU, cookie);
        h.put("ver", "3.1.5");
        h.put("src", "weixin_mini");
        h.put("terminal-src", "WEIXIN_MINI");
        h.put("merchant-id", PXQ_MERCHANT);
        h.put("Referer", "https://servicewechat.com/wxad60dd8123a62329/238/page-frame.html");
        return h;
    }

    private static JSONObject unwrap(JSONObject raw, String platform) throws TicketException {
        String code = JsonExt.str(raw, "statusCode", "code");
        boolean ok;
        if ("fenwandao".equals(platform)) ok = "10000".equals(code);
        else if ("piaoxingqiu".equals(platform)) ok = "200".equals(code);
        else ok = code.isEmpty() || "0".equals(code) || "200".equals(code);
        if (!ok || (raw.has("success") && raw.optBoolean("success", true) == false) || raw.opt("data") == null || raw.isNull("data")) {
            throw new TicketException(TicketException.Kind.TERMINAL, "平台未返回有效数据，请检查活动编号、Token 或在官方页面完成验证");
        }
        JSONObject data = raw.optJSONObject("data");
        if (data == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的数据格式无效");
        return data;
    }

    private static JSONObject get(String url, Map<String, String> headers, String platform) throws TicketException {
        return unwrap(HttpClient.getJson(url, headers), platform);
    }

    // ------------------------------------------------------------------ Maoyan

    public static JSONObject maoyanShows(String projectId, String token) throws TicketException {
        String t = token(token);
        if (t.isEmpty()) throw new TicketException(TicketException.Kind.AUTH, "请填写猫眼本人账号 Token");
        String url = MAOYAN + "/my/odea/project/shows?" + HttpClient.query(mapOf("token", t, "clientPlatform", "2"));
        JSONObject body = new JSONObject();
        try { body.put("projectId", projectId); } catch (Exception ignored) {}
        return unwrap(HttpClient.postJson(url, maoyanHeaders(t), body.toString()), "maoyan");
    }

    public static JSONObject maoyanTickets(String projectId, String showId, String token) throws TicketException {
        String t = token(token);
        if (t.isEmpty()) throw new TicketException(TicketException.Kind.AUTH, "请填写猫眼本人账号 Token");
        String url = MAOYAN + "/my/odea/show/tickets?" + HttpClient.query(mapOf(
                "token", t, "clientPlatform", "2", "projectId", projectId, "showId", showId));
        return get(url, maoyanHeaders(t), "maoyan");
    }

    // ------------------------------------------------------------------ Fenwandao

    public static JSONObject fenwandaoPerforms(String projectId, String token) throws TicketException {
        String t = token(token);
        if (t.isEmpty()) throw new TicketException(TicketException.Kind.AUTH, "请填写纷玩岛本人账号 Token");
        String url = FENWANDAO + "/performance/app/project/get_performs?" + HttpClient.query(mapOf(
                "project_id", projectId, "retry", "false"));
        return get(url, fenwandaoHeaders(t), "fenwandao");
    }

    /** Returns null when the countdown field is absent, distinguishing unknown from zero/positive. */
    public static Long fenwandaoCountdown(String projectId, String token) throws TicketException {
        String t = token(token);
        if (t.isEmpty()) throw new TicketException(TicketException.Kind.AUTH, "请填写纷玩岛本人账号 Token");
        String url = FENWANDAO + "/performance/app/project/countDown?" + HttpClient.query(mapOf("projectId", projectId));
        JSONObject raw = HttpClient.getJson(url, fenwandaoHeaders(t));
        String code = JsonExt.str(raw, "statusCode", "code");
        if (!"10000".equals(code) || (raw.has("success") && !raw.optBoolean("success", true)) || raw.opt("data") == null || raw.isNull("data")) {
            throw new TicketException(TicketException.Kind.TERMINAL, "平台未返回有效数据，请检查活动编号、Token 或在官方页面完成验证");
        }
        Object data = raw.opt("data");
        if (data instanceof JSONObject) {
            return JsonExt.numOrNull((JSONObject) data, "countDown", "countdown", "countDownTime");
        }
        return parseCountdownScalar(data);
    }

    // ------------------------------------------------------------------ Piaoxingqiu

    private static String pxqPath(String projectId, String suffix) {
        return PIAOXINGQIU + "/cyy_gatewayapi/show/pub/v3/show/" + projectId + "/" + suffix;
    }

    public static JSONObject pxqSessions(String projectId, String cookie) throws TicketException {
        JSONObject stat = get(pxqPath(projectId, "sessions_static_data"), pxqHeaders(cookie), "piaoxingqiu");
        JSONObject dyn = get(pxqPath(projectId, "sessions_dynamic_data"), pxqHeaders(cookie), "piaoxingqiu");
        JSONObject merged = new JSONObject();
        try {
            merged.put("static", stat);
            merged.put("dynamic", dyn);
        } catch (Exception ignored) {}
        return merged;
    }

    public static JSONObject pxqInventory(String projectId, String screenId, String cookie) throws TicketException {
        JSONObject details = get(pxqPath(projectId, "show_session/" + screenId + "/seat_plans_static_data"), pxqHeaders(cookie), "piaoxingqiu");
        JSONObject inventory = get(pxqPath(projectId, "show_session/" + screenId + "/seat_plans_dynamic_data"), pxqHeaders(cookie), "piaoxingqiu");
        return MonitorRulesBridge.merge(details, inventory);
    }

    public static Long parseCountdownScalar(Object value) {
        if (value == null || value == JSONObject.NULL) return null;
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof String) {
            try {
                String s = ((String) value).trim();
                if (!s.isEmpty()) return (long) Double.parseDouble(s);
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    /** Keeps the network client free of a compile-time JSON dependency cycle for readers. */
    private static final class MonitorRulesBridge {
        static JSONObject merge(JSONObject a, JSONObject b) throws TicketException {
            return com.helmd.oneticket.core.MonitorRules.pxqMergeInventory(a, b);
        }
    }
}
