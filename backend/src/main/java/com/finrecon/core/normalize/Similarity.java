package com.finrecon.core.normalize;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** String similarity helpers used by mapping, duplicate detection and matching. All return 0..1. */
public final class Similarity {

    private Similarity() {
    }

    public static double jaroWinkler(String s1, String s2) {
        if (s1 == null || s2 == null) {
            return 0;
        }
        if (s1.equals(s2)) {
            return s1.isEmpty() ? 0 : 1;
        }
        int len1 = s1.length();
        int len2 = s2.length();
        if (len1 == 0 || len2 == 0) {
            return 0;
        }
        int matchDistance = Math.max(0, Math.max(len1, len2) / 2 - 1);
        boolean[] m1 = new boolean[len1];
        boolean[] m2 = new boolean[len2];
        int matches = 0;
        for (int i = 0; i < len1; i++) {
            int start = Math.max(0, i - matchDistance);
            int end = Math.min(i + matchDistance + 1, len2);
            for (int j = start; j < end; j++) {
                if (!m2[j] && s1.charAt(i) == s2.charAt(j)) {
                    m1[i] = true;
                    m2[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) {
            return 0;
        }
        int t = 0;
        int k = 0;
        for (int i = 0; i < len1; i++) {
            if (m1[i]) {
                while (!m2[k]) {
                    k++;
                }
                if (s1.charAt(i) != s2.charAt(k)) {
                    t++;
                }
                k++;
            }
        }
        double m = matches;
        double jaro = (m / len1 + m / len2 + (m - t / 2.0) / m) / 3.0;
        int prefix = 0;
        for (int i = 0; i < Math.min(4, Math.min(len1, len2)); i++) {
            if (s1.charAt(i) == s2.charAt(i)) {
                prefix++;
            } else {
                break;
            }
        }
        return jaro + prefix * 0.1 * (1 - jaro);
    }

    public static double tokenJaccard(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        Set<String> sa = new HashSet<>(a);
        Set<String> sb = new HashSet<>(b);
        Set<String> inter = new HashSet<>(sa);
        inter.retainAll(sb);
        Set<String> union = new HashSet<>(sa);
        union.addAll(sb);
        return (double) inter.size() / union.size();
    }

    /**
     * Similarity of two normalized names. Takes the best of character-level (typos, truncation) and
     * token-level (word order, extra words) similarity, plus containment ("AMAZON" inside "AMAZON SELLER SERVICES").
     */
    public static double names(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return 0;
        }
        if (a.equals(b)) {
            return 1;
        }
        double jw = jaroWinkler(a, b);
        List<String> ta = TextNormalizer.tokens(a);
        List<String> tb = TextNormalizer.tokens(b);
        double jac = tokenJaccard(ta, tb);
        double containment = 0;
        String shorter = a.length() <= b.length() ? a : b;
        String longer = a.length() <= b.length() ? b : a;
        if (shorter.length() >= 4 && (" " + longer + " ").contains(" " + shorter + " ")) {
            containment = 0.9;
        } else if (!ta.isEmpty() && !tb.isEmpty() && ta.get(0).length() >= 4 && ta.get(0).equals(tb.get(0))) {
            containment = 0.85; // same leading word: "SWIGGY" vs "SWIGGY INSTAMART"
        }
        return Math.max(jw * 0.95, Math.max(jac, containment));
    }
}
