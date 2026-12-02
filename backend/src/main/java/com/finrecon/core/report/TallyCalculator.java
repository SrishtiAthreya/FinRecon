package com.finrecon.core.report;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Decides whether two sources "tally" for a period.
 *
 * <p>TALLIED requires: (1) the net totals agree once explained reconciling items are taken out (timing
 * differences, accepted write-offs — the classic bank-reconciliation statement), (2) no item is left
 * unexplained, (3) no suggestion or exception is still open. A NOT_TALLIED result always lists concrete reasons.
 */
public final class TallyCalculator {

    public enum Status { TALLIED, NOT_TALLIED }

    public record SideTotals(String name, long count, BigDecimal inflow, BigDecimal outflow) {
        public BigDecimal net() {
            return inflow.subtract(outflow);
        }
    }

    /**
     * @param explainedNetLeft  signed net of left items without a counterpart that a reviewer explained
     * @param explainedNetRight signed net of right items without a counterpart that a reviewer explained
     */
    public record Input(SideTotals left, SideTotals right, long matchedCount, long unmatchedLeft, long unmatchedRight,
                        BigDecimal unmatchedLeftAmount, BigDecimal unmatchedRightAmount, long openExceptions,
                        long pendingSuggestions, long explainedCount, BigDecimal explainedNetLeft,
                        BigDecimal explainedNetRight, BigDecimal tolerance) {
    }

    public record Result(Status status, BigDecimal netDifference, BigDecimal adjustedDifference, double matchRatePct,
                         List<String> reasons, List<String> notes) {
    }

    private TallyCalculator() {
    }

    private static String fmt(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    public static Result evaluate(Input in) {
        BigDecimal netDiff = in.left().net().subtract(in.right().net());
        BigDecimal adjusted = netDiff.subtract(in.explainedNetLeft()).add(in.explainedNetRight());
        List<String> reasons = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (in.left().count() == 0 && in.right().count() == 0) {
            reasons.add("No transactions in either source for this period");
        }
        if (adjusted.abs().compareTo(in.tolerance()) > 0) {
            reasons.add("Net totals differ by " + fmt(adjusted) + " after reconciling items ("
                    + in.left().name() + " " + fmt(in.left().net()) + " vs " + in.right().name() + " "
                    + fmt(in.right().net()) + ")");
        }
        if (in.unmatchedLeft() > 0) {
            reasons.add(in.unmatchedLeft() + " " + in.left().name() + " transaction(s) worth "
                    + fmt(in.unmatchedLeftAmount()) + " have no match in " + in.right().name());
        }
        if (in.unmatchedRight() > 0) {
            reasons.add(in.unmatchedRight() + " " + in.right().name() + " transaction(s) worth "
                    + fmt(in.unmatchedRightAmount()) + " have no match in " + in.left().name());
        }
        if (in.pendingSuggestions() > 0) {
            reasons.add(in.pendingSuggestions() + " suggested match(es) awaiting review");
        }
        if (in.openExceptions() > 0) {
            reasons.add(in.openExceptions() + " open exception(s)");
        }
        if (in.explainedCount() > 0) {
            notes.add(in.explainedCount() + " reconciling item(s) explained by reviewers (net "
                    + fmt(in.explainedNetLeft().subtract(in.explainedNetRight())) + ")");
        }
        if (netDiff.signum() != 0 && adjusted.abs().compareTo(in.tolerance()) <= 0) {
            notes.add("Raw net difference " + fmt(netDiff) + " is fully explained");
        }
        long total = in.left().count() + in.right().count();
        long unmatched = in.unmatchedLeft() + in.unmatchedRight();
        double rate = total == 0 ? 100.0 : Math.round(1000.0 * (total - unmatched) / total) / 10.0;
        return new Result(reasons.isEmpty() ? Status.TALLIED : Status.NOT_TALLIED, netDiff, adjusted, rate, reasons, notes);
    }
}
