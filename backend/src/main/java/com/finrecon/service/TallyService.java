package com.finrecon.service;

import com.finrecon.core.model.Direction;
import com.finrecon.core.report.TallyCalculator;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.ReconException;
import com.finrecon.domain.ReconMatchItem;
import com.finrecon.domain.ReconRules;
import com.finrecon.domain.ReconRun;
import com.finrecon.domain.TxnSource;
import com.finrecon.repo.ExceptionRepository;
import com.finrecon.repo.MatchItemRepository;
import com.finrecon.repo.MatchRepository;
import com.finrecon.repo.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Computes the tally for a (source A, source B, month) from the <i>current</i> state of transactions, matches and
 * exceptions — so it reflects every decision made after the run, not just the run's initial result.
 *
 * <p>Classification of every in-month transaction on each side:
 * <ul>
 *   <li><b>matched</b> — in an AUTO or CONFIRMED match with the other source whose counterparts are in the same month;</li>
 *   <li><b>cross-period</b> — matched, but the counterpart falls in the adjacent month (an automatic timing item);</li>
 *   <li><b>explained</b> — unmatched but resolved by a reviewer as a timing difference, write-off, etc.;</li>
 *   <li><b>pending</b> — in a SUGGESTED match awaiting review;</li>
 *   <li><b>unmatched</b> — everything else.</li>
 * </ul>
 */
@Service
public class TallyService {

    public record Breakdown(TxnSource sourceA, TxnSource sourceB, List<FinTransaction> monthA, List<FinTransaction> monthB,
                            Set<Long> matched, Set<Long> crossPeriod, Set<Long> explained, Set<Long> pending,
                            List<FinTransaction> unmatchedA, List<FinTransaction> unmatchedB,
                            List<ReconException> openExceptions, TallyCalculator.Result result) {
    }

    private final TransactionRepository txns;
    private final MatchItemRepository items;
    private final MatchRepository matches;
    private final ExceptionRepository exceptions;
    private final SourceService sources;
    private final RulesService rules;

    public TallyService(TransactionRepository txns, MatchItemRepository items, MatchRepository matches,
                        ExceptionRepository exceptions, SourceService sources, RulesService rules) {
        this.txns = txns;
        this.items = items;
        this.matches = matches;
        this.exceptions = exceptions;
        this.sources = sources;
        this.rules = rules;
    }

