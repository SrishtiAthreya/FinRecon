package com.finrecon.core.match;

import com.finrecon.core.normalize.Similarity;

import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reconciles two sets of transactions (left = e.g. bank, right = e.g. ledger).
 *
 * <h2>Algorithm</h2>
 * <ol>
 *   <li><b>Candidate generation</b>: for each left item, right items with the same direction and currency whose
 *       amount is within tolerance and date within the window (found via a sorted amount index, O(n log n)),
 *       plus any right item sharing a reference token (invoice no, UTR) even if amount/date drifted.</li>
 *   <li><b>Scoring</b>: weighted evidence — amount 40%, date 20%, reference 25%, counterparty 15%. When neither
 *       side carries a shared reference the reference weight is left out instead of counted as zero, so a
 *       bank line without an invoice number isn't penalised.</li>
 *   <li><b>Global greedy assignment</b>: all candidate pairs sorted by score (ties: closer date, then id) and
 *       accepted if both items are still free. Deterministic, and avoids the "first come first served" errors
 *       of per-row matching.</li>
 *   <li><b>Identity rule</b>: an automatic match also needs a shared reference or a matching counterparty;
 *       equal amount and close date alone only produce a suggestion.</li>
 *   <li><b>Ambiguity guard</b>: if an item has a second candidate within 3 points of the best, an otherwise
 *       automatic match is downgraded to a suggestion — the engine never guesses between look-alikes.</li>
 *   <li><b>Group matching</b>: leftover items are tried as 1:N and N:1 (one bank payment settling several
 *       invoices) with a bounded subset-sum search over same-party candidates.</li>
 * </ol>
 */
public final class MatchEngine {

    private static final double W_AMOUNT = 0.40;
    private static final double W_DATE = 0.20;
    private static final double W_REF = 0.25;
    private static final double W_NAME = 0.15;
    private static final double AMBIGUITY_GAP = 3.0;
    private static final double MIN_AUTO_NAME = 0.7;
    private static final int GROUP_CANDIDATE_LIMIT = 15;

    private final MatchConfig config;

    public MatchEngine(MatchConfig config) {
        this.config = config;
    }

    private record Pair(MatchItem left, MatchItem right, double score, BigDecimal diff, long days,
                        Map<String, Double> factors, List<String> reasons) {
    }

    public MatchOutcome reconcile(List<MatchItem> left, List<MatchItem> right) {
        List<Pair> pairs = candidatePairs(left, right);

        // all candidate pairs per item, for the ambiguity guard
        Map<Long, List<Pair>> byLeft = new HashMap<>();
        Map<Long, List<Pair>> byRight = new HashMap<>();
        for (Pair p : pairs) {
            byLeft.computeIfAbsent(p.left().id(), k -> new ArrayList<>()).add(p);
            byRight.computeIfAbsent(p.right().id(), k -> new ArrayList<>()).add(p);
        }

        pairs.sort(Comparator.comparingDouble(Pair::score).reversed()
                .thenComparingLong(Pair::days)
                .thenComparingLong(p -> p.left().id())
                .thenComparingLong(p -> p.right().id()));

        Set<Long> usedLeft = new HashSet<>();
        Set<Long> usedRight = new HashSet<>();
        List<ProposedMatch> matches = new ArrayList<>();
        for (Pair p : pairs) {
            if (p.score() < config.suggestScore()) {
                break;
            }
            if (usedLeft.contains(p.left().id()) || usedRight.contains(p.right().id())) {
                continue;
            }
            usedLeft.add(p.left().id());
            usedRight.add(p.right().id());
            List<String> reasons = new ArrayList<>(p.reasons());
            boolean withinTolerance = p.diff().compareTo(config.toleranceFor(p.left().amount())) <= 0
                    && p.days() <= config.dateToleranceDays();
            boolean ambiguous = isAmbiguous(p, byLeft.get(p.left().id()), false, usedRight)
                    || isAmbiguous(p, byRight.get(p.right().id()), true, usedLeft);
            // Amount + date alone never auto-match: also require identity evidence (shared reference or same party).
            boolean identity = p.factors().containsKey("reference") || p.factors().get("counterparty") >= MIN_AUTO_NAME;
            ProposedMatch.Status status = ProposedMatch.Status.SUGGESTED;
            if (p.score() >= config.autoMatchScore() && withinTolerance && !ambiguous && identity) {
                status = ProposedMatch.Status.AUTO;
            } else if (!identity && p.score() >= config.autoMatchScore()) {
                reasons.add("no shared reference and counterparty names differ — confirm to teach FinRecon this alias");
            } else if (ambiguous) {
                reasons.add("ambiguous: another candidate scored within " + (int) AMBIGUITY_GAP + " points");
            } else if (!withinTolerance) {
                reasons.add("outside tolerance, matched on reference — review the difference");
            }
            matches.add(new ProposedMatch(List.of(p.left().id()), List.of(p.right().id()),
                    ProposedMatch.Type.ONE_TO_ONE, status, round(p.score()), p.diff(), p.days(), p.factors(), reasons));
        }

        if (config.groupMatching()) {
            matches.addAll(groupMatches(left, right, usedLeft, usedRight, false));
            matches.addAll(groupMatches(right, left, usedRight, usedLeft, true));
        }

        List<Long> unmatchedLeft = left.stream().map(MatchItem::id).filter(id -> !usedLeft.contains(id)).toList();
        List<Long> unmatchedRight = right.stream().map(MatchItem::id).filter(id -> !usedRight.contains(id)).toList();
        return new MatchOutcome(matches, unmatchedLeft, unmatchedRight);
    }

