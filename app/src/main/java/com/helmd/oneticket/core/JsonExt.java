package com.helmd.oneticket.core;

import org.json.JSONArray;
import org.json.JSONObject;

/** Null-tolerant helpers; every parser accepts camelCase and snake_case API variants. */
public final class JsonExt {
    private JsonExt() {}

    public static JSONObject obj(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof JSONObject) return (JSONObject) v;
        }
        return null;
    }

    public static JSONArray arr(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof JSONArray) return (JSONArray) v;
        }
        return null;
    }

    public static String str(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            Object v = o.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            if (v instanceof String) {
                String s = (String) v;
                if (!s.isEmpty()) return s;
            } else if (v instanceof Number || v instanceof Boolean) {
                return String.valueOf(v);
            }
        }
        return "";
    }

    public static String firstNonEmpty(String... values) {
        if (values == null) return "";
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v;
        }
        return "";
    }

    public static long num(JSONObject o, String... keys) {
        if (o == null) return 0;
        for (String k : keys) {
            Object v = o.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            if (v instanceof Number) return ((Number) v).longValue();
            if (v instanceof Boolean) return ((Boolean) v) ? 1 : 0;
            if (v instanceof String) {
                try {
                    String s = ((String) v).trim();
                    if (!s.isEmpty()) return (long) Double.parseDouble(s);
                } catch (NumberFormatException ignored) {
                    // try next key
                }
            }
        }
        return 0;
    }

    /** Returns null when the field is absent or not numeric, so "unknown" stays distinguishable from 0. */
    public static Long numOrNull(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            if (!o.has(k) || o.opt(k) == null || o.opt(k) == JSONObject.NULL) continue;
            Object v = o.opt(k);
            if (v instanceof Number) return ((Number) v).longValue();
            if (v instanceof Boolean) return ((Boolean) v) ? 1L : 0L;
            if (v instanceof String) {
                try {
                    String s = ((String) v).trim();
                    if (!s.isEmpty()) return (long) Double.parseDouble(s);
                } catch (NumberFormatException ignored) {
                    // try next key
                }
            }
        }
        return null;
    }

    public static Boolean boolOrNull(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            Object v = o.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            if (v instanceof Boolean) return (Boolean) v;
            if (v instanceof Number) return ((Number) v).intValue() != 0;
            if (v instanceof String) {
                String s = ((String) v).trim().toLowerCase(java.util.Locale.ROOT);
                if (s.equals("true") || s.equals("1")) return true;
                if (s.equals("false") || s.equals("0")) return false;
            }
        }
        return null;
    }

    public static String cookieValue(String cookie, String key) {
        if (cookie == null) return "";
        for (String part : cookie.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).trim().equals(key)) {
                return p.substring(eq + 1).trim();
            }
        }
        return "";
    }

    public static JSONObject parseObject(String raw) {
        if (raw == null) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static JSONArray parseArray(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONArray();
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static String joinArray(JSONArray array, String key) {
        if (array == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            String v = o.optString(key, "");
            if (!v.isEmpty()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(v);
            }
        }
        return sb.toString();
    }

    public static long timestampMs(Object value) {
        if (value == null || value == JSONObject.NULL) return 0;
        long n;
        if (value instanceof Number) {
            n = ((Number) value).longValue();
        } else {
            try {
                n = Long.parseLong(String.valueOf(value).trim());
            } catch (Exception e) {
                return 0;
            }
        }
        if (n <= 0) return 0;
        return n < 100_000_000_000L ? n * 1000L : n;
    }
}
