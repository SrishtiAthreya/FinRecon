package com.finrecon.core;

import com.finrecon.core.dedup.DuplicateScorer;
import com.finrecon.core.dedup.Fingerprinter;
import com.finrecon.core.model.Direction;
import com.finrecon.core.model.NormalizedRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DeduplicationTest {

    static NormalizedRecord rec(String date, String amount, String desc, String ref) {
        return new NormalizedRecord(1, LocalDate.parse(date), null, new BigDecimal(amount), Direction.OUTFLOW, "INR",
                desc, desc.toUpperCase(), null, desc.toUpperCase(), ref, null, null, null, null, Set.of(), Map.of());
    }

    @Test
    void identicalRowsInOneFileAreBothKept() {
        List<NormalizedRecord> file = List.of(rec("2026-01-05", "250.00", "Cafe Coffee Day", null),
                rec("2026-01-05", "250.00", "Cafe Coffee Day", null));
        List<String> fps = Fingerprinter.fingerprints(1, file);
        assertNotEquals(fps.get(0), fps.get(1));
    }

    @Test
    void overlappingReuploadCollidesWithStoredRows() {
        List<NormalizedRecord> january = List.of(rec("2026-01-05", "250.00", "Cafe Coffee Day", null),
                rec("2026-01-05", "250.00", "Cafe Coffee Day", null), rec("2026-01-20", "999.00", "Netflix", null));
        // second statement overlaps 05-Jan and adds a new February row
        List<NormalizedRecord> overlap = List.of(rec("2026-01-05", "250.00", "Cafe Coffee Day", null),
                rec("2026-01-05", "250.00", "Cafe Coffee Day", null), rec("2026-02-02", "120.00", "Uber", null));
        Set<String> stored = new HashSet<>(Fingerprinter.fingerprints(1, january));
        List<String> incoming = Fingerprinter.fingerprints(1, overlap);
        List<String> fresh = new ArrayList<>();
        for (String fp : incoming) {
            if (!stored.contains(fp)) {
                fresh.add(fp);
            }
        }
        assertEquals(1, fresh.size(), "only the Uber row is new");
    }

    @Test
    void strongReferenceIgnoresDateDrift() {
        String a = Fingerprinter.fingerprints(1, List.of(rec("2026-01-05", "500.00", "NEFT ACME", "UTR998877"))).get(0);
        String b = Fingerprinter.fingerprints(1, List.of(rec("2026-01-06", "500.00", "NEFT ACME SUPPLIES", "UTR998877"))).get(0);
        assertEquals(a, b);
    }

    @Test
    void sameDataFromDifferentSourcesIsNotADuplicate() {
        NormalizedRecord r = rec("2026-01-05", "500.00", "ACME", null);
        assertNotEquals(Fingerprinter.fingerprints(1, List.of(r)).get(0), Fingerprinter.fingerprints(2, List.of(r)).get(0));
    }

    private static DuplicateScorer.Candidate cand(long id, String date, String amount, String desc, String ref) {
        return new DuplicateScorer.Candidate(id, LocalDate.parse(date), new BigDecimal(amount), Direction.OUTFLOW, "INR",
                ref, desc, desc, Set.of());
    }

    @Test
    void fuzzyDuplicateNeedsMultipleAgreeingSignals() {
        double nearCopy = DuplicateScorer.score(cand(1, "2026-01-05", "1180.00", "AMAZON SELLER SERVICES", null),
                cand(2, "2026-01-06", "1180.00", "AMAZON SELLER SERV", null), 3).score();
        assertTrue(nearCopy >= 0.85, "near copy scored " + nearCopy);
        double sameAmountOnly = DuplicateScorer.score(cand(1, "2026-01-05", "1180.00", "AMAZON", null),
                cand(2, "2026-01-07", "1180.00", "ZOMATO", null), 3).score();
        assertTrue(sameAmountOnly < 0.85, "unrelated scored " + sameAmountOnly);
        assertEquals(0.0, DuplicateScorer.score(cand(1, "2026-01-05", "100.00", "X", "UTR111111"),
                cand(2, "2026-01-05", "100.00", "X", "UTR222222"), 3).score(), 0.0001);
    }
}
