package com.finrecon.core.match;

import java.math.BigDecimal;
import java.util.function.BiPredicate;

/**
 * Business rules for matching. All tolerances are inclusive.
 *
 * @param dateToleranceDays   max days between the two sides (bank posting lag, weekends)
 * @param amountToleranceAbs  absolute amount difference still considered "the same" (rounding, small fees)
 * @param amountTolerancePct  relative tolerance, e.g. 0.5 = 0.5% (gateway fees); the larger of the two applies
 * @param autoMatchScore      score (0-100) at or above which a 1:1 match is accepted automatically
 * @param suggestScore        score at or above which a match is proposed for human review
 * @param groupMatching       try 1:N and N:1 matches (one payment settling several invoices)
 * @param maxGroupSize        largest group considered for 1:N
 * @param aliases             learned "these two names are the same party" predicate
 */
public record MatchConfig(int dateToleranceDays, BigDecimal amountToleranceAbs, double amountTolerancePct,
                          double autoMatchScore, double suggestScore, boolean groupMatching, int maxGroupSize,
                          BiPredicate<String, String> aliases) {

    public static MatchConfig defaults() {
        return new MatchConfig(3, new BigDecimal("1.00"), 0.0, 85, 60, true, 4, (a, b) -> false);
    }

    public BigDecimal toleranceFor(BigDecimal amount) {
        BigDecimal pct = amount.abs().multiply(BigDecimal.valueOf(amountTolerancePct / 100.0));
        return pct.max(amountToleranceAbs);
    }
}