    // ------------------------------------------------------------------------------------------------ candidates

    private List<Pair> candidatePairs(List<MatchItem> left, List<MatchItem> right) {
        List<MatchItem> byAmount = new ArrayList<>(right);
        byAmount.sort(Comparator.comparing(MatchItem::amount));
        Map<String, List<MatchItem>> byRef = new HashMap<>();
        for (MatchItem r : right) {
            for (String t : safe(r.refTokens())) {
                if (t.length() >= 4) {
                    byRef.computeIfAbsent(t, k -> new ArrayList<>()).add(r);
                }
            }
        }
        List<Pair> pairs = new ArrayList<>();
        for (MatchItem l : left) {
            Map<Long, MatchItem> cands = new LinkedHashMap<>();
            BigDecimal tol = config.toleranceFor(l.amount());
            int from = lowerBound(byAmount, l.amount().subtract(tol));
            for (int i = from; i < byAmount.size(); i++) {
                MatchItem r = byAmount.get(i);
                if (r.amount().compareTo(l.amount().add(tol)) > 0) {
                    break;
                }
                if (Math.abs(ChronoUnit.DAYS.between(l.date(), r.date())) <= config.dateToleranceDays()) {
                    cands.put(r.id(), r);
                }
            }
            for (String t : safe(l.refTokens())) {
                for (MatchItem r : byRef.getOrDefault(t, List.of())) {
                    if (Math.abs(ChronoUnit.DAYS.between(l.date(), r.date())) <= config.dateToleranceDays() * 3L + 7) {
                        cands.putIfAbsent(r.id(), r);
                    }
                }
            }
            for (MatchItem r : cands.values()) {
                Pair p = score(l, r);
                if (p != null) {
                    pairs.add(p);
                }
            }
        }
        return pairs;
    }

