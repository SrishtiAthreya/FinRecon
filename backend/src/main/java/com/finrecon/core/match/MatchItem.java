package com.finrecon.core.match;

import com.finrecon.core.model.Direction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

/** The view of a transaction the matching engine needs. Framework-free so the engine is unit-testable. */
public record MatchItem(long id, LocalDate date, BigDecimal amount, Direction direction, String currency,
                        String counterparty, String description, Set<String> refTokens) {
}
