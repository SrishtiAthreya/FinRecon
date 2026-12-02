package com.finrecon.core.dedup;

import com.finrecon.core.model.Direction;
import com.finrecon.core.normalize.Similarity;
import com.finrecon.core.normalize.TextNormalizer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Fuzzy duplicate detection for records that are not byte-identical but are very likely the same transaction
 * seen twice from the same source (e.g. a re-export where the narration was truncated differently, or the
 * posting date moved by a day). Suspects are flagged for review, never silently dropped.
 */
public final class DuplicateScorer {

    public record Candidate(long id, LocalDate date, BigDecimal amount, Direction direction, String currency,
                            String reference, String normalizedCounterparty, String normalizedDescription,
                            Set<String> refTokens) {
    }

    public record Verdict(double score, List<String> reasons) {
    }

    private DuplicateScorer() {
    }

    /**
     * Hard requirements: same direction, same currency, same amount, dates within the window.
     * Then weighted evidence: reference agreement, date closeness, counterparty and description similarity.
     * Conflicting strong references prove they are different transactions (score 0).
     */
    public static Verdict score(Candidate a, Candidate b, int windowDays) {
        List<String> reasons = new ArrayList<>();
        if (a.direction() != b.direction() || !Objects.equals(a.currency(), b.currency())
                || a.amount().compareTo(b.amount()) != 0) {
            return new Verdict(0, List.of("amount/direction/currency differ"));
        }
        long days = Math.abs(ChronoUnit.DAYS.between(a.date(), b.date()));
        if (days > windowDays) {
            return new Verdict(0, List.of("dates too far apart"));
        }
        String ra = TextNormalizer.compactRef(a.reference());
        String rb = TextNormalizer.compactRef(b.reference());
        if (ra != null && rb != null && ra.length() >= 6 && rb.length() >= 6) {
            if (ra.equals(rb)) {
                return new Verdict(0.99, List.of("same amount and same reference " + ra));
            }
            return new Verdict(0, List.of("different references"));
        }
        double dateScore = 1.0 - (double) days / (windowDays + 1);
        double cp = Similarity.names(a.normalizedCounterparty(), b.normalizedCounterparty());
        double desc = Similarity.names(a.normalizedDescription(), b.normalizedDescription());
        boolean sharedToken = a.refTokens() != null && b.refTokens() != null
                && a.refTokens().stream().anyMatch(b.refTokens()::contains);
        double text = Math.max(cp, desc);
        double score = 0.35 + 0.25 * dateScore + 0.40 * text;
        if (sharedToken) {
            score = Math.min(0.99, score + 0.1);
            reasons.add("shared reference token");
        }
        reasons.add("same amount " + a.amount().toPlainString());
        reasons.add(days == 0 ? "same date" : days + " day(s) apart");
        reasons.add(String.format("text similarity %.0f%%", text * 100));
        return new Verdict(Math.round(score * 100) / 100.0, reasons);
    }
}
