package com.finrecon.core.learn;

import com.finrecon.core.normalize.TextNormalizer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Multinomial Naive Bayes over description/counterparty tokens, trained incrementally from the categories users
 * assign. Small, explainable, and good enough to auto-categorise recurring spend after a handful of examples.
 * Predictions below {@link #MIN_CONFIDENCE} are not applied — an empty category is better than a wrong one.
 */
public final class CategoryClassifier {

    public static final double MIN_CONFIDENCE = 0.6;
    public static final int MIN_EXAMPLES = 3;

    public record Prediction(String category, double confidence, List<String> topTokens) {
    }

    /** token -> category -> count */
    private final Map<String, Map<String, Integer>> tokenCounts;
    /** category -> number of training documents */
    private final Map<String, Integer> docCounts;

    public CategoryClassifier(Map<String, Map<String, Integer>> tokenCounts, Map<String, Integer> docCounts) {
        this.tokenCounts = tokenCounts;
        this.docCounts = docCounts;
    }

    public static Set<String> features(String normalizedCounterparty, String normalizedDescription) {
        Set<String> out = new LinkedHashSet<>();
        for (String t : TextNormalizer.tokens(normalizedCounterparty)) {
            out.add("cp:" + t);
        }
        for (String t : TextNormalizer.tokens(normalizedDescription)) {
            if (t.length() >= 3) {
                out.add(t);
            }
        }
        return out;
    }

    public Prediction predict(Set<String> features) {
        int totalDocs = docCounts.values().stream().mapToInt(Integer::intValue).sum();
        if (totalDocs < MIN_EXAMPLES || features.isEmpty()) {
            return null;
        }
        Map<String, Integer> tokensPerCategory = new HashMap<>();
        for (Map<String, Integer> byCat : tokenCounts.values()) {
            byCat.forEach((cat, n) -> tokensPerCategory.merge(cat, n, Integer::sum));
        }
        int vocab = Math.max(1, tokenCounts.size());
        Map<String, Double> logProb = new HashMap<>();
        boolean anyKnown = false;
        for (String cat : docCounts.keySet()) {
            double lp = Math.log((double) docCounts.get(cat) / totalDocs);
            int catTokens = tokensPerCategory.getOrDefault(cat, 0);
            for (String f : features) {
                Map<String, Integer> byCat = tokenCounts.get(f);
                if (byCat == null) {
                    continue; // unseen token carries no evidence
                }
                anyKnown = true;
                int n = byCat.getOrDefault(cat, 0);
                lp += Math.log((n + 1.0) / (catTokens + vocab));
            }
            logProb.put(cat, lp);
        }
        if (!anyKnown) {
            return null;
        }
        // softmax for a calibrated-ish confidence
        double max = logProb.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        double sum = 0;
        String best = null;
        double bestP = -1;
        for (Map.Entry<String, Double> e : logProb.entrySet()) {
            double p = Math.exp(e.getValue() - max);
            sum += p;
            if (p > bestP) {
                bestP = p;
                best = e.getKey();
            }
        }
        double confidence = bestP / sum;
        List<String> top = new ArrayList<>();
        for (String f : features) {
            Map<String, Integer> byCat = tokenCounts.get(f);
            if (byCat != null && byCat.getOrDefault(best, 0) > 0 && top.size() < 3) {
                top.add(f);
            }
        }
        return new Prediction(best, Math.round(confidence * 100) / 100.0, top);
    }
}
