package com.finrecon.core.ingest;

import com.finrecon.core.model.CanonicalField;
import com.finrecon.core.normalize.Similarity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Suggests which file column maps to which canonical field.
 * Signals, strongest first: organisation-learned synonyms (from past corrections), exact built-in synonym,
 * synonym contained in header, fuzzy similarity. Each canonical field is assigned to at most one column.
 */
public final class FieldMapper {

    public record Suggestion(Map<CanonicalField, String> mapping, Map<CanonicalField, Double> confidence,
                             double overallConfidence, List<String> missing, List<String> unmappedHeaders) {

        public boolean isComplete() {
            return missing.isEmpty();
        }
    }

    private FieldMapper() {
    }

    public static String normalizeHeader(String h) {
        if (h == null) {
            return "";
        }
        return h.toLowerCase(Locale.ROOT)
                .replaceAll("\\(.*?\\)", " ")       // "Amount (INR)" -> "amount"
                .replaceAll("[^a-z0-9]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    /** Stable fingerprint of a header layout, used to recognise "the same kind of file" next time. */
    public static String headerFingerprint(List<String> headers) {
        TreeSet<String> sorted = new TreeSet<>();
        for (String h : headers) {
            String n = normalizeHeader(h);
            if (!n.isEmpty() && !n.startsWith("column ")) {
                sorted.add(n);
            }
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(String.join("|", sorted).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @param headers  column headers of the file
     * @param learned  organisation-specific normalized header -> field, learned from confirmed mappings
     */
    public static Suggestion suggest(List<String> headers, Map<String, CanonicalField> learned) {
        record Candidate(CanonicalField field, String header, double score) {
        }
        List<Candidate> candidates = new ArrayList<>();
        for (String header : headers) {
            String n = normalizeHeader(header);
            if (n.isEmpty()) {
                continue;
            }
            for (CanonicalField field : CanonicalField.values()) {
                double score = scoreHeader(n, field);
                if (learned != null && learned.get(n) == field) {
                    score = 1.0;
                }
                if (score >= 0.6) {
                    candidates.add(new Candidate(field, header, score));
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(c -> c.field().ordinal()));

        Map<CanonicalField, String> mapping = new EnumMap<>(CanonicalField.class);
        Map<CanonicalField, Double> confidence = new EnumMap<>(CanonicalField.class);
        Map<String, CanonicalField> usedHeaders = new LinkedHashMap<>();
        for (Candidate c : candidates) {
            if (mapping.containsKey(c.field()) || usedHeaders.containsKey(c.header())) {
                continue;
            }
            mapping.put(c.field(), c.header());
            confidence.put(c.field(), c.score());
            usedHeaders.put(c.header(), c.field());
        }
        // A separate debit/credit pair beats a generic "amount" that is really a running balance or total.
        if (mapping.containsKey(CanonicalField.DEBIT) && mapping.containsKey(CanonicalField.CREDIT)
                && mapping.containsKey(CanonicalField.AMOUNT)
                && confidence.get(CanonicalField.AMOUNT) < 1.0) {
            usedHeaders.remove(mapping.remove(CanonicalField.AMOUNT));
            confidence.remove(CanonicalField.AMOUNT);
        }
        if (!mapping.containsKey(CanonicalField.TXN_DATE) && mapping.containsKey(CanonicalField.VALUE_DATE)) {
            mapping.put(CanonicalField.TXN_DATE, mapping.remove(CanonicalField.VALUE_DATE));
            confidence.put(CanonicalField.TXN_DATE, confidence.remove(CanonicalField.VALUE_DATE) * 0.9);
            usedHeaders.put(mapping.get(CanonicalField.TXN_DATE), CanonicalField.TXN_DATE);
        }
        List<String> missing = missingFields(mapping);
        List<String> unmapped = new ArrayList<>();
        for (String h : headers) {
            if (!usedHeaders.containsKey(h)) {
                unmapped.add(h);
            }
        }
        double overall = overallConfidence(mapping, confidence, missing);
        return new Suggestion(mapping, confidence, overall, missing, unmapped);
    }

    public static List<String> missingFields(Map<CanonicalField, String> mapping) {
        List<String> missing = new ArrayList<>();
        if (!mapping.containsKey(CanonicalField.TXN_DATE)) {
            missing.add("TXN_DATE");
        }
        boolean hasAmount = mapping.containsKey(CanonicalField.AMOUNT)
                || mapping.containsKey(CanonicalField.DEBIT) || mapping.containsKey(CanonicalField.CREDIT);
        if (!hasAmount) {
            missing.add("AMOUNT (or DEBIT/CREDIT)");
        }
        return missing;
    }

    static double scoreHeader(String normalizedHeader, CanonicalField field) {
        double best = 0;
        for (String syn : field.synonyms()) {
            String s = normalizeHeader(syn);
            if (normalizedHeader.equals(s)) {
                return 1.0;
            }
            double score = 0;
            if (s.length() >= 3 && (" " + normalizedHeader + " ").contains(" " + s + " ")) {
                // "txn posting date" contains "posting date"; longer synonym = more specific = more confident
                score = 0.7 + Math.min(0.2, s.length() / 100.0);
            } else {
                double jw = Similarity.jaroWinkler(normalizedHeader, s);
                if (jw >= 0.92) {
                    score = 0.65;
                }
            }
            best = Math.max(best, score);
        }
        return best;
    }

    private static double overallConfidence(Map<CanonicalField, String> mapping,
                                            Map<CanonicalField, Double> confidence, List<String> missing) {
        if (!missing.isEmpty()) {
            return 0;
        }
        double date = confidence.getOrDefault(CanonicalField.TXN_DATE, 0.0);
        double amount = Math.max(confidence.getOrDefault(CanonicalField.AMOUNT, 0.0),
                Math.min(confidence.getOrDefault(CanonicalField.DEBIT, 0.0),
                        confidence.getOrDefault(CanonicalField.CREDIT, 0.0)));
        if (!mapping.containsKey(CanonicalField.AMOUNT)) {
            amount = Math.max(amount, Math.max(confidence.getOrDefault(CanonicalField.DEBIT, 0.0),
                    confidence.getOrDefault(CanonicalField.CREDIT, 0.0)) * 0.9);
        }
        boolean hasText = mapping.containsKey(CanonicalField.DESCRIPTION) || mapping.containsKey(CanonicalField.COUNTERPARTY);
        return Math.min(date, amount) * (hasText ? 1.0 : 0.85);
    }
}
