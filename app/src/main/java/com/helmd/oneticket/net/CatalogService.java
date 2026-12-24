package com.helmd.oneticket.net;

import com.helmd.oneticket.core.BiliSignals;
import com.helmd.oneticket.core.BilibiliRules;
import com.helmd.oneticket.core.Catalog;
import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.JsonExt;
import com.helmd.oneticket.core.MonitorRules;
import com.helmd.oneticket.core.Planner;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskValidator;
import com.helmd.oneticket.core.TicketException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Project discovery + ticket catalog normalisation across the five supported platforms. */
public final class CatalogService {
    private CatalogService() {}

    // ------------------------------------------------------------------ project id extraction

    private static boolean validId(String platform, String id) {
        if (id == null || id.isEmpty() || id.length() > 128) return false;
        if ("dm".equals(platform) || "bilibili".equals(platform) || "maoyan".equals(platform)) {
            return id.matches("[1-9]\\d{0,18}");
        }
        return MonitorRules.validOpaqueId(id);
    }

    public static String parseProjectId(String platform, String rawInput) {
        if (platform == null || rawInput == null) return "";
        String text = rawInput.trim();
        if (validId(platform, text)) return text;
        try {
            URI uri = new URI(text);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getHost() == null) return "";
            String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
            String[] hosts;
            String[] keys;
            switch (platform) {
                case "dm": hosts = new String[]{"damai.cn"}; keys = new String[]{"itemId", "id"}; break;
                case "bilibili": hosts = new String[]{"bilibili.com"}; keys = new String[]{"id", "project_id", "projectId", "itemsId"}; break;
                case "maoyan": hosts = new String[]{"maoyan.com"}; keys = new String[]{"performanceId", "projectId", "id"}; break;
                case "fenwandao": hosts = new String[]{"livelab.com.cn"}; keys = new String[]{"projectId", "project_id", "id"}; break;
                case "piaoxingqiu": hosts = new String[]{"piaoxingqiu.com"}; keys = new String[]{"showId", "show_id", "id"}; break;
                default: return "";
            }
            boolean hostOk = false;
            for (String h : hosts) if (host.equals(h) || host.endsWith("." + h)) { hostOk = true; break; }
            if (!hostOk) return "";
            for (String query : new String[]{uri.getRawQuery(), fragmentQuery(uri.getRawFragment())}) {
                if (query == null) continue;
                Map<String, String> params = parseQuery(query);
                for (String key : keys) {
                    String v = params.get(key);
                    if (validId(platform, v)) return v;
                }
            }
            String fragmentPath = uri.getRawFragment() == null ? "" : uri.getRawFragment().split("\\?")[0];
            String path = (uri.getRawPath() == null ? "" : uri.getRawPath()) + "/" + fragmentPath;
            String pattern = null;
            if ("maoyan".equals(platform)) pattern = "(?:^|/)detail/([1-9]\\d{0,18})(?:/|$)";
            else if ("fenwandao".equals(platform)) pattern = "(?:^|/)(?:performanceDetail|project)/([A-Za-z0-9_-]{1,128})(?:/|$)";
            else if ("piaoxingqiu".equals(platform)) pattern = "(?:^|/)(?:show|content)/([A-Za-z0-9_-]{1,128})(?:/|$)";
            if (pattern != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile(pattern).matcher(path);
                if (m.find() && validId(platform, m.group(1))) return m.group(1);
            }
        } catch (Exception ignored) {
            return "";
        }
        return "";
    }

    private static String fragmentQuery(String fragment) {
        if (fragment == null || !fragment.contains("?")) return null;
        int i = fragment.indexOf('?');
        return fragment.substring(i + 1);
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int i = pair.indexOf('=');
            if (i <= 0) continue;
            try {
                String k = URLDecoder.decode(pair.substring(0, i), "UTF-8");
                String v = URLDecoder.decode(pair.substring(i + 1), "UTF-8");
                if (!out.containsKey(k)) out.put(k, v);
            } catch (Exception ignored) {}
        }
        return out;
    }

    // ------------------------------------------------------------------ catalog loads

    public static Catalog.Project loadProject(String platform, String projectId, String credential) throws TicketException {
        switch (platform == null ? "" : platform) {
            case "dm": return loadDamaiProject(projectId, credential);
            case "bilibili": return loadBilibiliProject(projectId, credential);
            case "maoyan": return loadMaoyanProject(projectId, credential);
            case "fenwandao": return loadFenwandaoProject(projectId, credential);
            case "piaoxingqiu": return loadPxqProject(projectId, credential);
            default: throw new TicketException(TicketException.Kind.VALIDATION, "该平台不支持加载活动");
        }
    }

    public static List<Catalog.Ticket> loadTickets(String platform, String projectId, String screenId, String credential) throws TicketException {
        switch (platform == null ? "" : platform) {
            case "dm": {
                DamaiClient client = new DamaiClient(credential);
                return parseDamaiTickets(projectId, screenId, client.getTicketsRaw(projectId, screenId));
            }
            case "bilibili": {
                BilibiliClient client = new BilibiliClient(credential);
                Catalog.Project p = parseBilibiliProject(client.getProject(Long.parseLong(projectId)), projectId);
                for (Catalog.Screen s : p.screens) if (s.id.equals(screenId)) return s.tickets;
                return new ArrayList<>();
            }
            case "maoyan": {
                JSONObject raw = MonitorPlatformsClient.maoyanTickets(projectId, screenId, credential);
                return parseMaoyanTickets(raw);
            }
            case "fenwandao": {
                JSONObject raw = MonitorPlatformsClient.fenwandaoPerforms(projectId, credential);
                return parseFenwandaoTickets(raw, screenId);
            }
            case "piaoxingqiu": {
                JSONObject sessions = MonitorPlatformsClient.pxqSessions(projectId, credential);
                JSONObject session = findSession(sessions.optJSONObject("dynamic"), screenId);
                JSONObject inventory = MonitorPlatformsClient.pxqInventory(projectId, screenId, credential);
                return parsePxqTickets(inventory, session);
            }
            default: throw new TicketException(TicketException.Kind.VALIDATION, "该平台不支持加载票档");
        }
    }

    private static Catalog.Project loadDamaiProject(String projectId, String credential) throws TicketException {
        DamaiClient client = new DamaiClient(credential);
        JSONObject root = client.getProjectItem(projectId);
        Catalog.Project p = new Catalog.Project();
        p.id = projectId;
        p.platform = "dm";
        JSONObject base = JsonExt.obj(root, "staticData");
        JSONObject itemBase = base == null ? null : JsonExt.obj(base, "itemBase");
        JSONObject item = JsonExt.obj(root, "item");
        p.name = JsonExt.firstNonEmpty(JsonExt.str(itemBase, "itemName"), JsonExt.str(item, "itemName"), JsonExt.str(item, "name"), "大麦演出 " + projectId);
        String city = JsonExt.str(itemBase, "cityName");
        String venue = JsonExt.str(itemBase, "venueName");
        p.venue = !city.isEmpty() && !venue.isEmpty() ? city + " · " + venue : JsonExt.firstNonEmpty(venue, city);
        p.saleStartMs = JsonExt.timestampMs(item == null ? null : item.opt("sellStartTime"));
        JSONObject perfData = item != null && item.optJSONObject("item") != null ? item.optJSONObject("item") : item;
        JSONArray groups = perfData == null ? null : perfData.optJSONArray("performBases");
        if (groups == null && item != null) groups = item.optJSONArray("performBases");
        if (groups != null) {
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                JSONArray performs = group.optJSONArray("performs");
                if (performs == null) continue;
                for (int j = 0; j < performs.length(); j++) {
                    JSONObject perf = performs.optJSONObject(j);
                    if (perf == null) continue;
                    String id = JsonExt.str(perf, "performId");
                    if (id.matches("[1-9]\\d{0,18}")) {
                        Catalog.Screen s = new Catalog.Screen();
                        s.id = id;
                        s.name = JsonExt.firstNonEmpty(JsonExt.str(perf, "performName"), JsonExt.str(group, "name"), id);
                        p.screens.add(s);
                    }
                }
            }
        }
        return p;
    }

    public static List<Catalog.Ticket> parseDamaiTickets(String projectId, String screenId, JSONObject raw) throws TicketException {
        List<Catalog.Ticket> out = new ArrayList<>();
        JSONObject perform = raw == null ? null : raw.optJSONObject("perform");
        JSONArray skus = perform == null ? null : perform.optJSONArray("skuList");
        if (skus == null) return out;
        JSONObject basic = raw.optJSONObject("itemBasicInfo");
        String signKey = basic == null ? "" : basic.optString("t", "");
        for (int i = 0; i < skus.length(); i++) {
            JSONObject sku = skus.optJSONObject(i);
            if (sku == null) continue;
            String id = JsonExt.str(sku, "skuId");
            if (id.isEmpty()) continue;
            Catalog.Ticket t = new Catalog.Ticket();
            t.id = id;
            t.name = JsonExt.firstNonEmpty(JsonExt.str(sku, "priceName"), JsonExt.str(sku, "skuName"), "票档 " + id);
            t.priceCents = yuanToCents(sku.opt("price"));
            int limit = (int) JsonExt.num(sku, "limitQuantity");
            t.limit = limit > 0 ? Math.min(limit, 20) : 20;
            t.signKey = signKey;
            String tags = JsonExt.joinArray(sku.optJSONArray("tags"), "tagDesc");
            String label = JsonExt.firstNonEmpty(JsonExt.str(sku, "buyBtnText"), JsonExt.str(sku, "statusText"), tags);
            MonitorRules.StockState state;
            try { state = MonitorRules.damaiAvailability(raw, id); } catch (Exception e) { state = MonitorRules.StockState.UNKNOWN; }
            t.disabled = state == MonitorRules.StockState.UNAVAILABLE;
            t.disabledReason = t.disabled ? JsonExt.firstNonEmpty(label, "不可购") : "";
            out.add(t);
        }
        return out;
    }

    private static Catalog.Project loadBilibiliProject(String projectId, String credential) throws TicketException {
        BilibiliClient client = new BilibiliClient(credential);
        return parseBilibiliProject(client.getProject(Long.parseLong(projectId)), projectId);
    }

    public static Catalog.Project parseBilibiliProject(JSONObject raw, String projectId) {
        Catalog.Project p = new Catalog.Project();
        p.id = projectId;
        p.platform = "bilibili";
        p.name = JsonExt.firstNonEmpty(JsonExt.str(raw, "name", "projectName", "project_name"), "会员购活动 " + projectId);
        JSONObject venue = JsonExt.obj(raw, "venue_info", "skuVenueInfo");
        p.venue = venue == null ? JsonExt.str(raw, "venueName") : JsonExt.firstNonEmpty(JsonExt.str(venue, "name"), JsonExt.str(venue, "venueName"));
        if (raw.has("has_eticket")) p.requiresDelivery = !raw.optBoolean("has_eticket", true);
        JSONArray dates = JsonExt.arr(raw, "sales_dates", "salesDates");
        if (dates != null) {
            for (int i = 0; i < dates.length(); i++) {
                Object d = dates.opt(i);
                if (d instanceof String) p.dates.add((String) d);
                else if (d instanceof JSONObject) {
                    String ds = JsonExt.str((JSONObject) d, "date", "saleDate");
                    if (!ds.isEmpty()) p.dates.add(ds);
                }
            }
        }
        JSONArray screens = JsonExt.arr(raw, "screen_list", "screenList");
        if (screens == null) return p;
        long now = ClockSync.nowMs();
        for (int i = 0; i < screens.length(); i++) {
            JSONObject so = screens.optJSONObject(i);
            if (so == null) continue;
            Catalog.Screen s = new Catalog.Screen();
            s.id = JsonExt.str(so, "id", "screen_id", "screenId");
            if (s.id.isEmpty()) continue;
            s.name = JsonExt.firstNonEmpty(JsonExt.str(so, "name", "screen_name", "screenName", "start_time_str", "startTimeStr", "dateStr"), s.id);
            s.deliveryFeeCents = Math.max(0L, JsonExt.num(so, "expressFee", "express_fee"));
            Boolean seat = JsonExt.boolOrNull(so, "is_seat", "isSeat");
            s.requiresSeat = seat != null && seat;
            MonitorRules.StockState screenState = MonitorRules.biliState(so, now);
            s.disabled = screenState == MonitorRules.StockState.UNAVAILABLE;
            s.disabledReason = s.disabled ? biliStatusLabel(so) : "";
            JSONArray tickets = JsonExt.arr(so, "ticket_list", "ticketList");
            if (tickets != null) {
                for (int j = 0; j < tickets.length(); j++) {
                    JSONObject to = tickets.optJSONObject(j);
                    if (to == null) continue;
                    Catalog.Ticket t = new Catalog.Ticket();
                    t.id = JsonExt.str(to, "id", "sku_id", "skuId");
                    if (t.id.isEmpty()) continue;
                    t.name = JsonExt.firstNonEmpty(JsonExt.str(to, "desc", "ticket_desc", "ticketDesc", "sku_desc", "skuDesc", "sku_name", "skuName", "name"), "票档 " + t.id);
                    t.priceCents = BilibiliRules.ticketPriceCents(so, to);
                    JSONObject lim = JsonExt.obj(to, "static_limit", "staticLimit");
                    int limit = lim == null ? 0 : (int) JsonExt.num(lim, "num");
                    t.limit = limit > 0 ? Math.min(limit, 20) : 20;
                    t.saleStartMs = BilibiliRules.timestamp(firstNonNull(to.opt("sale_start"), to.opt("saleStart")));
                    MonitorRules.StockState ts = MonitorRules.biliState(to, now);
                    t.disabled = ts == MonitorRules.StockState.UNAVAILABLE;
                    t.disabledReason = t.disabled ? biliStatusLabel(to) : "";
                    s.tickets.add(t);
                }
            }
            p.screens.add(s);
        }
        return p;
    }

    private static Object firstNonNull(Object... vals) {
        for (Object v : vals) if (v != null && v != JSONObject.NULL) return v;
        return null;
    }

    private static String biliStatusLabel(JSONObject item) {
        Object flag = item.opt("sale_flag");
        if (flag == null) flag = item.opt("saleFlag");
        String label = "";
        if (flag instanceof String) label = (String) flag;
        else if (flag instanceof JSONObject) label = JsonExt.str((JSONObject) flag, "display_name", "displayName");
        Long n = JsonExt.numOrNull(item, "sale_flag_number", "saleFlagNumber");
        if (label.isEmpty() && n != null) {
            switch (n.intValue()) {
                case 1: label = "未开售"; break; case 2: label = "预售"; break; case 3: label = "停售"; break;
                case 4: label = "售罄"; break; case 5: label = "不可用"; break; case 6: label = "库存紧张"; break;
                case 7: label = "不可售"; break; case 8: label = "暂时售罄"; break; case 9: label = "无购买资格"; break;
                case 101: label = "未开始"; break; case 102: label = "已结束"; break; case 103: label = "未完成"; break;
                case 105: label = "下架"; break; case 106: label = "已取消"; break; default: break;
            }
        }
        return label.isEmpty() ? "暂不可购" : label;
    }

    private static Catalog.Project loadMaoyanProject(String projectId, String credential) throws TicketException {
        JSONObject raw = MonitorPlatformsClient.maoyanShows(projectId, credential);
        Catalog.Project p = new Catalog.Project();
        p.id = projectId;
        p.platform = "maoyan";
        p.name = JsonExt.firstNonEmpty(JsonExt.str(raw, "projectName", "showName", "name"), "猫眼演出 " + projectId);
        p.venue = JsonExt.firstNonEmpty(JsonExt.str(raw, "venueName", "venue", "address"), "");
        JSONArray shows = raw.optJSONArray("showListVO");
        if (shows != null) {
            for (int i = 0; i < shows.length(); i++) {
                JSONObject s = shows.optJSONObject(i);
                if (s == null) continue;
                String id = JsonExt.str(s, "showId");
                if (!MonitorRules.validOpaqueId(id)) continue;
                Catalog.Screen screen = new Catalog.Screen();
                screen.id = id;
                screen.name = JsonExt.firstNonEmpty(JsonExt.str(s, "showName"), id);
                p.screens.add(screen);
            }
        }
        return p;
    }

    public static List<Catalog.Ticket> parseMaoyanTickets(JSONObject raw) {
        List<Catalog.Ticket> out = new ArrayList<>();
        JSONArray arr = raw == null ? null : raw.optJSONArray("ticketsVO");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = JsonExt.str(o, "ticketId");
            if (!MonitorRules.validOpaqueId(id)) continue;
            Catalog.Ticket t = new Catalog.Ticket();
            t.id = id;
            JSONObject priceObj = JsonExt.obj(o, "ticketPriceVO");
            Object price = priceObj == null ? firstNonNull(o.opt("ticketPrice"), o.opt("price")) : firstNonNull(priceObj.opt("sellPrice"), priceObj.opt("ticketPrice"));
            t.priceCents = yuanToCents(price);
            t.name = JsonExt.firstNonEmpty(JsonExt.str(o, "ticketName", "description", "name"), t.priceCents > 0 ? t.priceText() : id);
            t.limit = 20;
            MonitorRules.StockState state = MonitorRules.maoyanState(o);
            t.disabled = state == MonitorRules.StockState.UNAVAILABLE;
            t.disabledReason = t.disabled ? JsonExt.firstNonEmpty(JsonExt.str(o, "statusText", "saleStatusText", "buttonText"), "暂不可购") : "";
            out.add(t);
        }
        return out;
    }

    private static Catalog.Project loadFenwandaoProject(String projectId, String credential) throws TicketException {
        JSONObject raw = MonitorPlatformsClient.fenwandaoPerforms(projectId, credential);
        Catalog.Project p = new Catalog.Project();
        p.id = projectId;
        p.platform = "fenwandao";
        p.name = JsonExt.firstNonEmpty(JsonExt.str(raw, "projectName", "showName", "name"), "纷玩岛演出 " + projectId);
        p.venue = JsonExt.firstNonEmpty(JsonExt.str(raw, "venueName", "venue", "address"), "");
        for (JSONObject s : MonitorRules.fenwandaoScreens(raw)) {
            String id = JsonExt.str(s, "id");
            if (!MonitorRules.validOpaqueId(id)) continue;
            Catalog.Screen screen = new Catalog.Screen();
            screen.id = id;
            screen.name = JsonExt.firstNonEmpty(JsonExt.str(s, "name"), id);
            screen.disabled = MonitorRules.fenwandaoState(s, null) == MonitorRules.StockState.UNAVAILABLE;
            p.screens.add(screen);
        }
        return p;
    }

    public static List<Catalog.Ticket> parseFenwandaoTickets(JSONObject raw, String screenId) throws TicketException {
        List<Catalog.Ticket> out = new ArrayList<>();
        JSONObject screen = null;
        for (JSONObject s : MonitorRules.fenwandaoScreens(raw)) if (JsonExt.str(s, "id").equals(screenId)) { screen = s; break; }
        if (screen == null) return out;
        JSONArray plans = screen.optJSONArray("seatPlans");
        if (plans == null) return out;
        for (int i = 0; i < plans.length(); i++) {
            JSONObject o = plans.optJSONObject(i);
            if (o == null) continue;
            String id = JsonExt.str(o, "seatPlanId");
            if (!MonitorRules.validOpaqueId(id)) continue;
            Catalog.Ticket t = new Catalog.Ticket();
            t.id = id;
            t.name = JsonExt.firstNonEmpty(JsonExt.str(o, "seatPlanName"), id);
            t.priceCents = yuanToCents(firstNonNull(o.opt("seatPlanPrice"), o.opt("price"), o.opt("originalPrice"), o.opt("seatPlanPrice")));
            t.limit = 20;
            MonitorRules.StockState state = MonitorRules.fenwandaoState(o, null);
            t.disabled = state == MonitorRules.StockState.UNAVAILABLE;
            t.disabledReason = t.disabled ? JsonExt.firstNonEmpty(JsonExt.str(o, "statusText", "buttonText", "buyBtnText"), "暂不可购") : "";
            out.add(t);
        }
        return out;
    }

    private static JSONObject findSession(JSONObject data, String screenId) {
        JSONArray sessions = data == null ? null : data.optJSONArray("sessionVOs");
        if (sessions == null) return null;
        for (int i = 0; i < sessions.length(); i++) {
            JSONObject s = sessions.optJSONObject(i);
            if (s != null && JsonExt.str(s, "bizShowSessionId").equals(screenId)) return s;
        }
        return null;
    }

    private static Catalog.Project loadPxqProject(String projectId, String credential) throws TicketException {
        JSONObject sessions = MonitorPlatformsClient.pxqSessions(projectId, credential);
        JSONObject stat = sessions.optJSONObject("static");
        Catalog.Project p = new Catalog.Project();
        p.id = projectId;
        p.platform = "piaoxingqiu";
        p.name = JsonExt.firstNonEmpty(JsonExt.str(stat, "showName", "projectName", "name"), "票星球演出 " + projectId);
        p.venue = JsonExt.firstNonEmpty(JsonExt.str(stat, "venueName", "venue", "address"), "");
        JSONArray arr = stat == null ? null : stat.optJSONArray("sessionVOs");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = JsonExt.str(o, "bizShowSessionId");
                if (!MonitorRules.validOpaqueId(id)) continue;
                Catalog.Screen s = new Catalog.Screen();
                s.id = id;
                s.name = JsonExt.firstNonEmpty(JsonExt.str(o, "sessionName"), id);
                p.screens.add(s);
            }
        }
        return p;
    }

    public static List<Catalog.Ticket> parsePxqTickets(JSONObject inventory, JSONObject session) {
        List<Catalog.Ticket> out = new ArrayList<>();
        JSONArray arr = inventory == null ? null : inventory.optJSONArray("seatPlans");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = JsonExt.str(o, "seatPlanId");
            if (!MonitorRules.validOpaqueId(id)) continue;
            Catalog.Ticket t = new Catalog.Ticket();
            t.id = id;
            t.name = JsonExt.firstNonEmpty(JsonExt.str(o, "seatPlanName"), id);
            t.priceCents = yuanToCents(firstNonNull(o.opt("originalPrice"), o.opt("price"), o.opt("seatPlanPrice")));
            t.limit = 20;
            MonitorRules.PxqResult r = MonitorRules.pxqStatus(o, session);
            t.disabledReason = r.label;
            t.disabled = r.state == MonitorRules.StockState.UNAVAILABLE;
            out.add(t);
        }
        return out;
    }

    // ------------------------------------------------------------------ helpers

    public static long yuanToCents(Object value) {
        if (value == null || value == JSONObject.NULL) return 0;
        try {
            double d = value instanceof Number ? ((Number) value).doubleValue() : Double.parseDouble(String.valueOf(value).trim());
            if (!Double.isFinite(d) || d < 0 || d > 900_000_000D) return 0;
            return Math.round(d * 100D);
        } catch (Exception e) {
            return 0;
        }
    }

    /** Chooses the best ticket index for the user's preference, budget and explicit price order. */
    public static int recommendTicketIndex(List<Catalog.Ticket> tickets, TaskConfig cfg, boolean monitorMode) {
        if (tickets == null || tickets.isEmpty()) return 0;
        String mode;
        if ("auto".equals(cfg.preferenceMode)) {
            com.helmd.oneticket.core.PreferenceClassifier.Result r = com.helmd.oneticket.core.PreferenceClassifier.classify(cfg.preferenceText);
            mode = r == null ? com.helmd.oneticket.core.PreferenceClassifier.SAVER : r.mode;
        } else if ("saver".equals(cfg.preferenceMode) || "middle".equals(cfg.preferenceMode) || "close".equals(cfg.preferenceMode)) {
            mode = cfg.preferenceMode;
        } else {
            mode = "manual";
        }
        List<Integer> explicit = new ArrayList<>();
        try { explicit = Planner.parsePrices(cfg.priceOrder); } catch (Exception ignored) {}
        List<Integer> rates = new ArrayList<>();
        for (Catalog.Ticket t : tickets) {
            if (monitorMode || !t.disabled) {
                if (t.priceCents > 0 && t.priceCents % 100 == 0) rates.add((int) (t.priceCents / 100));
            }
        }
        List<Integer> ranked;
        try {
            if ("manual".equals(mode)) {
                ranked = new ArrayList<>();
                for (Integer p : explicit) if (rates.contains(p) && !ranked.contains(p)) ranked.add(p);
                for (Integer p : rates) if (!ranked.contains(p)) ranked.add(p);
            } else {
                ranked = Planner.rankWithOrder(rates, explicit, Math.max(1, cfg.count), cfg.budgetYuan, mode, cfg.limit);
            }
        } catch (Exception e) {
            return 0;
        }
        if (ranked.isEmpty()) return 0;
        int wantedYuan = ranked.get(0);
        for (int i = 0; i < tickets.size(); i++) {
            Catalog.Ticket t = tickets.get(i);
            if ((monitorMode || !t.disabled) && t.priceCents == wantedYuan * 100L) return i;
        }
        return 0;
    }
}
