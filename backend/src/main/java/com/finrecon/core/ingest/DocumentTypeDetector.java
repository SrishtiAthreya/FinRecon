package com.finrecon.core.ingest;

import com.finrecon.core.model.SourceType;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Guesses what kind of document a file is (bank statement, ledger export, gateway settlement, card statement,
 * invoice) from its headers and surrounding text. Used to suggest a source; the user can always override.
 */
public final class DocumentTypeDetector {

    public record Detection(SourceType type, double confidence, String reason) {
    }

    private static final Map<SourceType, List<String>> SIGNALS = new EnumMap<>(SourceType.class);

    static {
        SIGNALS.put(SourceType.BANK, List.of("withdrawal", "deposit", "closing balance", "balance", "chq", "value date",
                "utr", "narration", "statement of account", "ifsc", "branch", "neft", "imps", "rtgs", "upi"));
        SIGNALS.put(SourceType.LEDGER, List.of("voucher", "ledger", "gl", "journal", "particulars", "vch", "cost center",
                "account code", "debit amount", "credit amount", "entry", "books", "tally", "erp", "voucher no", "voucher date",
                "party name", "payment", "receipt", "dr", "cr"));
        SIGNALS.put(SourceType.PAYMENT_GATEWAY, List.of("settlement", "payout", "gateway", "fee", "mdr", "razorpay",
                "stripe", "paypal", "payu", "order id", "payment id", "settled", "refund"));
        SIGNALS.put(SourceType.CARD, List.of("card", "merchant", "mcc", "card number", "billing cycle", "minimum due",
                "statement date", "reward"));
        SIGNALS.put(SourceType.INVOICE_PAYABLE, List.of("invoice", "bill to", "gstin", "hsn", "due date", "tax invoice",
                "invoice no", "invoice number", "subtotal", "vendor", "supplier", "amount due", "po number"));
    }

    private DocumentTypeDetector() {
    }

    public static Detection detect(List<String> headers, List<String> contextText) {
        StringBuilder sb = new StringBuilder(" ");
        for (String h : headers) {
            sb.append(FieldMapper.normalizeHeader(h)).append(" | ");
        }
        for (String t : contextText) {
            sb.append(t.toLowerCase(Locale.ROOT)).append(' ');
        }
        String text = sb.toString();
        SourceType best = SourceType.OTHER;
        int bestHits = 0;
        int total = 0;
        String bestReason = "no strong signals";
        for (Map.Entry<SourceType, List<String>> e : SIGNALS.entrySet()) {
            int hits = 0;
            StringBuilder why = new StringBuilder();
            for (String s : e.getValue()) {
                if (text.contains(" " + s + " ") || text.contains(" " + s + "|") || text.contains(s + " |")) {
                    hits++;
                    if (why.length() < 80) {
                        why.append(why.length() == 0 ? "" : ", ").append(s);
                    }
                }
            }
            total += hits;
            if (hits > bestHits) {
                best = e.getKey();
                bestHits = hits;
                bestReason = "matched: " + why;
            }
        }
        double confidence = bestHits == 0 ? 0 : Math.min(0.95, 0.4 + 0.15 * bestHits) * ((double) bestHits / Math.max(1, total));
        return new Detection(best, Math.round(confidence * 100) / 100.0, bestReason);
    }
}
