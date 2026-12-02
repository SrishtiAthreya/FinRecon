package com.finrecon.core.match;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * A match the engine proposes.
 *
 * @param factors explainability: each scoring factor and its 0..1 value, so a reviewer can see why
 */
public record ProposedMatch(List<Long> leftIds, List<Long> rightIds, Type type, Status status, double score,
                            BigDecimal amountDifference, long dateDifferenceDays, Map<String, Double> factors,
                            List<String> reasons) {

    public enum Type { ONE_TO_ONE, ONE_TO_MANY, MANY_TO_ONE }

    /** AUTO = accepted by rules; SUGGESTED = needs a human decision. */
    public enum Status { AUTO, SUGGESTED }
}
