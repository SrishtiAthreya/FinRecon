package com.finrecon.core.normalize;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Cleans descriptions and counterparty names so the same party looks the same across sources. */
public final class TextNormalizer {

    /** Legal suffixes and filler that differ between a bank narration and a ledger name. */
    private static final Set<String> NAME_NOISE = Set.of("PVT", "PRIVATE", "LTD", "LIMITED", "INC", "LLC", "LLP",
            "CORP", "CORPORATION", "CO", "COMPANY", "THE", "AND", "OF", "M/S", "MS", "PLC", "GMBH", "SA", "INDIA", "IND");

    /** Payment-rail words that carry no identity. */
    private static final Set<String> RAIL_NOISE = Set.of("UPI", "NEFT", "IMPS", "RTGS", "ACH", "POS", "ECOM", "TRF",
            "TRANSFER", "PAYMENT", "PAY", "TO", "BY", "FROM", "FOR", "VIA", "INB", "MB", "IB", "NETBANKING", "ONLINE",
            "DEBIT", "CREDIT", "CARD", "DR", "CR", "REF", "TXN", "TRANSACTION", "PURCHASE", "AUTOPAY", "SI", "NACH",
            "ECS", "CHQ", "CHEQUE", "CLG", "BIL", "BILLPAY", "OUTWARD", "INWARD", "INR", "USD", "ATM", "WDL", "CASH");

    private static final Pattern INVOICE_PATTERN =
            Pattern.compile("(?i)\\b(INV(?:OICE)?|BILL)\\s*(?:NO\\.?|NUMBER|#)?\\s*[:#.\\-]?\\s*([A-Z0-9][A-Z0-9\\-/]{2,24})");
    /** Alphanumeric tokens with at least 3 digits and length >= 6: UTRs, order ids, cheque numbers, etc. */
    private static final Pattern REF_TOKEN = Pattern.compile("\\b(?=[A-Z0-9\\-]*\\d{3,})[A-Z0-9][A-Z0-9\\-]{5,29}\\b");

    private TextNormalizer() {
    }

    public static String clean(String s) {
        if (s == null) {
            return null;
        }
        String out = s.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        return out.isEmpty() ? null : out;
    }

    /** Uppercase, punctuation stripped, whitespace collapsed. */
    public static String normalize(String s) {
        if (s == null) {
            return "";
        }
        return s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    /** Normalized counterparty name: legal suffixes and payment-rail noise removed. */
    public static String normalizeName(String s) {
        String n = normalize(s);
        if (n.isEmpty()) {
            return "";
        }
        return Arrays.stream(n.split(" "))
                .filter(t -> !NAME_NOISE.contains(t) && !RAIL_NOISE.contains(t))
                .filter(t -> !t.matches("\\d+"))
                .collect(Collectors.joining(" "));
    }

    /**
     * Derives a counterparty from a bank narration such as "UPI/412233445566/SWIGGY LIMITED/okaxis" or
     * "NEFT-HDFC0001234-ACME SUPPLIES PVT LTD-INV1043".
     */
    public static String counterpartyFromDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String[] parts = description.split("[/|\\-]|\\s{2,}");
        String best = null;
        int bestLetters = 0;
        for (String part : parts) {
            String candidate = normalizeName(part);
            if (candidate.isEmpty() || candidate.matches(".*\\d{4,}.*") || candidate.contains("@")) {
                continue;
            }
            int letters = candidate.replaceAll("[^A-Z]", "").length();
            // prefer the first meaningful segment, and a longer one only if clearly better
            if (letters >= 3 && (best == null || letters > bestLetters * 2)) {
                best = candidate;
                bestLetters = letters;
            }
        }
        if (best == null) {
            String n = normalizeName(description);
            return n.isEmpty() ? null : n;
        }
        return best;
    }

    public static String extractInvoiceNumber(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = INVOICE_PATTERN.matcher(text);
        while (m.find()) {
            String prefix = m.group(1).toUpperCase(Locale.ROOT).startsWith("BILL") ? "BILL" : "INV";
            String token = m.group(2).toUpperCase(Locale.ROOT);
            if (!token.matches(".*\\d.*")) {
                continue;
            }
            // "Invoice No: INV-1043" -> token already carries its prefix
            return token.startsWith(prefix) ? token : prefix + "-" + token;
        }
        return null;
    }

    /** All reference-like tokens found in the given texts, normalized (no separators). */
    public static Set<String> referenceTokens(String... texts) {
        Set<String> out = new LinkedHashSet<>();
        for (String text : texts) {
            if (text == null || text.isBlank()) {
                continue;
            }
            String up = text.toUpperCase(Locale.ROOT);
            String inv = extractInvoiceNumber(up);
            if (inv != null) {
                addRefVariants(out, inv);
            }
            Matcher m = REF_TOKEN.matcher(up.replace('/', ' '));
            while (m.find()) {
                String t = compactRef(m.group());
                if (t.length() >= 6 && !looksLikeDate(t)) {
                    out.add(t);
                }
            }
        }
        return out;
    }

    /**
     * Adds a reference and its bare-number variant, so a ledger holding "1043" and a narration holding
     * "INV-1043" still share a token.
     */
    public static void addRefVariants(Set<String> out, String ref) {
        String c = compactRef(ref);
        if (c == null) {
            return;
        }
        out.add(c);
        String digits = c.replaceFirst("^[A-Z]+", "");
        if (!digits.equals(c) && digits.length() >= 4 && digits.matches("\\d+")) {
            out.add(digits);
        }
    }

    /** "INV-2026/001" and "INV2026001" refer to the same document. */
    public static String compactRef(String ref) {
        if (ref == null) {
            return null;
        }
        String c = ref.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return c.isEmpty() ? null : c;
    }

    public static List<String> tokens(String normalized) {
        List<String> out = new ArrayList<>();
        if (normalized == null || normalized.isBlank()) {
            return out;
        }
        for (String t : normalized.split(" ")) {
            if (t.length() >= 2 && !RAIL_NOISE.contains(t) && !t.matches("\\d+")) {
                out.add(t);
            }
        }
        return out;
    }

    private static boolean looksLikeDate(String t) {
        return t.matches("\\d{8}") && (t.startsWith("19") || t.startsWith("20"));
    }
}
