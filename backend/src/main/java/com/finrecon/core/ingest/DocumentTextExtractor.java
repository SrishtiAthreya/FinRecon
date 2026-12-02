package com.finrecon.core.ingest;

import com.finrecon.core.normalize.AmountParser;
import com.finrecon.core.normalize.DateParser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts transactions from unstructured document text (e.g. text pulled out of a PDF).
 * Two shapes are supported: a single invoice, and a statement with one transaction per line.
 * The output uses standard header names so the normal mapping step maps it with full confidence.
 */
public final class DocumentTextExtractor {

    public static final List<String> INVOICE_HEADERS =
            List.of("Invoice Date", "Invoice Number", "Vendor", "Amount", "Currency", "Description");
    public static final List<String> STATEMENT_HEADERS = List.of("Date", "Description", "Debit", "Credit", "Balance");

    private static final String AMT = "[-(]?(?:₹|\\$|€|£|INR|USD|EUR|Rs\\.?)?\\s?\\d[\\d,]*\\.\\d{2}\\)?(?:\\s?(?:Dr|Cr|DR|CR))?";
    private static final Pattern INVOICE_NO = Pattern.compile(
            "(?i)(?:invoice|inv|bill)\\s*(?:no\\.?|number|num|#|id)\\s*[:#.\\-]?\\s*([A-Z0-9][A-Z0-9\\-/]{1,30})");
    private static final Pattern INVOICE_DATE = Pattern.compile(
            "(?i)(?:invoice\\s*date|bill\\s*date|date\\s*of\\s*issue|issue\\s*date|dated|date)\\s*[:\\-]?\\s*"
                    + "([0-9]{1,4}[/\\-.][0-9]{1,2}[/\\-.][0-9]{2,4}|[0-9]{1,2}[\\s\\-][A-Za-z]{3,9}[\\s\\-,]+[0-9]{2,4}|[A-Za-z]{3,9}\\s+[0-9]{1,2},?\\s+[0-9]{4})");
    private static final List<Pattern> TOTAL_PATTERNS = List.of(
            Pattern.compile("(?i)(?:grand\\s*total|total\\s*amount\\s*(?:due|payable)?|amount\\s*(?:due|payable)|balance\\s*due|net\\s*payable|invoice\\s*total)\\s*[:\\-]?\\s*(" + AMT + ")"),
            Pattern.compile("(?i)\\btotal\\b[^\\n\\d]{0,20}(" + AMT + ")"));
    private static final Pattern CURRENCY = Pattern.compile("(INR|USD|EUR|GBP|AED|SGD|₹|\\$|€|£)");
    private static final Pattern LINE_DATE = Pattern.compile(
            "^\\s*(\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[\\s\\-][A-Za-z]{3}[\\s\\-]\\d{2,4})\\s+(.*)$");
    private static final Pattern TRAILING_AMOUNTS = Pattern.compile("((?:\\s+" + AMT + "){1,3})\\s*$");
    private static final Pattern ONE_AMOUNT = Pattern.compile(AMT);

    private DocumentTextExtractor() {
    }

    public static boolean looksLikeInvoice(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        int score = 0;
        for (String s : List.of("invoice", "bill to", "gstin", "due date", "tax invoice", "subtotal", "hsn", "amount due")) {
            if (t.contains(s)) {
                score++;
            }
        }
        long datedLines = t.lines().filter(l -> LINE_DATE.matcher(l).find()).count();
        return score >= 2 && datedLines < 8;
    }

