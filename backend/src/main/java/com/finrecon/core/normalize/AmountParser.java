package com.finrecon.core.normalize;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses money values the way they actually show up in exports:
 * "₹1,00,000.50", "$1,234.56", "(1,234.56)", "1234.56-", "-1234", "1.234,56", "500.00 Dr", "INR 2,500 CR".
 */
public final class AmountParser {

    /** Result of parsing: the signed value plus any debit/credit marker found inside the cell. */
    public record ParsedAmount(BigDecimal value, Indicator indicator) {
    }

    public enum Indicator { DEBIT, CREDIT, NONE }

    private static final Pattern SUFFIX = Pattern.compile("(?i)\\b(DR|CR|DEBIT|CREDIT|D|C)\\.?\\s*$");
    private static final Pattern PREFIX = Pattern.compile("(?i)^\\s*(DR|CR)\\.?\\s+");
    private static final Pattern CURRENCY_CODE = Pattern.compile("(?i)\\b(INR|USD|EUR|GBP|AED|SGD|JPY|AUD|CAD|RS|RS\\.)\\b\\.?");

    private AmountParser() {
    }

    public static ParsedAmount parse(String input) {
        if (input == null) {
            return null;
        }
        String s = input.trim();
        if (s.isEmpty() || s.equals("-") || s.equals("--") || s.equalsIgnoreCase("nil") || s.equalsIgnoreCase("n/a")) {
            return null;
        }
        Indicator indicator = Indicator.NONE;
        Matcher suffix = SUFFIX.matcher(s);
        if (suffix.find()) {
            indicator = toIndicator(suffix.group(1));
            s = s.substring(0, suffix.start()).trim();
        } else {
            Matcher prefix = PREFIX.matcher(s);
            if (prefix.find()) {
                indicator = toIndicator(prefix.group(1));
                s = s.substring(prefix.end()).trim();
            }
        }
        s = CURRENCY_CODE.matcher(s).replaceAll("");
        s = s.replaceAll("[₹$€£¥\\s\\u00A0']", "");

        boolean negative = false;
        if (s.startsWith("(") && s.endsWith(")")) {
            negative = true;
            s = s.substring(1, s.length() - 1);
        }
        if (s.startsWith("-")) {
            negative = !negative;
            s = s.substring(1);
        } else if (s.startsWith("+")) {
            s = s.substring(1);
        }
        if (s.endsWith("-")) {
            negative = !negative;
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty()) {
            return null;
        }
        s = normaliseSeparators(s);
        if (!s.matches("\\d+(\\.\\d+)?")) {
            return null;
        }
        BigDecimal value = new BigDecimal(s).setScale(2, RoundingMode.HALF_UP);
        return new ParsedAmount(negative ? value.negate() : value, indicator);
    }

    /** Decides whether ',' or '.' is the decimal separator and strips grouping separators. */
    static String normaliseSeparators(String s) {
        int lastComma = s.lastIndexOf(',');
        int lastDot = s.lastIndexOf('.');
        if (lastComma >= 0 && lastDot >= 0) {
            if (lastComma > lastDot) {          // 1.234,56 -> European
                return s.replace(".", "").replace(',', '.');
            }
            return s.replace(",", "");          // 1,234.56 or 1,00,000.50
        }
        if (lastComma >= 0) {
            int decimals = s.length() - lastComma - 1;
            boolean singleComma = s.indexOf(',') == lastComma;
            if (singleComma && decimals > 0 && decimals <= 2) {
                return s.replace(',', '.');     // 12,5 or 1234,56 -> decimal comma
            }
            return s.replace(",", "");          // 1,234 or 1,00,000 -> grouping
        }
        return s;
    }

    private static Indicator toIndicator(String token) {
        String t = token.toUpperCase(Locale.ROOT);
        return t.startsWith("D") ? Indicator.DEBIT : Indicator.CREDIT;
    }

    /** Interprets a free-text debit/credit indicator column value. */
    public static Indicator parseIndicator(String value) {
        if (value == null) {
            return Indicator.NONE;
        }
        String v = value.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        return switch (v) {
            case "DR", "D", "DEBIT", "WITHDRAWAL", "OUT", "OUTFLOW", "PAYMENT", "EXPENSE", "SENT", "PAID", "PURCHASE" ->
                    Indicator.DEBIT;
            case "CR", "C", "CREDIT", "DEPOSIT", "IN", "INFLOW", "RECEIPT", "INCOME", "RECEIVED", "REFUND" ->
                    Indicator.CREDIT;
            default -> Indicator.NONE;
        };
    }
}
