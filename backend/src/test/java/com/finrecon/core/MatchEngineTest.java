package com.finrecon.core;

import com.finrecon.core.match.MatchConfig;
import com.finrecon.core.match.MatchEngine;
import com.finrecon.core.match.MatchItem;
import com.finrecon.core.match.MatchOutcome;
import com.finrecon.core.match.ProposedMatch;
import com.finrecon.core.model.Direction;
import com.finrecon.core.report.TallyCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MatchEngineTest {

    static MatchItem item(long id, String date, String amount, String cp, String... refs) {
        return new MatchItem(id, LocalDate.parse(date), new BigDecimal(amount), Direction.OUTFLOW, "INR", cp, cp, Set.of(refs));
    }

    private final MatchEngine engine = new MatchEngine(MatchConfig.defaults());

    @Test
    void autoMatchesWithLagAndNameVariation() {
        MatchOutcome out = engine.reconcile(
                List.of(item(1, "2026-01-03", "118000.00", "ACME SUPPLIES", "INV1043")),
                List.of(item(101, "2026-01-02", "118000.00", "ACME SUPPLIES", "INV1043")));
        assertEquals(1, out.matches().size());
        ProposedMatch m = out.matches().get(0);
        assertEquals(ProposedMatch.Status.AUTO, m.status());
        assertTrue(m.score() >= 90);
        assertTrue(out.unmatchedLeft().isEmpty() && out.unmatchedRight().isEmpty());
    }

    @Test
    void picksBestPairGloballyNotFirstSeen() {
        // left 1 is closer to right 102 by name; a naive first-come matcher would grab 101
        MatchOutcome out = engine.reconcile(
                List.of(item(1, "2026-01-05", "500.00", "ZENITH TRAVELS"), item(2, "2026-01-05", "500.00", "ACME SUPPLIES")),
                List.of(item(101, "2026-01-05", "500.00", "ACME SUPPLIES"), item(102, "2026-01-05", "500.00", "ZENITH TRAVELS")));
        assertEquals(2, out.matches().size());
        for (ProposedMatch m : out.matches()) {
            long l = m.leftIds().get(0);
            long r = m.rightIds().get(0);
            assertTrue((l == 1 && r == 102) || (l == 2 && r == 101), "wrong pairing " + l + "-" + r);
        }
    }

    @Test
    void ambiguousLookAlikesAreSuggestedNotAutoMatched() {
        MatchOutcome out = engine.reconcile(
                List.of(item(1, "2026-01-05", "500.00", "VENDOR")),
                List.of(item(101, "2026-01-04", "500.00", "VENDOR"), item(102, "2026-01-06", "500.00", "VENDOR")));
        assertEquals(ProposedMatch.Status.SUGGESTED, out.matches().get(0).status());
        assertEquals(1, out.unmatchedRight().size());
    }

    @Test
    void identicalClonesStillAutoMatch() {
        MatchOutcome out = engine.reconcile(
                List.of(item(1, "2026-01-05", "250.00", "CAFE"), item(2, "2026-01-05", "250.00", "CAFE")),
                List.of(item(101, "2026-01-05", "250.00", "CAFE"), item(102, "2026-01-05", "250.00", "CAFE")));
        assertEquals(2, out.matches().size());
        assertTrue(out.matches().stream().allMatch(m -> m.status() == ProposedMatch.Status.AUTO));
    }

    @Test
    void sameAmountDifferentPartyIsOnlySuggested() {
        MatchOutcome out = engine.reconcile(List.of(item(1, "2026-01-05", "999.00", "NETFLIX")),
                List.of(item(101, "2026-01-07", "999.00", "OFFICE RENT")));
        assertEquals(ProposedMatch.Status.SUGGESTED, out.matches().get(0).status());
    }

    @Test
    void referenceMatchSurfacesAmountMismatch() {
        MatchOutcome out = engine.reconcile(List.of(item(1, "2026-01-05", "1180.00", "ACME", "INV2001")),
                List.of(item(101, "2026-01-05", "1000.00", "ACME", "INV2001")));
        assertEquals(1, out.matches().size());
        ProposedMatch m = out.matches().get(0);
        assertEquals(ProposedMatch.Status.SUGGESTED, m.status());
        assertEquals(new BigDecimal("180.00"), m.amountDifference());
    }

    @Test
    void oneBankPaymentSettlesSeveralInvoices() {
        MatchOutcome out = engine.reconcile(List.of(item(1, "2026-01-10", "3500.00", "ACME SUPPLIES")),
                List.of(item(101, "2026-01-08", "1000.00", "ACME SUPPLIES"), item(102, "2026-01-09", "2500.00", "ACME SUPPLIES"),
                        item(103, "2026-01-09", "700.00", "OTHER CO")));
        assertEquals(1, out.matches().size());
        ProposedMatch m = out.matches().get(0);
        assertEquals(ProposedMatch.Type.ONE_TO_MANY, m.type());
        assertEquals(Set.of(101L, 102L), Set.copyOf(m.rightIds()));
        assertEquals(List.of(103L), out.unmatchedRight());
    }

    @Test
    void directionAndCurrencyAreHardConstraints() {
        MatchItem inflow = new MatchItem(1, LocalDate.parse("2026-01-05"), new BigDecimal("100.00"), Direction.INFLOW, "INR", "A", "A", Set.of());
        MatchItem usd = new MatchItem(2, LocalDate.parse("2026-01-05"), new BigDecimal("100.00"), Direction.OUTFLOW, "USD", "A", "A", Set.of());
        MatchOutcome out = engine.reconcile(List.of(inflow, usd), List.of(item(101, "2026-01-05", "100.00", "A")));
        assertTrue(out.matches().isEmpty());
    }

    @Test
    void learnedAliasLiftsScore() {
        MatchConfig cfg = new MatchConfig(3, new BigDecimal("1.00"), 0, 85, 60, true, 4,
                (a, b) -> (a + "|" + b).equals("AMZN MKTP|AMAZON SELLER SERVICES"));
        double without = engine.reconcile(List.of(item(1, "2026-01-05", "999.00", "AMZN MKTP")),
                List.of(item(101, "2026-01-07", "999.00", "AMAZON SELLER SERVICES"))).matches().get(0).score();
        ProposedMatch with = new MatchEngine(cfg).reconcile(List.of(item(1, "2026-01-05", "999.00", "AMZN MKTP")),
                List.of(item(101, "2026-01-07", "999.00", "AMAZON SELLER SERVICES"))).matches().get(0);
        assertTrue(with.score() > without, with.score() + " <= " + without);
        assertEquals(ProposedMatch.Status.SUGGESTED, engine.reconcile(List.of(item(1, "2026-01-05", "999.00", "AMZN MKTP")),
                List.of(item(101, "2026-01-06", "999.00", "AMAZON SELLER SERVICES"))).matches().get(0).status(),
                "different names and no reference must not auto-match");
        assertEquals(ProposedMatch.Status.AUTO, with.status());
    }

    @Test
    void tallyRequiresTotalsAndNoOpenItems() {
        TallyCalculator.SideTotals bank = new TallyCalculator.SideTotals("Bank", 2, new BigDecimal("1000.00"), new BigDecimal("400.00"));
        TallyCalculator.SideTotals books = new TallyCalculator.SideTotals("Books", 2, new BigDecimal("1000.00"), new BigDecimal("400.00"));
        BigDecimal zero = BigDecimal.ZERO;
        BigDecimal tol = new BigDecimal("1.00");
        TallyCalculator.Result ok = TallyCalculator.evaluate(new TallyCalculator.Input(bank, books, 2, 0, 0,
                zero, zero, 0, 0, 0, zero, zero, tol));
        assertEquals(TallyCalculator.Status.TALLIED, ok.status());
        TallyCalculator.Result bad = TallyCalculator.evaluate(new TallyCalculator.Input(bank, books, 1, 1, 1,
                new BigDecimal("400.00"), new BigDecimal("400.00"), 2, 0, 0, zero, zero, tol));
        assertEquals(TallyCalculator.Status.NOT_TALLIED, bad.status());
        assertEquals(3, bad.reasons().size());
        // bank shows an extra -250 bank charge the books haven't recorded; a reviewer explains it
        TallyCalculator.SideTotals bank2 = new TallyCalculator.SideTotals("Bank", 3, new BigDecimal("1000.00"), new BigDecimal("650.00"));
        TallyCalculator.Result explained = TallyCalculator.evaluate(new TallyCalculator.Input(bank2, books, 2, 0, 0,
                zero, zero, 0, 0, 1, new BigDecimal("-250.00"), zero, tol));
        assertEquals(TallyCalculator.Status.TALLIED, explained.status());
        assertEquals(new BigDecimal("-250.00"), explained.netDifference());
        TallyCalculator.SideTotals none = new TallyCalculator.SideTotals("Bank", 0, zero, zero);
        assertEquals(TallyCalculator.Status.NOT_TALLIED, TallyCalculator.evaluate(new TallyCalculator.Input(none,
                new TallyCalculator.SideTotals("Books", 0, zero, zero), 0, 0, 0, zero, zero, 0, 0, 0, zero, zero, tol)).status(),
                "an empty month must not look reconciled");
    }
}
