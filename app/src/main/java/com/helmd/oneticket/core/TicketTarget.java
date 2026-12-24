package com.helmd.oneticket.core;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsing only. Never guess a currency, price range or date from a partial number. */
public final class TicketTarget {
    private static final Pattern MONEY = Pattern.compile(
            "(?:[¥￥]\\s*([0-9]{1,9}(?:\\.[0-9]{1,2})?)(?:\\s*元)?(?![0-9.,])|(?<![0-9.,])([0-9]{1,9}(?:\\.[0-9]{1,2})?)\\s*元)");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,9}(?:\\.[0-9]{1,2})?");
    private TicketTarget() {}

    public static boolean validDay(String value) {
        if (value == null || value.length()!=10 || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return false;
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        f.setLenient(false);
        try { return f.parse(value) != null; } catch (Exception e) { return false; }
    }

    public static String normalized(String text) {
        return text == null ? "" : text.replace('￥','¥').replace('\u00a0',' ').trim();
    }

    public static boolean validChoices(String raw) {
        if (raw == null || raw.isEmpty()) return true;
        Set<String> unique = new HashSet<>();
        for (String part : raw.split("\\|",-1)) {
            String label = normalized(part);
            if (label.isEmpty() || !unique.add(label)) return false;
        }
        return true;
    }

    public static boolean allPriced(String choices) {
        for (String label : choices.split("\\|",-1)) if (cents(label) <= 0) return false;
        return true;
    }

    public static long cents(String raw) {
        String t = normalized(raw);
        if (t.contains("起") || t.contains("~") || t.contains("至") || t.contains("～")
                || t.contains("-") || t.contains("折") || t.contains("减") || t.contains("定金")
                || t.contains("尾款") || t.contains("押金") || t.contains("原价")) return -1;
        String value;
        if (NUMBER.matcher(t).matches()) value = t;
        else {
            Matcher m = MONEY.matcher(t);
            if (!m.find()) return -1;
            value = m.group(1) != null ? m.group(1) : m.group(2);
            if (m.find()) return -1;
        }
        try { return new BigDecimal(value).movePointRight(2).longValueExact(); }
        catch (ArithmeticException | NumberFormatException bad) { return -1; }
    }

    public static boolean matches(String wanted, String actual, boolean price) {
        String a = normalized(wanted), b = normalized(actual);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        if (!price || !(NUMBER.matcher(a).matches() || MONEY.matcher(a).matches())) return false;
        long amount = cents(a);
        return amount > 0 && amount == cents(b);
    }

    public static boolean accepts(String choices, String actual, boolean price) {
        for (String choice : choices.split("\\|")) if (matches(choice, actual, price)) return true;
        return false;
    }
}
