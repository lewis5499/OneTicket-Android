package com.helmd.oneticket.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Port of damaihelper/site/strategy.mjs: a tiny, auditable nearest-neighbour classifier
 * over character unigrams and bigrams. It never invents a preference when confidence is low.
 */
public final class PreferenceClassifier {
    public static final String SAVER = "saver";
    public static final String CLOSE = "close";
    public static final String MIDDLE = "middle";

    public static final class Result {
        public final String mode;
        public final String label;
        public final double score;
        public final double margin;
        public final String matchedLine;

        Result(String mode, String label, double score, double margin, String matchedLine) {
            this.mode = mode;
            this.label = label;
            this.score = score;
            this.margin = margin;
            this.matchedLine = matchedLine;
        }
    }

    private static final Map<String, String[]> CORPUS = new HashMap<>();
    static {
        CORPUS.put(SAVER, new String[]{"能省则省","想少花钱","越便宜越好","先抢最低票价","优先低价","学生党预算有限","能进场就行","便宜的优先","陪朋友看省点钱","最便宜的票","不想花太多","不在乎位置","只求入场"});
        CORPUS.put(CLOSE, new String[]{"想离舞台近一点","想看清表情","内场优先","越靠前越好","要前排","近距离看现场","想靠近舞台","预算内选最高档","想坐前面","喜欢内场","前区优先","想看得清楚","优先高价票"});
        CORPUS.put(MIDDLE, new String[]{"优先看台","要性价比","不要太贵也不要太远","喜欢中间档","兼顾价格和体验","平衡一点","中档优先","不要内场","想看全景","预算留点余地","别太靠前","看台就好","不要最便宜的"});
    }

    private PreferenceClassifier() {}

    public static String label(String mode) {
        if (SAVER.equals(mode)) return "低价优先";
        if (CLOSE.equals(mode)) return "高档优先";
        if (MIDDLE.equals(mode)) return "中档优先";
        return "手动/指定顺序";
    }

    private static Map<String, Double> vector(String text) {
        String s = text == null ? "" : text.replaceAll("[^\\u4e00-\\u9fff]", "");
        Map<String, Double> v = new HashMap<>();
        for (int i = 0; i < s.length(); i++) {
            v.put(String.valueOf(s.charAt(i)), 1.0);
            if (i > 0) v.put(s.substring(i - 1, i + 1), 2.0);
        }
        double norm = 0;
        for (double w : v.values()) norm += w * w;
        norm = Math.sqrt(norm);
        if (norm == 0) return v;
        for (Map.Entry<String, Double> e : v.entrySet()) e.setValue(e.getValue() / norm);
        return v;
    }

    /** Returns null when the input is ambiguous, mirroring the 0.26 score / 0.035 margin gate. */
    public static Result classify(String text) {
        Map<String, Double> input = vector(text);
        if (input.isEmpty()) return null;
        List<Result> all = new ArrayList<>();
        for (Map.Entry<String, String[]> group : CORPUS.entrySet()) {
            for (String line : group.getValue()) {
                Map<String, Double> v = vector(line);
                double score = 0;
                for (Map.Entry<String, Double> e : v.entrySet()) {
                    Double iw = input.get(e.getKey());
                    if (iw != null) score += e.getValue() * iw;
                }
                all.add(new Result(group.getKey(), line, score, 0, line));
            }
        }
        java.util.Collections.sort(all, (a, b) -> Double.compare(b.score, a.score));
        Result best = all.get(0);
        double alt = 0;
        for (Result r : all) {
            if (!r.mode.equals(best.mode)) {
                alt = r.score;
                break;
            }
        }
        double margin = best.score - alt;
        if (best.score < 0.26 || margin < 0.035) return null;
        return new Result(best.mode, best.matchedLine, best.score, margin, best.matchedLine);
    }
}
