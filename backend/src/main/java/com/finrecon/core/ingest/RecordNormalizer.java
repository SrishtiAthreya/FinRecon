package com.finrecon.core.ingest;

import com.finrecon.core.model.CanonicalField;
import com.finrecon.core.model.Direction;
import com.finrecon.core.model.NormalizeOptions;
import com.finrecon.core.model.NormalizedRecord;
import com.finrecon.core.model.SignConvention;
import com.finrecon.core.model.TabularData;
import com.finrecon.core.normalize.AmountParser;
import com.finrecon.core.normalize.AmountParser.Indicator;
import com.finrecon.core.normalize.AmountParser.ParsedAmount;
import com.finrecon.core.normalize.DateParser;
import com.finrecon.core.normalize.TextNormalizer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts mapped raw rows into {@link NormalizedRecord}s. Rows that can't be trusted are rejected with a reason. */
public final class RecordNormalizer {

    public record RowResult(NormalizedRecord record, String error) {
        public boolean ok() {
            return record != null;
        }
    }

    public record BatchResult(List<NormalizedRecord> records, List<RowError> errors, boolean dayFirstUsed) {
    }

    public record RowError(int rowNumber, String reason, Map<String, String> raw) {
    }

    private static final Set<String> SUMMARY_WORDS = Set.of("TOTAL", "GRAND TOTAL", "CLOSING BALANCE",
            "OPENING BALANCE", "BALANCE B F", "BALANCE C F", "CARRIED FORWARD", "BROUGHT FORWARD", "SUB TOTAL");
    private static final Pattern ISO_CCY = Pattern.compile("\\b(INR|USD|EUR|GBP|AED|SGD|JPY|AUD|CAD|CHF|CNY)\\b");

    private RecordNormalizer() {
    }

    public static BatchResult normalizeAll(TabularData table, Map<CanonicalField, String> mapping, NormalizeOptions opts) {
        String dateCol = mapping.get(CanonicalField.TXN_DATE);
        List<String> dateValues = new ArrayList<>();
        if (dateCol != null) {
            for (Map<String, String> row : table.rows()) {
                dateValues.add(row.get(dateCol));
            }
        }
        boolean dayFirst = DateParser.detectDayFirst(dateValues, opts.dayFirst());
        List<NormalizedRecord> records = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        for (int i = 0; i < table.rows().size(); i++) {
            Map<String, String> row = table.rows().get(i);
            int rowNumber = table.dataRowNumber(i);
            RowResult r = normalize(row, rowNumber, mapping, opts, dayFirst);
            if (r.ok()) {
                records.add(r.record());
            } else if (r.error() != null) {
                errors.add(new RowError(rowNumber, r.error(), row));
            }
        }
        return new BatchResult(records, errors, dayFirst);
    }

