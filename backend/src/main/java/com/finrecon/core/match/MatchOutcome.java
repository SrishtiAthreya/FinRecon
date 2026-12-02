package com.finrecon.core.match;

import java.util.List;

public record MatchOutcome(List<ProposedMatch> matches, List<Long> unmatchedLeft, List<Long> unmatchedRight) {
}
