package com.helmd.oneticket.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Pure ticket-priority planner, extracted from damaihelper's strategy.js and hardened. */
public final class Planner {
    private Planner() {}

    public static List<Integer> parsePriority(String value) {
        if (value == null) return new ArrayList<>();
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return new ArrayList<>();
        String[] parts = trimmed.split("[\\s,，、;；]+");
        LinkedHashSet<Integer> out = new LinkedHashSet<>();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!p.matches("[1-9]\\d?")) {
                throw new IllegalArgumentException("优先级必须是 1–99 的整数序号");
            }
            out.add(Integer.parseInt(p));
        }
        return new ArrayList<>(out);
    }

    public static List<Integer> parsePrices(String value) {
        if (value == null) return new ArrayList<>();
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return new ArrayList<>();
        LinkedHashSet<Integer> out = new LinkedHashSet<>();
        for (String p : trimmed.split("[\\s,，、;；¥￥元]+")) {
            if (p.isEmpty()) continue;
            if (!p.matches("\\d{1,5}")) throw new IllegalArgumentException("票档价格必须是整元数字");
            int n = Integer.parseInt(p);
            if (n < 1 || n > 99999) throw new IllegalArgumentException("票档价格超出范围");
            out.add(n);
        }
        return new ArrayList<>(out);
    }

    /**
     * Ranks distinct integer yuan prices. budgetYuan <= 0 means no budget cap.
     * saver: low to high; close: high to low; middle: closest to median, ties lower first.
     */
    public static List<Integer> rank(List<Integer> rates, int count, long budgetYuan, String mode, List<Integer> sold, int limit) {
        if (count < 1 || count > 20) throw new IllegalArgumentException("购买张数必须在 1–20 之间");
        if (limit > 0 && count > limit) throw new IllegalArgumentException("超出每单限购 " + limit + " 张，请减少张数");
        LinkedHashSet<Integer> set = new LinkedHashSet<>();
        if (rates != null) {
            for (Integer r : rates) {
                if (r == null || r < 1 || r > 99999) throw new IllegalArgumentException("票档价格无效");
                set.add(r);
            }
        }
        if (set.isEmpty()) return new ArrayList<>();
        if (set.size() > 8) throw new IllegalArgumentException("票档超过 8 个，请填写价格顺序手动指定");
        List<Integer> tiers = new ArrayList<>(set);
        Collections.sort(tiers);
        int mid = tiers.get((tiers.size() - 1) / 2);
        Set<Integer> soldSet = sold == null ? Collections.emptySet() : new LinkedHashSet<>(sold);
        List<Integer> result = new ArrayList<>();
        for (Integer price : tiers) {
            if (soldSet.contains(price)) continue;
            if (budgetYuan > 0 && (long) price * count > budgetYuan) continue;
            result.add(price);
        }
        final String m = mode == null ? PreferenceClassifier.SAVER : mode;
        java.util.Collections.sort(result, (a, b) -> {
            int compare;
            if (PreferenceClassifier.SAVER.equals(m)) compare = Integer.compare(a, b);
            else if (PreferenceClassifier.CLOSE.equals(m)) compare = Integer.compare(b, a);
            else if (PreferenceClassifier.MIDDLE.equals(m)) {
                compare = Integer.compare(Math.abs(a - mid), Math.abs(b - mid));
                if (compare == 0) compare = Integer.compare(a, b);
            } else compare = Integer.compare(a, b);
            return compare;
        });
        return result;
    }

    /** Explicit price order first; remaining tiers appended by the selected fallback direction. */
    public static List<Integer> rankWithOrder(List<Integer> rates, List<Integer> explicitOrder, int count, long budgetYuan, String mode, int limit) {
        List<Integer> base = rank(rates, count, budgetYuan, mode, null, limit);
        List<Integer> out = new ArrayList<>();
        if (explicitOrder != null) {
            for (Integer p : explicitOrder) {
                if (base.contains(p) && !out.contains(p)) out.add(p);
            }
        }
        for (Integer p : base) if (!out.contains(p)) out.add(p);
        return out;
    }
}
