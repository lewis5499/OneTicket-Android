package com.helmd.oneticket.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure availability rules ported from tickets-master monitor.rs, bilibili.rs and
 * ticket_platforms.rs. Every rule requires positive evidence before returning AVAILABLE.
 */
public final class MonitorRules {
    public static boolean canRetry(TicketException.Kind kind) {
        return kind == TicketException.Kind.TRANSIENT;
    }

    public enum StockState { AVAILABLE, UNAVAILABLE, UNKNOWN }

    public static final class PxqResult {
        public final StockState state;
        public final String label;
        PxqResult(StockState state, String label) { this.state = state; this.label = label; }
    }

    private static final List<String> BLOCKED = Arrays.asList(
            "售罄", "售完", "缺货", "无票", "无货", "停售", "不可售", "不可购", "未开售", "未开始",
            "即将开售", "已结束", "已取消", "下架", "登记", "候补", "延期");

    private MonitorRules() {}

    public static boolean blockedText(String value) {
        if (value == null) return false;
        for (String w : BLOCKED) if (value.contains(w)) return true;
        return false;
    }

    private static Long quantity(JSONObject o, String... keys) {
        Long v = JsonExt.numOrNull(o, keys);
        return v != null && v >= 0 ? v : null;
    }

    private static boolean futureSale(JSONObject item, long now) {
        long value = JsonExt.num(item, "sale_start", "saleStart");
        long ms = value < 100_000_000_000L ? value * 1000L : value;
        return ms > now;
    }

    public static MonitorRules.StockState biliState(JSONObject item, long now) {
        if (item == null) return StockState.UNKNOWN;
        JSONObject flag = JsonExt.obj(item, "sale_flag", "saleFlag");
        Long number = flag == null ? null : JsonExt.numOrNull(flag, "number", "sale_flag_number", "saleFlagNumber");
        if (number == null) number = JsonExt.numOrNull(item, "sale_flag_number", "saleFlagNumber");
        String label = "";
        if (flag != null) {
            Object rawFlag = item.opt("sale_flag");
            if (rawFlag instanceof String) label = (String) rawFlag;
            if (label == null || label.isEmpty()) {
                Object rawFlag2 = item.opt("saleFlag");
                if (rawFlag2 instanceof String) label = (String) rawFlag2;
            }
            if (label == null || label.isEmpty()) label = JsonExt.str(flag, "display_name", "displayName");
        } else {
            label = JsonExt.str(item, "sale_flag", "saleFlag");
        }
        Boolean clickable = JsonExt.boolOrNull(item, "clickable", "canClick");
        Long stock = quantity(item, "num", "stock", "stock_num", "stockNum");
        boolean unavailable = (clickable != null && !clickable)
                || (stock != null && stock == 0)
                || futureSale(item, now)
                || blockedText(label)
                || (number != null && isBiliUnavailableFlag(number.intValue()));
        if (unavailable) return StockState.UNAVAILABLE;
        boolean available = (stock != null && stock > 0)
                || (number != null && (number.intValue() == 2 || number.intValue() == 6))
                || label.equals("立即购买") || label.equals("预售中") || label.equals("售票中");
        return available ? StockState.AVAILABLE : StockState.UNKNOWN;
    }

    private static boolean isBiliUnavailableFlag(int n) {
        switch (n) {
            case 1: case 3: case 4: case 5: case 7: case 8: case 9: case 101: case 102: case 103: case 105: case 106:
                return true;
            default: return false;
        }
    }

    public static StockState biliAvailability(JSONObject raw, String screenId, String skuId, long localNow, long offsetMs) throws TicketException {
        JSONArray screens = JsonExt.arr(raw, "screen_list", "screenList");
        if (screens == null) throw new TicketException(TicketException.Kind.TRANSIENT, "未返回有效场次列表");
        JSONObject screen = null;
        for (int i = 0; i < screens.length(); i++) {
            JSONObject s = screens.optJSONObject(i);
            if (s != null && JsonExt.str(s, "id", "screen_id", "screenId").equals(screenId)) { screen = s; break; }
        }
        if (screen == null) return StockState.UNKNOWN;
        long now = localNow + offsetMs;
        if (biliState(screen, now) == StockState.UNAVAILABLE) return StockState.UNAVAILABLE;
        JSONArray tickets = JsonExt.arr(screen, "ticket_list", "ticketList");
        if (tickets == null) throw new TicketException(TicketException.Kind.TRANSIENT, "未返回有效票档列表");
        for (int i = 0; i < tickets.length(); i++) {
            JSONObject t = tickets.optJSONObject(i);
            if (t != null && JsonExt.str(t, "id", "sku_id", "skuId").equals(skuId)) return biliState(t, now);
        }
        return StockState.UNKNOWN;
    }