    /** Scores one left/right pair; returns null when hard constraints fail. */
    Pair score(MatchItem l, MatchItem r) {
        if (l.direction() != r.direction() || !Objects.equals(l.currency(), r.currency())) {
            return null;
        }
        BigDecimal diff = l.amount().subtract(r.amount()).abs();
        BigDecimal tol = config.toleranceFor(l.amount().max(r.amount()));
        long days = Math.abs(ChronoUnit.DAYS.between(l.date(), r.date()));
        Set<String> shared = new HashSet<>(safe(l.refTokens()));
        shared.retainAll(safe(r.refTokens()));
        shared.removeIf(t -> t.length() < 4);
        boolean sharedRef = !shared.isEmpty();

        double amountScore;
        if (diff.signum() == 0) {
            amountScore = 1.0;
        } else if (diff.compareTo(tol) <= 0) {
            amountScore = 1.0 - 0.3 * diff.doubleValue() / Math.max(0.01, tol.doubleValue());
        } else if (sharedRef) {
            amountScore = Math.max(0, 0.4 - diff.doubleValue() / Math.max(0.01, l.amount().doubleValue()));
        } else {
            return null;
        }
        int window = Math.max(1, config.dateToleranceDays());
        double dateScore = days <= config.dateToleranceDays()
                ? 1.0 - 0.5 * days / window
                : Math.max(0, 0.3 - 0.05 * (days - config.dateToleranceDays()));
        double nameScore = nameScore(l, r);

        Map<String, Double> factors = new LinkedHashMap<>();
        factors.put("amount", round2(amountScore));
        factors.put("date", round2(dateScore));
        factors.put("counterparty", round2(nameScore));
        double weighted = W_AMOUNT * amountScore + W_DATE * dateScore + W_NAME * nameScore;
        double weights = W_AMOUNT + W_DATE + W_NAME;
        if (sharedRef) {
            factors.put("reference", 1.0);
            weighted += W_REF;
            weights += W_REF;
        }
        double score = 100.0 * weighted / weights;

        List<String> reasons = new ArrayList<>();
        reasons.add(diff.signum() == 0 ? "amounts equal" : "amount differs by " + diff.toPlainString());
        reasons.add(days == 0 ? "same date" : days + " day(s) apart");
        if (sharedRef) {
            reasons.add("shared reference " + shared.iterator().next());
        }
        if (nameScore >= 0.8) {
            reasons.add("counterparty matches");
        } else if (nameScore < 0.4) {
            reasons.add("counterparty differs");
        }
        return new Pair(l, r, score, diff, days, factors, reasons);
    }

    private double nameScore(MatchItem l, MatchItem r) {
        if (l.counterparty() != null && r.counterparty() != null && config.aliases().test(l.counterparty(), r.counterparty())) {
            return 1.0;
        }
        double cp = Similarity.names(l.counterparty(), r.counterparty());
        double cross = Math.max(Similarity.names(l.counterparty(), r.description()),
                Similarity.names(l.description(), r.counterparty())) * 0.9;
        return Math.max(cp, cross);
    }

    // ------------------------------------------------------------------------------------------------ groups

