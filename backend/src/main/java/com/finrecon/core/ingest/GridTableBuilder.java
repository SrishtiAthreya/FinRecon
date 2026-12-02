package com.finrecon.core.ingest;

import com.finrecon.core.model.CanonicalField;
import com.finrecon.core.model.TabularData;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns a raw grid of cells (from CSV or Excel) into {@link TabularData}.
 * Real bank exports often have a preamble (bank name, account number, statement period) above the header
 * and summary lines below the data, so the header row is detected rather than assumed to be row 0.
 */
public final class GridTableBuilder {

    private static final int HEADER_SCAN_LIMIT = 40;
    private static final Set<String> KNOWN_HEADER_WORDS = new HashSet<>();

    static {
        for (CanonicalField f : CanonicalField.values()) {
            for (String syn : f.synonyms()) {
                KNOWN_HEADER_WORDS.add(FieldMapper.normalizeHeader(syn));
            }
        }
    }

    private GridTableBuilder() {
    }

    public static TabularData build(List<List<String>> grid) {
        List<List<String>> rows = new ArrayList<>();
        for (List<String> r : grid) {
            rows.add(trimTrailingEmpty(r));
        }
        int headerIdx = detectHeaderRow(rows);
        if (headerIdx < 0) {
            return new TabularData(List.of(), List.of(), 0, List.of());
        }
        List<String> preamble = new ArrayList<>();
        for (int i = 0; i < headerIdx; i++) {
            String line = String.join(" ", rows.get(i)).trim();
            if (!line.isEmpty()) {
                preamble.add(line);
            }
        }
        List<String> headers = uniqueHeaders(rows.get(headerIdx));
        List<Map<String, String>> data = new ArrayList<>();
        for (int i = headerIdx + 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            if (r.stream().allMatch(c -> c == null || c.isBlank())) {
                continue;
            }
            Map<String, String> m = new LinkedHashMap<>();
            for (int c = 0; c < headers.size(); c++) {
                String v = c < r.size() ? r.get(c) : null;
                m.put(headers.get(c), v == null ? null : v.trim());
            }
            data.add(m);
        }
        return new TabularData(headers, data, headerIdx, preamble);
    }

    /** The header row is the early row with the most cells that look like known column names. */
    static int detectHeaderRow(List<List<String>> rows) {
        int best = -1;
        int bestScore = 0;
        int limit = Math.min(rows.size(), HEADER_SCAN_LIMIT);
        for (int i = 0; i < limit; i++) {
            List<String> r = rows.get(i);
            long nonEmpty = r.stream().filter(c -> c != null && !c.isBlank()).count();
            if (nonEmpty < 2) {
                continue;
            }
            int known = 0;
            int numeric = 0;
            for (String c : r) {
                if (c == null || c.isBlank()) {
                    continue;
                }
                String n = FieldMapper.normalizeHeader(c);
                if (KNOWN_HEADER_WORDS.contains(n)) {
                    known += 2;
                } else if (KNOWN_HEADER_WORDS.stream().anyMatch(k -> k.length() >= 3 && n.contains(k))) {
                    known += 1;
                }
                if (c.trim().matches("[-+(]?[\\d,.]+\\)?")) {
                    numeric++;
                }
            }
            int score = known * 10 + (int) nonEmpty - numeric * 5;
            if (known >= 2 && score > bestScore) {
                best = i;
                bestScore = score;
            }
        }
        if (best >= 0) {
            return best;
        }
        // fallback: first row that has as many cells as the widest row
        int widest = rows.stream().mapToInt(List::size).max().orElse(0);
        for (int i = 0; i < limit; i++) {
            if (widest > 0 && rows.get(i).size() == widest) {
                return i;
            }
        }
        return rows.isEmpty() ? -1 : 0;
    }

    private static List<String> uniqueHeaders(List<String> raw) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < raw.size(); i++) {
            String h = raw.get(i) == null || raw.get(i).isBlank() ? "Column " + (i + 1) : raw.get(i).trim();
            String candidate = h;
            int n = 2;
            while (!seen.add(candidate.toLowerCase())) {
                candidate = h + " (" + n++ + ")";
            }
            out.add(candidate);
        }
        return out;
    }

    private static List<String> trimTrailingEmpty(List<String> r) {
        int end = r.size();
        while (end > 0 && (r.get(end - 1) == null || r.get(end - 1).isBlank())) {
            end--;
        }
        return new ArrayList<>(r.subList(0, end));
    }
}
