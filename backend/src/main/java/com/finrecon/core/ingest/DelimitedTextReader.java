package com.finrecon.core.ingest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** RFC-4180 style reader for CSV/TSV/semicolon/pipe files, with delimiter sniffing and BOM handling. */
public final class DelimitedTextReader {

    private static final char[] CANDIDATES = {',', '\t', ';', '|'};

    private DelimitedTextReader() {
    }

    public static String decode(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.UTF_8);
        if (s.contains("�")) {
            s = new String(bytes, StandardCharsets.ISO_8859_1); // legacy Windows exports
        }
        if (!s.isEmpty() && s.charAt(0) == '﻿') {
            s = s.substring(1);
        }
        return s;
    }

    /** Picks the delimiter that gives the most consistent, widest column count over the first lines. */
    public static char sniffDelimiter(String text) {
        String[] lines = text.split("\\r?\\n", 60);
        char best = ',';
        double bestScore = -1;
        for (char d : CANDIDATES) {
            List<Integer> counts = new ArrayList<>();
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                List<List<String>> parsed = parse(line, d);
                counts.add(parsed.isEmpty() ? 0 : parsed.get(0).size());
            }
            if (counts.isEmpty()) {
                continue;
            }
            int widest = counts.stream().reduce(0, Math::max);
            long consistent = counts.stream().filter(c -> c == widest).count();
            double score = widest > 1 ? consistent * Math.log(widest) : 0;
            if (score > bestScore) {
                bestScore = score;
                best = d;
            }
        }
        return best;
    }

    public static List<List<String>> parse(String text, char delimiter) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"' && cell.toString().isBlank()) {
                cell.setLength(0);
                inQuotes = true;
            } else if (c == delimiter) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                    i++;
                }
            } else {
                cell.append(c);
            }
            i++;
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }
}