    /**
     * For each unmatched "one" item, look for 2..maxGroupSize unmatched "many" items from the same party whose
     * sum equals it within tolerance. When {@code reversed}, "one" is from the right side (N:1).
     */
    private List<ProposedMatch> groupMatches(List<MatchItem> ones, List<MatchItem> manys, Set<Long> usedOnes,
                                             Set<Long> usedManys, boolean reversed) {
        List<ProposedMatch> out = new ArrayList<>();
        for (MatchItem one : ones) {
            if (usedOnes.contains(one.id())) {
                continue;
            }
            BigDecimal tol = config.toleranceFor(one.amount());
            List<MatchItem> pool = new ArrayList<>();
            for (MatchItem m : manys) {
                if (usedManys.contains(m.id()) || m.direction() != one.direction()
                        || !Objects.equals(m.currency(), one.currency())
                        || m.amount().compareTo(one.amount()) >= 0
                        || Math.abs(ChronoUnit.DAYS.between(one.date(), m.date())) > config.dateToleranceDays() * 2L + 2) {
                    continue;
                }
                double sim = nameScore(one, m);
                Set<String> shared = new HashSet<>(safe(one.refTokens()));
                shared.retainAll(safe(m.refTokens()));
                if (sim >= 0.75 || !shared.isEmpty()) {
                    pool.add(m);
                }
            }
            if (pool.size() < 2) {
                continue;
            }
            pool.sort(Comparator.comparingLong((MatchItem m) -> Math.abs(ChronoUnit.DAYS.between(one.date(), m.date())))
                    .thenComparingLong(MatchItem::id));
            if (pool.size() > GROUP_CANDIDATE_LIMIT) {
                pool = new ArrayList<>(pool.subList(0, GROUP_CANDIDATE_LIMIT));
            }
            pool.sort(Comparator.comparing(MatchItem::amount).reversed());
            List<MatchItem> best = findSubset(pool, one.amount(), tol);
            if (best == null) {
                continue;
            }
            usedOnes.add(one.id());
            best.forEach(m -> usedManys.add(m.id()));
            BigDecimal sum = best.stream().map(MatchItem::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal diff = one.amount().subtract(sum).abs();
            double avgName = best.stream().mapToDouble(m -> nameScore(one, m)).average().orElse(0);
            long maxDays = best.stream().mapToLong(m -> Math.abs(ChronoUnit.DAYS.between(one.date(), m.date()))).max().orElse(0);
            double score = Math.min(95, 65 + 20 * avgName + (diff.signum() == 0 ? 10 : 0));
            Map<String, Double> factors = new LinkedHashMap<>();
            factors.put("amount", diff.signum() == 0 ? 1.0 : 0.9);
            factors.put("counterparty", round2(avgName));
            factors.put("groupSize", (double) best.size());
            List<String> reasons = List.of("sum of " + best.size() + " items = " + sum.toPlainString(),
                    "needs review: grouped match");
            List<Long> oneIds = List.of(one.id());
            List<Long> manyIds = best.stream().map(MatchItem::id).toList();
            out.add(new ProposedMatch(reversed ? manyIds : oneIds, reversed ? oneIds : manyIds,
                    reversed ? ProposedMatch.Type.MANY_TO_ONE : ProposedMatch.Type.ONE_TO_MANY,
                    ProposedMatch.Status.SUGGESTED, round(score), diff, maxDays, factors, reasons));
        }
        return out;
    }

    /** Bounded DFS subset-sum: smallest difference wins, then fewer items. Pool is sorted by amount desc. */
    @SuppressWarnings("unchecked")
    private List<MatchItem> findSubset(List<MatchItem> pool, BigDecimal target, BigDecimal tol) {
        List<MatchItem>[] best = new List[]{null};
        BigDecimal[] bestDiff = {null};
        dfs(pool, 0, new ArrayList<>(), BigDecimal.ZERO, target, tol, best, bestDiff);
        return best[0];
    }

    private void dfs(List<MatchItem> pool, int start, List<MatchItem> chosen, BigDecimal sum, BigDecimal target,
                     BigDecimal tol, List<MatchItem>[] best, BigDecimal[] bestDiff) {
        if (chosen.size() >= 2) {
            BigDecimal diff = target.subtract(sum).abs();
            if (diff.compareTo(tol) <= 0 && (bestDiff[0] == null || diff.compareTo(bestDiff[0]) < 0
                    || (diff.compareTo(bestDiff[0]) == 0 && chosen.size() < best[0].size()))) {
                best[0] = new ArrayList<>(chosen);
                bestDiff[0] = diff;
            }
        }
        if (chosen.size() >= config.maxGroupSize() || (bestDiff[0] != null && bestDiff[0].signum() == 0)) {
            return;
        }
        for (int i = start; i < pool.size(); i++) {
            BigDecimal next = sum.add(pool.get(i).amount());
            if (next.compareTo(target.add(tol)) > 0) {
                continue; // too big; smaller items later in the list may still fit
            }
            chosen.add(pool.get(i));
            dfs(pool, i + 1, chosen, next, target, tol, best, bestDiff);
            chosen.remove(chosen.size() - 1);
        }
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /**
     * A pair is ambiguous when a competing candidate for the same item scores within the gap — unless that
     * competitor is an exact clone of the chosen counterpart (same amount, date and party), in which case
     * either assignment gives the same books and there is nothing for a human to decide.
     */
    private boolean isAmbiguous(Pair chosen, List<Pair> competing, boolean sameRight, Set<Long> taken) {
        if (competing == null) {
            return false;
        }
        MatchItem pick = sameRight ? chosen.left() : chosen.right();
        for (Pair other : competing) {
            // a higher-scoring competitor lost its counterpart to an even better pair, so it isn't available
            if (other == chosen || other.score() < config.suggestScore() || other.score() > chosen.score()
                    || chosen.score() - other.score() >= AMBIGUITY_GAP) {
                continue;
            }
            MatchItem alt = sameRight ? other.left() : other.right();
            if (alt.id() != pick.id() && taken.contains(alt.id())) {
                continue; // already committed to a better match
            }
            boolean clone = alt.amount().compareTo(pick.amount()) == 0 && alt.date().equals(pick.date())
                    && Objects.equals(alt.counterparty(), pick.counterparty());
            if (!clone) {
                return true;
            }
        }
        return false;
    }

    private static int lowerBound(List<MatchItem> sorted, BigDecimal value) {
        int lo = 0;
        int hi = sorted.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted.get(mid).amount().compareTo(value) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static Set<String> safe(Set<String> s) {
        return s == null ? Set.of() : s;
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