    /** Extracts a single invoice as one row. Returns null when no total or date can be found. */
    public static Map<String, String> extractInvoice(String text) {
        String invoiceNo = firstGroup(INVOICE_NO, text);
        String date = firstGroup(INVOICE_DATE, text);
        String total = null;
        for (Pattern p : TOTAL_PATTERNS) {
            total = lastGroup(p, text);
            if (total != null) {
                break;
            }
        }
        if (total == null || date == null) {
            return null;
        }
        String vendor = null;
        Matcher from = Pattern.compile("(?im)^(?:from|seller|vendor|supplier|bill\\s*from)\\s*[:\\-]?\\s*(.+)$").matcher(text);
        if (from.find()) {
            vendor = from.group(1).trim();
        } else {
            for (String line : text.split("\\R")) {
                String l = line.trim();
                if (l.length() >= 3 && l.matches(".*[A-Za-z]{3,}.*") && !l.toLowerCase(Locale.ROOT).contains("invoice")) {
                    vendor = l;
                    break;
                }
            }
        }
        String currency = firstGroup(CURRENCY, total + " " + text);
        Map<String, String> row = new LinkedHashMap<>();
        row.put("Invoice Date", date);
        row.put("Invoice Number", invoiceNo);
        row.put("Vendor", vendor);
        row.put("Amount", total);
        row.put("Currency", currency);
        row.put("Description", "Invoice " + (invoiceNo == null ? "" : invoiceNo) + (vendor == null ? "" : " - " + vendor));
        return row;
    }

    /**
     * Extracts statement lines of the form "DATE  DESCRIPTION  AMOUNT  [AMOUNT]  [BALANCE]".
     * Direction is decided from an explicit Dr/Cr marker, otherwise from the movement of the running balance.
     */
    public static List<Map<String, String>> extractStatementLines(String text, boolean dayFirst) {
        List<Map<String, String>> rows = new ArrayList<>();
        BigDecimal previousBalance = null;
        for (String line : text.split("\\R")) {
            Matcher dm = LINE_DATE.matcher(line);
            if (!dm.find()) {
                continue;
            }
            LocalDate date = DateParser.parse(dm.group(1), dayFirst);
            if (date == null) {
                continue;
            }
            String rest = dm.group(2);
            Matcher am = TRAILING_AMOUNTS.matcher(rest);
            if (!am.find()) {
                continue;
            }
            String description = rest.substring(0, am.start()).trim();
            List<String> amounts = new ArrayList<>();
            Matcher each = ONE_AMOUNT.matcher(am.group(1));
            while (each.find()) {
                amounts.add(each.group().trim());
            }
            if (amounts.isEmpty() || description.isEmpty()) {
                continue;
            }
            String txnAmount;
            BigDecimal balance = null;
            if (amounts.size() >= 2) {
                AmountParser.ParsedAmount b = AmountParser.parse(amounts.get(amounts.size() - 1));
                balance = b == null ? null : b.value();
                txnAmount = amounts.get(amounts.size() - 2);
            } else {
                txnAmount = amounts.get(0);
            }
            AmountParser.ParsedAmount parsed = AmountParser.parse(txnAmount);
            if (parsed == null || parsed.value().signum() == 0) {
                continue;
            }
            boolean outflow;
            if (parsed.indicator() != AmountParser.Indicator.NONE) {
                outflow = parsed.indicator() == AmountParser.Indicator.DEBIT;
            } else if (balance != null && previousBalance != null) {
                BigDecimal abs = parsed.value().abs();
                if (previousBalance.subtract(abs).compareTo(balance) == 0) {
                    outflow = true;
                } else if (previousBalance.add(abs).compareTo(balance) == 0) {
                    outflow = false;
                } else {
                    outflow = balance.compareTo(previousBalance) < 0;
                }
            } else {
                outflow = parsed.value().signum() < 0 || !description.toLowerCase(Locale.ROOT).matches(".*\\b(credit|deposit|received|refund|salary|interest)\\b.*");
            }
            String clean = parsed.value().abs().toPlainString();
            Map<String, String> row = new LinkedHashMap<>();
            row.put("Date", date.toString());
            row.put("Description", description);
            row.put("Debit", outflow ? clean : null);
            row.put("Credit", outflow ? null : clean);
            row.put("Balance", balance == null ? null : balance.toPlainString());
            rows.add(row);
            if (balance != null) {
                previousBalance = balance;
            }
        }
        return rows;
    }

    private static String firstGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String lastGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        String last = null;
        while (m.find()) {
            last = m.group(1).trim();
        }
        return last;
    }
}