    /** @return a record, an error, or (null, null) for rows that are silently skipped (summary lines). */
    public static RowResult normalize(Map<String, String> row, int rowNumber, Map<CanonicalField, String> mapping,
                                      NormalizeOptions opts, boolean dayFirst) {
        String rawDate = get(row, mapping, CanonicalField.TXN_DATE);
        String description = TextNormalizer.clean(get(row, mapping, CanonicalField.DESCRIPTION));
        if (isSummaryLine(rawDate, description)) {
            return new RowResult(null, null);
        }
        LocalDate date = DateParser.parse(rawDate, dayFirst);
        if (date == null) {
            return new RowResult(null, rawDate == null || rawDate.isBlank()
                    ? "Missing transaction date" : "Unrecognised date '" + rawDate + "'");
        }
        LocalDate valueDate = DateParser.parse(get(row, mapping, CanonicalField.VALUE_DATE), dayFirst);

        // ---- amount & direction -------------------------------------------------------------
        BigDecimal amount;
        Direction direction;
        ParsedAmount debit = AmountParser.parse(get(row, mapping, CanonicalField.DEBIT));
        ParsedAmount credit = AmountParser.parse(get(row, mapping, CanonicalField.CREDIT));
        boolean hasDebit = debit != null && debit.value().signum() != 0;
        boolean hasCredit = credit != null && credit.value().signum() != 0;
        if (hasDebit && hasCredit) {
            return new RowResult(null, "Row has both a debit and a credit amount");
        }
        if (hasDebit || hasCredit) {
            ParsedAmount p = hasDebit ? debit : credit;
            amount = p.value().abs();
            direction = hasDebit ? Direction.OUTFLOW : Direction.INFLOW;
            // a negative value in a debit column is a reversal
            if (p.value().signum() < 0) {
                direction = direction.flip();
            }
        } else {
            String rawAmount = get(row, mapping, CanonicalField.AMOUNT);
            ParsedAmount p = AmountParser.parse(rawAmount);
            if (p == null) {
                boolean anyAmountColumn = mapping.containsKey(CanonicalField.AMOUNT)
                        || mapping.containsKey(CanonicalField.DEBIT) || mapping.containsKey(CanonicalField.CREDIT);
                return new RowResult(null, !anyAmountColumn ? "No amount column mapped"
                        : (rawAmount == null || rawAmount.isBlank() ? "Missing amount" : "Unrecognised amount '" + rawAmount + "'"));
            }
            if (p.value().signum() == 0) {
                return new RowResult(null, "Zero amount");
            }
            amount = p.value().abs();
            Indicator ind = AmountParser.parseIndicator(get(row, mapping, CanonicalField.DR_CR_INDICATOR));
            if (ind == Indicator.NONE) {
                ind = p.indicator();
            }
            if (ind == Indicator.DEBIT) {
                direction = Direction.OUTFLOW;
            } else if (ind == Indicator.CREDIT) {
                direction = Direction.INFLOW;
            } else {
                boolean positive = p.value().signum() > 0;
                direction = (opts.signConvention() == SignConvention.POSITIVE_IS_INFLOW) == positive
                        ? Direction.INFLOW : Direction.OUTFLOW;
            }
        }
        if (amount.signum() == 0) {
            return new RowResult(null, "Zero amount");
        }
        if (opts.invertDirection()) {
            direction = direction.flip();
        }

        // ---- text fields ----------------------------------------------------------------------
        String counterparty = TextNormalizer.clean(get(row, mapping, CanonicalField.COUNTERPARTY));
        String normCounterparty = counterparty != null
                ? TextNormalizer.normalizeName(counterparty)
                : TextNormalizer.counterpartyFromDescription(description);
        if (normCounterparty != null && normCounterparty.isBlank()) {
            normCounterparty = null;
        }
        String reference = TextNormalizer.clean(get(row, mapping, CanonicalField.REFERENCE));
        String invoice = TextNormalizer.clean(get(row, mapping, CanonicalField.INVOICE_NUMBER));
        if (invoice == null) {
            invoice = TextNormalizer.extractInvoiceNumber(description);
        }
        Set<String> refTokens = TextNormalizer.referenceTokens(reference, invoice, description);
        if (reference != null) {
            String compact = TextNormalizer.compactRef(reference);
            if (compact != null && compact.length() >= 4) {
                refTokens.add(compact);
            }
        }
        if (invoice != null) {
            TextNormalizer.addRefVariants(refTokens, invoice);
        }
        String currency = resolveCurrency(get(row, mapping, CanonicalField.CURRENCY),
                get(row, mapping, CanonicalField.AMOUNT), opts.defaultCurrency());
        ParsedAmount balance = AmountParser.parse(get(row, mapping, CanonicalField.BALANCE));

        NormalizedRecord rec = new NormalizedRecord(rowNumber, date, valueDate, amount, direction, currency,
                description, TextNormalizer.normalize(description), counterparty, normCounterparty, reference,
                invoice, TextNormalizer.clean(get(row, mapping, CanonicalField.ACCOUNT)),
                TextNormalizer.clean(get(row, mapping, CanonicalField.CATEGORY)),
                balance == null ? null : balance.value(), Collections.unmodifiableSet(refTokens), row);
        return new RowResult(rec, null);
    }

    static String resolveCurrency(String explicit, String rawAmount, String fallback) {
        if (explicit != null && !explicit.isBlank()) {
            String c = explicit.trim().toUpperCase(Locale.ROOT);
            if (c.equals("RS") || c.equals("RS.") || c.equals("₹")) {
                return "INR";
            }
            if (c.equals("$")) {
                return "USD";
            }
            return c.length() > 3 ? c.substring(0, 3) : c;
        }
        if (rawAmount != null) {
            if (rawAmount.contains("₹")) {
                return "INR";
            }
            if (rawAmount.contains("€")) {
                return "EUR";
            }
            if (rawAmount.contains("£")) {
                return "GBP";
            }
            if (rawAmount.contains("$")) {
                return "USD";
            }
            Matcher m = ISO_CCY.matcher(rawAmount.toUpperCase(Locale.ROOT));
            if (m.find()) {
                return m.group(1);
            }
        }
        return fallback == null ? "INR" : fallback;
    }

    private static boolean isSummaryLine(String rawDate, String description) {
        String d = TextNormalizer.normalize(rawDate);
        String desc = TextNormalizer.normalize(description);
        return SUMMARY_WORDS.contains(d) || (d.isEmpty() && SUMMARY_WORDS.contains(desc))
                || SUMMARY_WORDS.stream().anyMatch(w -> d.startsWith(w + " ") || d.equals(w));
    }

    private static String get(Map<String, String> row, Map<CanonicalField, String> mapping, CanonicalField f) {
        String col = mapping.get(f);
        return col == null ? null : row.get(col);
    }
}
