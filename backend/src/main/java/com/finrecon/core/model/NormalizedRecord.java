package com.finrecon.core.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/** One transaction in the standard format, independent of where it came from. */
public record NormalizedRecord(
        int rowNumber,
        LocalDate txnDate,
        LocalDate valueDate,
        BigDecimal amount,          // always positive, scale 2
        Direction direction,
        String currency,
        String description,
        String normalizedDescription,
        String counterparty,
        String normalizedCounterparty,
        String reference,
        String invoiceNumber,
        String account,
        String category,
        BigDecimal balance,
        Set<String> referenceTokens, // reference-like tokens extracted from all text fields
        Map<String, String> raw) {

    public BigDecimal signedAmount() {
        return direction == Direction.INFLOW ? amount : amount.negate();
    }

    public String periodKey() {
        return String.format("%04d-%02d", txnDate.getYear(), txnDate.getMonthValue());
    }
}