    public static StockState damaiAvailability(JSONObject raw, String skuId) throws TicketException {
        JSONObject perform = raw == null ? null : raw.optJSONObject("perform");
        JSONArray tickets = perform == null ? null : perform.optJSONArray("skuList");
        if (tickets == null) throw new TicketException(TicketException.Kind.TRANSIENT, "未返回有效票档列表");
        JSONObject ticket = null;
        for (int i = 0; i < tickets.length(); i++) {
            JSONObject t = tickets.optJSONObject(i);
            if (t != null && JsonExt.str(t, "skuId").equals(skuId)) { ticket = t; break; }
        }
        if (ticket == null) return StockState.UNKNOWN;
        String tags = JsonExt.joinArray(ticket.optJSONArray("tags"), "tagDesc");
        String label = JsonExt.str(ticket, "buyBtnText", "statusText");
        Long stock = quantity(ticket, "salableQuantity", "quantity", "skuQuantity");
        Boolean ticketEnable = JsonExt.boolOrNull(ticket, "enable");
        Boolean performEnable = JsonExt.boolOrNull(perform, "enable");
        if ((stock != null && stock == 0) || (ticketEnable != null && !ticketEnable)
                || blockedText(tags) || blockedText(label) || (performEnable != null && !performEnable)) {
            return StockState.UNAVAILABLE;
        }
        return stock != null && stock > 0 ? StockState.AVAILABLE : StockState.UNKNOWN;
    }

    private static boolean explicitlyFalse(JSONObject item, String... keys) {
        if (item == null) return false;
        for (String k : keys) {
            if (!item.has(k)) continue;
            Boolean b = JsonExt.boolOrNull(item, k);
            if (b != null && !b) return true;
        }
        return false;
    }

    private static boolean explicitlyTrue(JSONObject item, String... keys) {
        if (item == null) return false;
        for (String k : keys) {
            if (!item.has(k)) continue;
            Boolean b = JsonExt.boolOrNull(item, k);
            if (b != null && b) return true;
        }
        return false;
    }

    private static boolean blocked(JSONObject item) {
        if (item == null) return false;
        for (String key : new String[]{"statusText", "saleStatusText", "buttonText", "buyBtnText"}) {
            if (blockedText(JsonExt.str(item, key))) return true;
        }
        JSONArray tags = item.optJSONArray("tags");
        if (tags != null) {
            for (int i = 0; i < tags.length(); i++) {
                JSONObject tag = tags.optJSONObject(i);
                if (tag != null && blockedText(JsonExt.str(tag, "tag"))) return true;
            }
        }
        return explicitlyFalse(item, "canBuy", "enable", "enabled");
    }

    private static StockState stockCount(JSONObject item, String... keys) {
        Long q = quantity(item, keys);
        if (q == null) return StockState.UNKNOWN;
        return q == 0 ? StockState.UNAVAILABLE : StockState.AVAILABLE;
    }

    public static StockState maoyanState(JSONObject ticket) {
        if (ticket == null) return StockState.UNKNOWN;
        if (blocked(ticket)) return StockState.UNAVAILABLE;
        JSONObject status = ticket.optJSONObject("showStatus");
        if (ticket.has("showStatus") && ticket.opt("showStatus") != JSONObject.NULL) {
            Long s = quantity(ticket, "showStatus");
            if (status != null || s == null || s != 2L) return StockState.UNKNOWN;
        }
        Object remaining = ticket.opt("remainingStock");
        if (remaining instanceof Boolean) return ((Boolean) remaining) ? StockState.AVAILABLE : StockState.UNAVAILABLE;
        return stockCount(ticket, "remainingStock");
    }

    public static StockState fenwandaoState(JSONObject ticket, Long countdown) {
        if (ticket == null) return StockState.UNKNOWN;
        if (blocked(ticket) || (countdown != null && countdown > 0)) return StockState.UNAVAILABLE;
        Long stock = quantity(ticket, "remainingStock", "stock", "stockNum");
        Long display = quantity(ticket, "display");
        if ((stock != null && stock == 0) || (display != null && display != 1)) return StockState.UNAVAILABLE;
        if (countdown == null) return StockState.UNKNOWN;
        if ((stock != null && stock > 0) || (display != null && display == 1)) return StockState.AVAILABLE;
        return StockState.UNKNOWN;
    }

