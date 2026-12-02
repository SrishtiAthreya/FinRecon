package com.finrecon.core.normalize;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the many date formats found in bank, ERP and invoice exports.
 * The day/month order of purely numeric dates (03/04/2026) is decided per column via {@link #detectDayFirst},
 * because it can't be decided from a single value.
 */
public final class DateParser {

    private static final Pattern NUMERIC = Pattern.compile("^(\\d{1,4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,4})");
    private static final List<DateTimeFormatter> TEXTUAL = new ArrayList<>();

    static {
        for (String p : List.of("d-MMM-uuuu", "d MMM uuuu", "d-MMM-uu", "d MMM uu", "d MMMM uuuu", "MMM d, uuuu",
                "MMMM d, uuuu", "MMM d uuuu", "d/MMM/uuuu", "d.MMM.uuuu", "uuuu-MMM-d", "EEE, d MMM uuuu",
                "d-MMMM-uuuu", "d MMM, uuuu")) {
            TEXTUAL.add(new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p)
                    .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT));
        }
    }

    private DateParser() {
    }

    /**
     * Looks at all values of a column and decides whether numeric dates are day-first.
     * Returns the fallback when every value is ambiguous (both parts <= 12).
     */
    public static boolean detectDayFirst(Collection<String> values, boolean fallback) {
        int dayFirstVotes = 0;
        int monthFirstVotes = 0;
        for (String v : values) {
            if (v == null) {
                continue;
            }
            Matcher m = NUMERIC.matcher(v.trim());
            if (!m.find() || m.group(1).length() == 4) {
                continue; // yyyy-MM-dd is unambiguous
            }
            int a = Integer.parseInt(m.group(1));
            int b = Integer.parseInt(m.group(2));
            if (a > 12 && b <= 12) {
                dayFirstVotes++;
            } else if (b > 12 && a <= 12) {
                monthFirstVotes++;
            }
        }
        if (dayFirstVotes == monthFirstVotes) {
            return fallback;
        }
        return dayFirstVotes > monthFirstVotes;
    }

    public static LocalDate parse(String input, boolean dayFirst) {
        if (input == null) {
            return null;
        }
        String s = input.trim();
        if (s.isEmpty()) {
            return null;
        }
        // ISO date-times: 2026-01-31T10:15:00Z, 2026-01-31 10:15:00
        try {
            if (s.length() > 10 && s.charAt(4) == '-' && (s.charAt(10) == 'T' || s.charAt(10) == ' ')) {
                String iso = s.replace(' ', 'T');
                try {
                    return OffsetDateTime.parse(iso).toLocalDate();
                } catch (DateTimeParseException e) {
                    return LocalDateTime.parse(iso.length() > 19 ? iso.substring(0, 19) : iso).toLocalDate();
                }
            }
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        // compact yyyyMMdd
        if (s.matches("\\d{8}")) {
            LocalDate d = safe(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(4, 6)),
                    Integer.parseInt(s.substring(6, 8)));
            if (d != null) {
                return d;
            }
        }
        Matcher m = NUMERIC.matcher(s);
        if (m.find()) {
            String g1 = m.group(1);
            String g2 = m.group(2);
            String g3 = m.group(3);
            int a = Integer.parseInt(g1);
            int b = Integer.parseInt(g2);
            int c = Integer.parseInt(g3);
            if (g1.length() == 4) {
                return safe(a, b, c);                       // yyyy-MM-dd
            }
            int year = g3.length() <= 2 ? 2000 + c : c;
            if (a > 12) {
                return safe(year, b, a);                    // must be day-first
            }
            if (b > 12) {
                return safe(year, a, b);                    // must be month-first
            }
            return dayFirst ? safe(year, b, a) : safe(year, a, b);
        }
        String cleaned = s.replaceAll("(?i)(\\d)(st|nd|rd|th)", "$1").replaceAll("\\s+", " ");
        // strip a trailing time component: "12 Jan 2026 10:15"
        cleaned = cleaned.replaceAll("\\s+\\d{1,2}:\\d{2}(:\\d{2})?(\\s*[AaPp][Mm])?$", "");
        for (DateTimeFormatter f : TEXTUAL) {
            try {
                return LocalDate.parse(cleaned, f);
            } catch (DateTimeParseException ignored) {
                // try next
            }
        }
        return null;
    }

    /** Excel stores dates as days since 1899-12-30. */
    public static LocalDate fromExcelSerial(double serial) {
        return LocalDate.of(1899, 12, 30).plusDays((long) Math.floor(serial));
    }

    private static LocalDate safe(int y, int m, int d) {
        if (y < 1900 || y > 2200 || m < 1 || m > 12 || d < 1 || d > 31) {
            return null;
        }
        try {
            return LocalDate.of(y, m, d);
        } catch (java.time.DateTimeException e) {
            return null;
        }
    }
}
