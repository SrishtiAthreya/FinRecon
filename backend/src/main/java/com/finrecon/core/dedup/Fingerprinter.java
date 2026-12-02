package com.finrecon.core.dedup;

import com.finrecon.core.model.NormalizedRecord;
import com.finrecon.core.normalize.TextNormalizer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Builds the identity of a transaction for exact duplicate detection.
 *
 * <p>Identity is <b>not</b> a single field. It combines source, date, direction, amount, currency, account and
 * either a strong reference (UTR / transaction id) or the normalized counterparty + description.
 *
 * <p>The key subtlety: two identical rows inside the <i>same</i> file (two ₹250 coffees on the same day) are
 * legitimate separate transactions, while the same row arriving again in a <i>later</i> upload (overlapping
 * statements, re-exports) is a duplicate. To get both right, each identity gets an occurrence index within its
 * file: the 1st, 2nd... identical row. Re-uploading an overlapping statement reproduces the same indexes, so
 * those rows collide with what is already stored, while genuinely repeated rows within one file stay distinct.
 */
public final class Fingerprinter {

    private Fingerprinter() {
    }

    public static String baseKey(long sourceId, NormalizedRecord r) {
        String ref = strongReference(r);
        String identity;
        if (ref != null) {
            // Posting dates can shift between a provisional and a final statement; a unique reference can't.
            identity = "REF|" + ref;
        } else {
            identity = "TXT|" + r.txnDate() + "|" + nz(r.normalizedCounterparty()) + "|" + nz(r.normalizedDescription());
        }
        String raw = sourceId + "|" + identity + "|" + r.direction() + "|" + r.amount().toPlainString() + "|"
                + nz(r.currency()) + "|" + nz(TextNormalizer.compactRef(r.account()));
        return sha256(raw);
    }

    /** Fingerprints for a whole file, in order, each suffixed with its occurrence index. */
    public static List<String> fingerprints(long sourceId, List<NormalizedRecord> records) {
        Map<String, Integer> seen = new HashMap<>();
        List<String> out = new ArrayList<>(records.size());
        for (NormalizedRecord r : records) {
            String base = baseKey(sourceId, r);
            int occurrence = seen.merge(base, 1, Integer::sum);
            out.add(base.substring(0, 60) + "#" + occurrence);
        }
        return out;
    }

    /** A reference is "strong" when it's long enough and specific enough to identify one transaction. */
    static String strongReference(NormalizedRecord r) {
        String compact = TextNormalizer.compactRef(r.reference());
        if (compact == null || compact.length() < 6 || !compact.matches(".*\\d.*") || compact.matches("0+")) {
            return null;
        }
        return compact;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