    public static List<JSONObject> fenwandaoScreens(JSONObject raw) throws TicketException {
        JSONArray groups = raw == null ? null : raw.optJSONArray("performInfos");
        if (groups == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的场次或票档数据不完整");
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            JSONArray performs = group == null ? null : group.optJSONArray("performInfo");
            if (performs == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的场次或票档数据不完整");
            for (int j = 0; j < performs.length(); j++) {
                JSONObject s = performs.optJSONObject(j);
                if (s != null) out.add(s);
            }
        }
        return out;
    }

    public static StockState fenwandaoAvailability(JSONObject raw, String screenId, String skuId, Long countdown) throws TicketException {
        JSONObject screen = null;
        for (JSONObject s : fenwandaoScreens(raw)) if (JsonExt.str(s, "id").equals(screenId)) { screen = s; break; }
        if (screen == null) return StockState.UNKNOWN;
        if (blocked(screen)) return StockState.UNAVAILABLE;
        JSONArray plans = screen.optJSONArray("seatPlans");
        if (plans == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的场次或票档数据不完整");
        for (int i = 0; i < plans.length(); i++) {
            JSONObject t = plans.optJSONObject(i);
            if (t != null && JsonExt.str(t, "seatPlanId").equals(skuId)) return fenwandaoState(t, countdown);
        }
        return StockState.UNKNOWN;
    }

    public static JSONObject pxqMergeInventory(JSONObject details, JSONObject inventory) throws TicketException {
        JSONArray stockPlans = inventory == null ? null : inventory.optJSONArray("seatPlans");
        JSONArray plans = details == null ? null : details.optJSONArray("seatPlans");
        if (stockPlans == null || plans == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的票档数据不完整");
        JSONObject merged;
        try {
            merged = new JSONObject(details.toString());
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的票档数据不完整");
        }
        JSONArray out = new JSONArray();
        for (int i = 0; i < plans.length(); i++) {
            JSONObject plan = plans.optJSONObject(i);
            if (plan == null) continue;
            String id = JsonExt.str(plan, "seatPlanId");
            if (!validOpaqueId(id)) continue;
            JSONObject item;
            try { item = new JSONObject(plan.toString()); } catch (Exception e) { continue; }
            item.remove("canBuyCount");
            for (int j = 0; j < stockPlans.length(); j++) {
                JSONObject stock = stockPlans.optJSONObject(j);
                if (stock == null || !JsonExt.str(stock, "seatPlanId").equals(id)) continue;
                java.util.Iterator<String> keys = stock.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    Object val = stock.opt(key);
                    if (val != null && val != JSONObject.NULL) {
                        try { item.put(key, val); } catch (Exception ignored) {}
                    }
                }
            }
            out.put(item);
        }
        try { merged.put("seatPlans", out); } catch (Exception ignored) {}
        return merged;
    }

    public static PxqResult pxqStatus(JSONObject ticket, JSONObject session) {
        if (blocked(ticket) || blocked(session)) return new PxqResult(StockState.UNAVAILABLE, "暂无可购余票");
        String status = session == null ? "" : session.optString("sessionStatus", "");
        if (status.equals("DISABLED")) return new PxqResult(StockState.UNAVAILABLE, "停售");
        if (status.equals("CANCELED")) return new PxqResult(StockState.UNAVAILABLE, "已取消");
        if (status.equals("DELAY")) return new PxqResult(StockState.UNAVAILABLE, "延期");
        Long countdown = session == null ? null : quantity(session, "sessionSaleTimeCountdown");
        if (status.equals("PENDING") || (countdown != null && countdown > 0)
                || explicitlyFalse(ticket, "saleStarted") || explicitlyTrue(session, "allSeatPlansNotBeginSale")) {
            return new PxqResult(StockState.UNAVAILABLE, "未开售");
        }
        StockState stock = stockCount(ticket, "canBuyCount");
        if (status.equals("SOLD_OUT") || status.equals("LACK_OF_TICKET")
                || explicitlyTrue(session, "hasSessionSoldOut") || stock == StockState.UNAVAILABLE) {
            return new PxqResult(StockState.UNAVAILABLE, "暂无可购余票");
        }
        if (explicitlyTrue(ticket, "isStopSale") || explicitlyTrue(ticket, "channelHideFlag")) {
            return new PxqResult(StockState.UNAVAILABLE, "暂不可购");
        }
        if (stock == StockState.AVAILABLE && (status.equals("ON_SALE") || status.equals("PRE_SALE")
                || (status.isEmpty() && countdown != null && countdown <= 0))) {
            return new PxqResult(StockState.AVAILABLE, "有票");
        }
        return new PxqResult(StockState.UNKNOWN, "状态未知");
    }

    public static StockState pxqAvailability(JSONObject mergedRaw, JSONObject session, String skuId) throws TicketException {
        JSONArray plans = mergedRaw == null ? null : mergedRaw.optJSONArray("seatPlans");
        if (plans == null) throw new TicketException(TicketException.Kind.TRANSIENT, "平台返回的票档数据不完整");
        for (int i = 0; i < plans.length(); i++) {
            JSONObject t = plans.optJSONObject(i);
            if (t != null && JsonExt.str(t, "seatPlanId").equals(skuId)) return pxqStatus(t, session).state;
        }
        return StockState.UNKNOWN;
    }

    public static boolean validOpaqueId(String id) {
        return id != null && !id.isEmpty() && id.length() <= 128 && !id.equals("0") && id.matches("[A-Za-z0-9_-]+");
    }
}