    @Transactional
    public Breakdown compute(ReconRun run) {
        Long org = run.getOrgId();
        TxnSource a = sources.get(org, run.getSourceAId());
        TxnSource b = sources.get(org, run.getSourceBId());
        ReconRules r = rules.getOrCreate(org);
        Set<Enums.TxnStatus> counted = EnumSet.complementOf(EnumSet.of(Enums.TxnStatus.EXCLUDED));
        List<FinTransaction> monthA = txns.findInPeriod(org, a.getId(), run.getPeriodKey(), counted);
        List<FinTransaction> monthB = txns.findInPeriod(org, b.getId(), run.getPeriodKey(), counted);
        Set<Long> inMonth = new HashSet<>();
        monthA.forEach(t -> inMonth.add(t.getId()));
        monthB.forEach(t -> inMonth.add(t.getId()));

        Set<Long> matched = new HashSet<>();
        Set<Long> crossPeriod = new HashSet<>();
        Set<Long> pending = new HashSet<>();
        // Amount differences inside accepted matches (within tolerance, or confirmed by a reviewer) are explained.
        BigDecimal acceptedVariance = BigDecimal.ZERO;
        if (!inMonth.isEmpty()) {
            List<ReconMatchItem> touching = items.findForPair(org, a.getId(), b.getId(), inMonth,
                    EnumSet.of(Enums.MatchStatus.AUTO, Enums.MatchStatus.CONFIRMED));
            Set<Long> matchIds = touching.stream().map(ReconMatchItem::getMatchId).collect(Collectors.toSet());
            Map<Long, List<ReconMatchItem>> byMatch = matchIds.isEmpty() ? Map.of()
                    : items.findByMatchIdIn(matchIds).stream().collect(Collectors.groupingBy(ReconMatchItem::getMatchId));
            Map<Long, FinTransaction> monthIndex = index(monthA);
            monthIndex.putAll(index(monthB));
            for (List<ReconMatchItem> group : byMatch.values()) {
                boolean allInMonth = group.stream().allMatch(i -> inMonth.contains(i.getTransactionId()));
                BigDecimal groupNet = BigDecimal.ZERO;
                for (ReconMatchItem i : group) {
                    if (inMonth.contains(i.getTransactionId())) {
                        (allInMonth ? matched : crossPeriod).add(i.getTransactionId());
                        FinTransaction t = monthIndex.get(i.getTransactionId());
                        if (allInMonth && t != null) {
                            groupNet = "A".equals(i.getSide()) ? groupNet.add(t.signedAmount()) : groupNet.subtract(t.signedAmount());
                        }
                    }
                }
                acceptedVariance = acceptedVariance.add(groupNet);
            }
            items.findForPair(org, a.getId(), b.getId(), inMonth, EnumSet.of(Enums.MatchStatus.SUGGESTED))
                    .forEach(i -> pending.add(i.getTransactionId()));
        }

        Set<Long> rest = new HashSet<>();
        for (Long id : inMonth) {
            if (!matched.contains(id) && !crossPeriod.contains(id) && !pending.contains(id)) {
                rest.add(id);
            }
        }
        Set<Long> explained = new HashSet<>();
        List<ReconException> openForTxns = new ArrayList<>();
        if (!rest.isEmpty()) {
            for (ReconException e : exceptions.findByOrgIdAndTransactionIdInAndStatusIn(org, new ArrayList<>(rest),
                    EnumSet.of(Enums.ExceptionStatus.RESOLVED, Enums.ExceptionStatus.OPEN, Enums.ExceptionStatus.IN_PROGRESS))) {
                boolean missing = e.getType() == Enums.ExceptionType.MISSING_IN_A || e.getType() == Enums.ExceptionType.MISSING_IN_B;
                if (e.getStatus() == Enums.ExceptionStatus.RESOLVED && missing && ExceptionService.EXPLAINING.contains(e.getResolution())) {
                    explained.add(e.getTransactionId());
                } else if (e.getStatus() != Enums.ExceptionStatus.RESOLVED && e.getType() == Enums.ExceptionType.POSSIBLE_DUPLICATE) {
                    openForTxns.add(e);
                }
            }
        }
        List<FinTransaction> unmatchedA = monthA.stream().filter(t -> rest.contains(t.getId()) && !explained.contains(t.getId())).toList();
        List<FinTransaction> unmatchedB = monthB.stream().filter(t -> rest.contains(t.getId()) && !explained.contains(t.getId())).toList();

        List<ReconException> open = new ArrayList<>(run.getStatus() == Enums.RunStatus.SUPERSEDED ? List.of()
                : exceptions.findByRunIdAndStatusIn(run.getId(), EnumSet.of(Enums.ExceptionStatus.OPEN, Enums.ExceptionStatus.IN_PROGRESS)));
        Set<Long> openIds = open.stream().map(ReconException::getId).collect(Collectors.toSet());
        openForTxns.stream().filter(e -> !openIds.contains(e.getId())).forEach(open::add);
        // Open MISSING exceptions duplicate the "unmatched" reason; count only the other kinds as "open exceptions".
        long openNonMissing = open.stream().filter(e -> e.getType() != Enums.ExceptionType.MISSING_IN_A
                && e.getType() != Enums.ExceptionType.MISSING_IN_B && e.getType() != Enums.ExceptionType.MATCH_REVIEW
                && e.getType() != Enums.ExceptionType.AMOUNT_MISMATCH).count();
        long pendingMatches = run.getStatus() == Enums.RunStatus.SUPERSEDED ? 0
                : matches.countByRunIdAndStatus(run.getId(), Enums.MatchStatus.SUGGESTED);

        Set<Long> explainedAll = new HashSet<>(explained);
        explainedAll.addAll(crossPeriod);
        BigDecimal explainedNetA = signedSum(monthA, explainedAll).add(acceptedVariance);
        BigDecimal explainedNetB = signedSum(monthB, explainedAll);
        TallyCalculator.Input in = new TallyCalculator.Input(
                totals(a.getName(), monthA), totals(b.getName(), monthB), matched.size(),
                unmatchedA.size(), unmatchedB.size(), absSum(unmatchedA), absSum(unmatchedB), openNonMissing,
                pendingMatches, explainedAll.size(), explainedNetA, explainedNetB, r.getAmountToleranceAbs());
        TallyCalculator.Result result = TallyCalculator.evaluate(in);
        if (!crossPeriod.isEmpty() || acceptedVariance.signum() != 0) {
            List<String> notes = new ArrayList<>(result.notes());
            if (acceptedVariance.signum() != 0) {
                notes.add(0, "Accepted amount differences inside matches: " + acceptedVariance.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
            }
            if (!crossPeriod.isEmpty()) {
                notes.add(0, crossPeriod.size() + " item(s) matched to the adjacent month (timing differences)");
            }
            result = new TallyCalculator.Result(result.status(), result.netDifference(), result.adjustedDifference(),
                    result.matchRatePct(), result.reasons(), notes);
        }
        return new Breakdown(a, b, monthA, monthB, matched, crossPeriod, explained, pending, unmatchedA, unmatchedB,
                open, result);
    }

    private static TallyCalculator.SideTotals totals(String name, List<FinTransaction> list) {
        BigDecimal in = BigDecimal.ZERO;
        BigDecimal out = BigDecimal.ZERO;
        for (FinTransaction t : list) {
            if (t.getDirection() == Direction.INFLOW) {
                in = in.add(t.getAmount());
            } else {
                out = out.add(t.getAmount());
            }
        }
        return new TallyCalculator.SideTotals(name, list.size(), in, out);
    }

    private static BigDecimal signedSum(List<FinTransaction> list, Set<Long> ids) {
        return list.stream().filter(t -> ids.contains(t.getId())).map(FinTransaction::signedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal absSum(List<FinTransaction> list) {
        return list.stream().map(FinTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static Map<Long, FinTransaction> index(List<FinTransaction> list) {
        Map<Long, FinTransaction> m = new HashMap<>();
        list.forEach(t -> m.put(t.getId(), t));
        return m;
    }
}
