package com.finrecon.service;

import com.finrecon.core.match.MatchConfig;
import com.finrecon.core.match.MatchEngine;
import com.finrecon.core.match.MatchItem;
import com.finrecon.core.match.MatchOutcome;
import com.finrecon.core.match.ProposedMatch;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.ReconException;
import com.finrecon.domain.ReconMatch;
import com.finrecon.domain.ReconMatchItem;
import com.finrecon.domain.ReconRules;
import com.finrecon.domain.ReconRun;
import com.finrecon.domain.TxnSource;
import com.finrecon.repo.ExceptionRepository;
import com.finrecon.repo.MatchItemRepository;
import com.finrecon.repo.MatchRepository;
import com.finrecon.repo.RunRepository;
import com.finrecon.repo.TransactionRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import com.finrecon.web.Dtos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Runs reconciliation between two sources for a month and manages the human decisions that follow.
 *
 * <p>Re-running a period is safe: the previous run's machine-made (AUTO/SUGGESTED) matches are released and its
 * open exceptions superseded, while human decisions (CONFIRMED and MANUAL matches) are kept and their
 * transactions are not re-matched. Runs can also be made idempotent with an {@code Idempotency-Key} header.
 */
@Service
public class ReconciliationService {

    private static final Set<Enums.ExceptionStatus> OPEN = EnumSet.of(Enums.ExceptionStatus.OPEN, Enums.ExceptionStatus.IN_PROGRESS);

    private final RunRepository runs;
    private final MatchRepository matches;
    private final MatchItemRepository items;
    private final ExceptionRepository exceptions;
    private final TransactionRepository txns;
    private final SourceService sources;
    private final RulesService rules;
    private final PeriodService periods;
    private final LearningService learning;
    private final AuditService audit;
    private final Jsons json;
    private final TallyService tally;

    public ReconciliationService(RunRepository runs, MatchRepository matches, MatchItemRepository items,
                                 ExceptionRepository exceptions, TransactionRepository txns, SourceService sources,
                                 RulesService rules, PeriodService periods, LearningService learning,
                                 AuditService audit, Jsons json, TallyService tally) {
        this.runs = runs;
        this.matches = matches;
        this.items = items;
        this.exceptions = exceptions;
        this.txns = txns;
        this.sources = sources;
        this.rules = rules;
        this.periods = periods;
        this.learning = learning;
        this.audit = audit;
        this.json = json;
        this.tally = tally;
    }

    // ============================================================================================ run

    @Transactional
    public ReconRun run(AuthUser user, Dtos.RunRequest req, String idempotencyKey) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            var prior = runs.findByOrgIdAndIdempotencyKey(user.orgId(), idempotencyKey.trim());
            if (prior.isPresent()) {
                return prior.get();
            }
        }
        if (req.sourceAId().equals(req.sourceBId())) {
            throw ApiException.badRequest("Choose two different sources");
        }
        TxnSource a = sources.get(user.orgId(), req.sourceAId());
        TxnSource b = sources.get(user.orgId(), req.sourceBId());
        if (periods.isClosed(user.orgId(), req.periodKey())) {
            throw ApiException.conflict("Period " + req.periodKey() + " is closed");
        }
        Set<Enums.TxnStatus> present = EnumSet.complementOf(EnumSet.of(Enums.TxnStatus.EXCLUDED));
        if (txns.findInPeriod(user.orgId(), a.getId(), req.periodKey(), present).isEmpty()
                && txns.findInPeriod(user.orgId(), b.getId(), req.periodKey(), present).isEmpty()) {
            throw ApiException.badRequest("Neither " + a.getName() + " nor " + b.getName() + " has transactions in "
                    + req.periodKey() + ". Import data for that month or pick another month.");
        }
        ReconRules r = rules.getOrCreate(user.orgId());
        int superseded = supersedePreviousRuns(user, req.periodKey(), a.getId(), b.getId());

        ReconRun run = new ReconRun();
        run.setOrgId(user.orgId());
        run.setPeriodKey(req.periodKey());
        run.setSourceAId(a.getId());
        run.setSourceBId(b.getId());
        run.setStatus(Enums.RunStatus.RUNNING);
        run.setIdempotencyKey(idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim());
        run.setCreatedBy(user.userId());
        run.setStartedAt(Instant.now());
        run.setRulesSnapshot(json.write(rules.snapshot(r)));
        runs.save(run);

        // Load the month, widened by the date tolerance so month-end items can match early next-month items.
        YearMonth ym = YearMonth.parse(req.periodKey());
        LocalDate from = ym.atDay(1).minusDays(r.getDateToleranceDays());
        LocalDate to = ym.atEndOfMonth().plusDays(r.getDateToleranceDays());
        EnumSet<Enums.TxnStatus> eligible = EnumSet.of(Enums.TxnStatus.UNRECONCILED);
        List<FinTransaction> left = txns.findForMatching(user.orgId(), a.getId(), from, to, eligible);
        List<FinTransaction> right = txns.findForMatching(user.orgId(), b.getId(), from, to, eligible);
        Map<Long, FinTransaction> byId = new HashMap<>();
        left.forEach(t -> byId.put(t.getId(), t));
        right.forEach(t -> byId.put(t.getId(), t));

        MatchConfig cfg = rules.toMatchConfig(r, learning.aliasPredicate(user.orgId()));
        MatchOutcome outcome = new MatchEngine(cfg).reconcile(toItems(left), toItems(right));

        int auto = 0;
        int suggested = 0;
        Instant now = Instant.now();
        for (ProposedMatch pm : outcome.matches()) {
            ReconMatch m = new ReconMatch();
            m.setOrgId(user.orgId());
            m.setRunId(run.getId());
            m.setMatchType(Enums.MatchType.valueOf(pm.type().name()));
            m.setStatus(pm.status() == ProposedMatch.Status.AUTO ? Enums.MatchStatus.AUTO : Enums.MatchStatus.SUGGESTED);
            m.setScore(BigDecimal.valueOf(pm.score()));
            m.setAmountDifference(pm.amountDifference());
            m.setDateDifferenceDays((int) pm.dateDifferenceDays());
            m.setExplanationJson(json.write(Map.of("factors", pm.factors(), "reasons", pm.reasons())));
            m.setCreatedAt(now);
            matches.save(m);
            saveItems(m.getId(), pm.leftIds(), pm.rightIds());
            Enums.TxnStatus newStatus = m.getStatus() == Enums.MatchStatus.AUTO ? Enums.TxnStatus.MATCHED : Enums.TxnStatus.IN_REVIEW;
            pm.leftIds().forEach(id -> byId.get(id).setStatus(newStatus));
            pm.rightIds().forEach(id -> byId.get(id).setStatus(newStatus));

            FinTransaction anchor = byId.get(pm.leftIds().get(0));
            BigDecimal tol = cfg.toleranceFor(anchor.getAmount());
            if (m.getStatus() == Enums.MatchStatus.AUTO) {
                auto++;
                if (pm.amountDifference().signum() != 0) {
                    // within tolerance: recorded for transparency, resolved automatically
                    ReconException e = exception(user.orgId(), run, Enums.ExceptionType.AMOUNT_VARIANCE, Enums.Severity.LOW,
                            null, m.getId(), pm.amountDifference(), req.periodKey(),
                            "Matched within tolerance; difference " + pm.amountDifference().toPlainString());
                    e.setStatus(Enums.ExceptionStatus.RESOLVED);
                    e.setResolution(Enums.Resolution.ACCEPTED_VARIANCE);
                    e.setResolutionNote("Auto-accepted: within configured amount tolerance");
                    e.setResolvedAt(now);
                    exceptions.save(e);
                }
            } else {
                suggested++;
                boolean amountOff = pm.amountDifference().compareTo(tol) > 0;
                exceptions.save(exception(user.orgId(), run,
                        amountOff ? Enums.ExceptionType.AMOUNT_MISMATCH : Enums.ExceptionType.MATCH_REVIEW,
                        severity(anchor.getAmount(), r, amountOff), null, m.getId(),
                        amountOff ? pm.amountDifference() : anchor.getAmount(), req.periodKey(),
                        String.format("%s match scored %.1f: %s", pm.type(), pm.score(), String.join("; ", pm.reasons()))));
            }
        }

        // Unmatched items inside the month become exceptions; items from the widened edges belong to other months.
        // Explanations given in earlier runs (timing difference, write-off...) carry over to this run.
        List<Long> unmatchedIds = new ArrayList<>(outcome.unmatchedLeft());
        unmatchedIds.addAll(outcome.unmatchedRight());
        Set<Long> alreadyExplained = unmatchedIds.isEmpty() ? Set.of() : exceptions
                .findByOrgIdAndTransactionIdInAndStatusIn(user.orgId(), unmatchedIds, EnumSet.of(Enums.ExceptionStatus.RESOLVED))
                .stream()
                .filter(e -> (e.getType() == Enums.ExceptionType.MISSING_IN_A || e.getType() == Enums.ExceptionType.MISSING_IN_B)
                        && ExceptionService.EXPLAINING.contains(e.getResolution()))
                .map(ReconException::getTransactionId).collect(Collectors.toSet());
        int unmatchedA = 0;
        int unmatchedB = 0;
        for (Long id : outcome.unmatchedLeft()) {
            FinTransaction t = byId.get(id);
            if (req.periodKey().equals(t.getPeriodKey()) && !alreadyExplained.contains(id)) {
                unmatchedA++;
                exceptions.save(exception(user.orgId(), run, Enums.ExceptionType.MISSING_IN_B, severity(t.getAmount(), r, false),
                        t.getId(), null, t.getAmount(), req.periodKey(), describe(t) + " has no counterpart in " + b.getName()));
            }
        }
        for (Long id : outcome.unmatchedRight()) {
            FinTransaction t = byId.get(id);
            if (req.periodKey().equals(t.getPeriodKey()) && !alreadyExplained.contains(id)) {
                unmatchedB++;
                exceptions.save(exception(user.orgId(), run, Enums.ExceptionType.MISSING_IN_A, severity(t.getAmount(), r, false),
                        t.getId(), null, t.getAmount(), req.periodKey(), describe(t) + " has no counterpart in " + a.getName()));
            }
        }

        // Period totals over everything in the month (including items matched by earlier, confirmed decisions)
        Set<Enums.TxnStatus> counted = EnumSet.complementOf(EnumSet.of(Enums.TxnStatus.EXCLUDED));
        List<FinTransaction> monthA = txns.findInPeriod(user.orgId(), a.getId(), req.periodKey(), counted);
        List<FinTransaction> monthB = txns.findInPeriod(user.orgId(), b.getId(), req.periodKey(), counted);
        run.setCountA(monthA.size());
        run.setCountB(monthB.size());
        run.setInflowA(sum(monthA, com.finrecon.core.model.Direction.INFLOW));
        run.setOutflowA(sum(monthA, com.finrecon.core.model.Direction.OUTFLOW));
        run.setInflowB(sum(monthB, com.finrecon.core.model.Direction.INFLOW));
        run.setOutflowB(sum(monthB, com.finrecon.core.model.Direction.OUTFLOW));
        run.setAutoMatched(auto);
        run.setSuggested(suggested);
        run.setUnmatchedA(unmatchedA);
        run.setUnmatchedB(unmatchedB);
        long suspects = monthA.stream().filter(t -> t.getStatus() == Enums.TxnStatus.DUPLICATE_SUSPECT).count()
                + monthB.stream().filter(t -> t.getStatus() == Enums.TxnStatus.DUPLICATE_SUSPECT).count();
        List<String> notes = new ArrayList<>();
        if (superseded > 0) {
            notes.add("Replaced " + superseded + " earlier run(s); confirmed decisions were kept");
        }
        if (suspects > 0) {
            notes.add(suspects + " suspected duplicate(s) were held back from matching until reviewed");
        }
        run.setMessage(notes.isEmpty() ? null : String.join(". ", notes));
        run.setStatus(Enums.RunStatus.COMPLETED);
        run.setFinishedAt(Instant.now());
        run.setTallyStatus(tally.compute(run).result().status().name());
        audit.log(user, "RECON_RUN", "ReconRun", run.getId(), AuditService.kv("period", req.periodKey(),
                "sourceA", a.getName(), "sourceB", b.getName(), "autoMatched", auto, "suggested", suggested,
                "unmatchedA", unmatchedA, "unmatchedB", unmatchedB, "rules", rules.snapshot(r)));
        return run;
    }

    private int supersedePreviousRuns(AuthUser user, String period, Long a, Long b) {
        List<ReconRun> previous = runs.findByOrgIdAndPeriodKeyAndSourceAIdAndSourceBIdAndStatusIn(user.orgId(), period, a, b,
                EnumSet.of(Enums.RunStatus.COMPLETED, Enums.RunStatus.RUNNING));
        for (ReconRun old : previous) {
            List<ReconMatch> machineMade = matches.findByRunIdAndStatusIn(old.getId(),
                    EnumSet.of(Enums.MatchStatus.AUTO, Enums.MatchStatus.SUGGESTED));
            if (!machineMade.isEmpty()) {
                List<ReconMatchItem> its = items.findByMatchIdIn(machineMade.stream().map(ReconMatch::getId).toList());
                List<FinTransaction> affected = txns.findByIdInAndOrgId(its.stream().map(ReconMatchItem::getTransactionId).toList(), user.orgId());
                for (FinTransaction t : affected) {
                    if (t.getStatus() == Enums.TxnStatus.MATCHED || t.getStatus() == Enums.TxnStatus.IN_REVIEW) {
                        t.setStatus(Enums.TxnStatus.UNRECONCILED);
                    }
                }
                for (ReconMatch m : machineMade) {
                    m.setStatus(Enums.MatchStatus.REJECTED);
                    m.setNote("Superseded by a newer run");
                }
            }
            for (ReconException e : exceptions.findByRunIdAndStatusIn(old.getId(), OPEN)) {
                e.setStatus(Enums.ExceptionStatus.SUPERSEDED);
            }
            old.setStatus(Enums.RunStatus.SUPERSEDED);
        }
        return previous.size();
    }

    // ============================================================================================ decisions

    @Transactional
    public ReconMatch confirm(AuthUser user, Long matchId, String note) {
        ReconMatch m = matches.findByIdAndOrgId(matchId, user.orgId()).orElseThrow(() -> ApiException.notFound("Match"));
        if (m.getStatus() != Enums.MatchStatus.AUTO && m.getStatus() != Enums.MatchStatus.SUGGESTED) {
            throw ApiException.conflict("Match is already " + m.getStatus());
        }
        ReconRun run = requireActiveRun(m.getRunId());
        assertOpen(user.orgId(), run.getPeriodKey());
        List<FinTransaction> involved = involved(user.orgId(), m.getId());
        involved.forEach(t -> t.setStatus(Enums.TxnStatus.MATCHED));
        m.setStatus(Enums.MatchStatus.CONFIRMED);
        m.setNote(IngestionService.truncate(note, 500));
        m.setDecidedBy(user.userId());
        m.setDecidedAt(Instant.now());
        for (ReconException e : exceptions.findByOrgIdAndMatchIdAndStatusIn(user.orgId(), m.getId(), OPEN)) {
            resolve(e, user, e.getType() == Enums.ExceptionType.AMOUNT_MISMATCH
                    ? Enums.Resolution.ACCEPTED_VARIANCE : Enums.Resolution.MATCHED_MANUALLY, "Match confirmed");
        }
        learnAliases(user.orgId(), m.getId());
        run.setTallyStatus(tally.compute(run).result().status().name());
        audit.log(user, "MATCH_CONFIRMED", "ReconMatch", m.getId(), AuditService.kv("score", m.getScore(), "note", note,
                "transactions", involved.stream().map(FinTransaction::getId).toList()));
        return m;
    }

    @Transactional
    public ReconMatch reject(AuthUser user, Long matchId, String note) {
        ReconMatch m = matches.findByIdAndOrgId(matchId, user.orgId()).orElseThrow(() -> ApiException.notFound("Match"));
        if (m.getStatus() == Enums.MatchStatus.REJECTED) {
            return m;
        }
        ReconRun run = currentRunFor(m.getRunId());
        assertOpen(user.orgId(), run.getPeriodKey());
        ReconRules r = rules.getOrCreate(user.orgId());
        Enums.MatchStatus before = m.getStatus();
        m.setStatus(Enums.MatchStatus.REJECTED);
        m.setNote(IngestionService.truncate(note, 500));
        m.setDecidedBy(user.userId());
        m.setDecidedAt(Instant.now());
        for (ReconException e : exceptions.findByOrgIdAndMatchIdAndStatusIn(user.orgId(), m.getId(), OPEN)) {
            resolve(e, user, Enums.Resolution.OTHER, "Match rejected");
        }
        Map<Long, String> sideOf = items.findByMatchId(m.getId()).stream()
                .collect(Collectors.toMap(ReconMatchItem::getTransactionId, ReconMatchItem::getSide, (x, y) -> x));
        for (FinTransaction t : involved(user.orgId(), m.getId())) {
            t.setStatus(Enums.TxnStatus.UNRECONCILED);
            if (run.getPeriodKey().equals(t.getPeriodKey())) {
                boolean isA = "A".equals(sideOf.get(t.getId()));
                exceptions.save(exception(user.orgId(), run, isA ? Enums.ExceptionType.MISSING_IN_B : Enums.ExceptionType.MISSING_IN_A,
                        severity(t.getAmount(), r, false), t.getId(), null, t.getAmount(), run.getPeriodKey(),
                        describe(t) + " is unmatched after a reviewer rejected the proposed match"));
            }
        }
        run.setTallyStatus(tally.compute(run).result().status().name());
        audit.log(user, "MATCH_REJECTED", "ReconMatch", m.getId(), AuditService.kv("previousStatus", before.name(), "note", note));
        return m;
    }

    @Transactional
    public ReconMatch manualMatch(AuthUser user, Long runId, Dtos.ManualMatchRequest req) {
        ReconRun run = runs.findByIdAndOrgId(runId, user.orgId()).orElseThrow(() -> ApiException.notFound("Run"));
        if (run.getStatus() != Enums.RunStatus.COMPLETED) {
            throw ApiException.conflict("Only the latest completed run can be edited");
        }
        if (periods.isClosed(user.orgId(), run.getPeriodKey())) {
            throw ApiException.conflict("Period is closed");
        }
        Set<Long> overlap = new HashSet<>(req.transactionIdsA());
        overlap.retainAll(req.transactionIdsB());
        if (!overlap.isEmpty()) {
            throw ApiException.badRequest("A transaction can't be on both sides");
        }
        List<FinTransaction> a = loadSide(user.orgId(), req.transactionIdsA(), run.getSourceAId(), "A");
        List<FinTransaction> b = loadSide(user.orgId(), req.transactionIdsB(), run.getSourceBId(), "B");
        Set<String> currencies = new HashSet<>();
        a.forEach(t -> currencies.add(t.getCurrency()));
        b.forEach(t -> currencies.add(t.getCurrency()));
        if (currencies.size() > 1) {
            throw ApiException.badRequest("All transactions in a match must share one currency");
        }
        BigDecimal netA = a.stream().map(FinTransaction::signedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal netB = b.stream().map(FinTransaction::signedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        long maxDays = 0;
        for (FinTransaction x : a) {
            for (FinTransaction y : b) {
                maxDays = Math.max(maxDays, Math.abs(ChronoUnit.DAYS.between(x.getTxnDate(), y.getTxnDate())));
            }
        }
        ReconMatch m = new ReconMatch();
        m.setOrgId(user.orgId());
        m.setRunId(run.getId());
        m.setMatchType(Enums.MatchType.MANUAL);
        m.setStatus(Enums.MatchStatus.CONFIRMED);
        m.setScore(new BigDecimal("100"));
        m.setAmountDifference(netA.subtract(netB).abs());
        m.setDateDifferenceDays((int) maxDays);
        m.setExplanationJson(json.write(Map.of("reasons", List.of("matched manually by " + user.email()))));
        m.setNote(IngestionService.truncate(req.note(), 500));
        m.setDecidedBy(user.userId());
        m.setDecidedAt(Instant.now());
        m.setCreatedAt(Instant.now());
        matches.save(m);
        saveItems(m.getId(), req.transactionIdsA(), req.transactionIdsB());
        List<Long> all = new ArrayList<>(req.transactionIdsA());
        all.addAll(req.transactionIdsB());
        a.forEach(t -> t.setStatus(Enums.TxnStatus.MATCHED));
        b.forEach(t -> t.setStatus(Enums.TxnStatus.MATCHED));
        for (ReconException e : exceptions.findByOrgIdAndTransactionIdInAndStatusIn(user.orgId(), all, OPEN)) {
            resolve(e, user, Enums.Resolution.MATCHED_MANUALLY, "Matched manually in match #" + m.getId());
        }
        if (m.getAmountDifference().signum() != 0) {
            ReconException v = exception(user.orgId(), run, Enums.ExceptionType.AMOUNT_VARIANCE, Enums.Severity.LOW, null,
                    m.getId(), m.getAmountDifference(), run.getPeriodKey(), "Manual match with difference " + m.getAmountDifference().toPlainString());
            resolve(v, user, Enums.Resolution.ACCEPTED_VARIANCE, req.note() == null ? "Accepted in manual match" : req.note());
            exceptions.save(v);
        }
        learnAliases(user.orgId(), m.getId());
        run.setTallyStatus(tally.compute(run).result().status().name());
        audit.log(user, "MATCH_MANUAL", "ReconMatch", m.getId(), AuditService.kv("runId", runId, "sideA", req.transactionIdsA(),
                "sideB", req.transactionIdsB(), "difference", m.getAmountDifference(), "note", req.note()));
        return m;
    }

    // ============================================================================================ queries

    @Transactional(readOnly = true)
    public Page<ReconRun> list(Long orgId, int page, int size) {
        return runs.findByOrgIdOrderByStartedAtDesc(orgId, PageRequest.of(page, Math.min(size, 100)));
    }

    @Transactional(readOnly = true)
    public ReconRun getRun(Long orgId, Long runId) {
        return runs.findByIdAndOrgId(runId, orgId).orElseThrow(() -> ApiException.notFound("Run"));
    }

    /** Run with its matches (each with both sides' transactions) and its unmatched items. */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long orgId, Long runId) {
        ReconRun run = getRun(orgId, runId);
        List<ReconMatch> ms = matches.findByRunIdOrderByIdAsc(runId);
        List<ReconMatchItem> its = ms.isEmpty() ? List.of() : items.findByMatchIdIn(ms.stream().map(ReconMatch::getId).toList());
        Map<Long, FinTransaction> txnById = txns.findByIdInAndOrgId(its.stream().map(ReconMatchItem::getTransactionId).toList(), orgId)
                .stream().collect(Collectors.toMap(FinTransaction::getId, Function.identity()));
        Map<Long, List<ReconMatchItem>> byMatch = its.stream().collect(Collectors.groupingBy(ReconMatchItem::getMatchId));
        List<Map<String, Object>> matchViews = new ArrayList<>();
        for (ReconMatch m : ms) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("match", m);
            List<FinTransaction> sideA = new ArrayList<>();
            List<FinTransaction> sideB = new ArrayList<>();
            for (ReconMatchItem i : byMatch.getOrDefault(m.getId(), List.of())) {
                FinTransaction t = txnById.get(i.getTransactionId());
                if (t != null) {
                    ("A".equals(i.getSide()) ? sideA : sideB).add(t);
                }
            }
            v.put("sideA", sideA);
            v.put("sideB", sideB);
            matchViews.add(v);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run", run);
        out.put("sourceA", sources.get(orgId, run.getSourceAId()));
        out.put("sourceB", sources.get(orgId, run.getSourceBId()));
        out.put("matches", matchViews);
        Set<Enums.TxnStatus> unrec = EnumSet.of(Enums.TxnStatus.UNRECONCILED);
        out.put("unmatchedA", txns.findInPeriod(orgId, run.getSourceAId(), run.getPeriodKey(), unrec));
        out.put("unmatchedB", txns.findInPeriod(orgId, run.getSourceBId(), run.getPeriodKey(), unrec));
        out.put("exceptions", exceptions.findByRunId(runId));
        return out;
    }

    // ============================================================================================ helpers

    private void assertOpen(Long orgId, String period) {
        if (periods.isClosed(orgId, period)) {
            throw ApiException.conflict("Period " + period + " is closed; reopen it to change decisions");
        }
    }

    private ReconRun requireActiveRun(Long runId) {
        ReconRun run = runs.findById(runId).orElseThrow(() -> ApiException.notFound("Run"));
        if (run.getStatus() == Enums.RunStatus.SUPERSEDED) {
            throw ApiException.conflict("This run was superseded by a newer run; decide on the newer one");
        }
        return run;
    }

    /**
     * Confirmed matches survive re-runs, so a reviewer may reject one that belongs to a superseded run;
     * the resulting exceptions then attach to the period's current run.
     */
    private ReconRun currentRunFor(Long runId) {
        ReconRun run = runs.findById(runId).orElseThrow(() -> ApiException.notFound("Run"));
        if (run.getStatus() != Enums.RunStatus.SUPERSEDED) {
            return run;
        }
        return runs.findByOrgIdAndPeriodKeyAndSourceAIdAndSourceBIdAndStatusIn(run.getOrgId(), run.getPeriodKey(),
                        run.getSourceAId(), run.getSourceBId(), EnumSet.of(Enums.RunStatus.COMPLETED))
                .stream().findFirst().orElse(run);
    }

    private List<FinTransaction> loadSide(Long orgId, List<Long> ids, Long sourceId, String side) {
        List<FinTransaction> list = txns.findByIdInAndOrgId(ids, orgId);
        if (list.size() != new HashSet<>(ids).size()) {
            throw ApiException.badRequest("Unknown transaction on side " + side);
        }
        for (FinTransaction t : list) {
            if (!t.getSourceId().equals(sourceId)) {
                throw ApiException.badRequest("Transaction #" + t.getId() + " is not from source " + side);
            }
            if (t.getStatus() != Enums.TxnStatus.UNRECONCILED) {
                throw ApiException.conflict("Transaction #" + t.getId() + " is " + t.getStatus()
                        + "; reject its current match or resolve it first");
            }
        }
        return list;
    }

    private List<FinTransaction> involved(Long orgId, Long matchId) {
        return txns.findByIdInAndOrgId(items.findByMatchId(matchId).stream().map(ReconMatchItem::getTransactionId).toList(), orgId);
    }

    /** Learns aliases between every A-side and B-side counterparty of a human-confirmed match. */
    private void learnAliases(Long orgId, Long matchId) {
        List<ReconMatchItem> its = items.findByMatchId(matchId);
        Map<Long, FinTransaction> byId = txns.findByIdInAndOrgId(its.stream().map(ReconMatchItem::getTransactionId).toList(), orgId)
                .stream().collect(Collectors.toMap(FinTransaction::getId, Function.identity()));
        for (ReconMatchItem x : its) {
            for (ReconMatchItem y : its) {
                if ("A".equals(x.getSide()) && "B".equals(y.getSide())) {
                    FinTransaction ta = byId.get(x.getTransactionId());
                    FinTransaction tb = byId.get(y.getTransactionId());
                    if (ta != null && tb != null && !Objects.equals(ta.getNormCounterparty(), tb.getNormCounterparty())) {
                        learning.learnAlias(orgId, ta.getNormCounterparty(), tb.getNormCounterparty());
                    }
                }
            }
        }
    }

    private void saveItems(Long matchId, Collection<Long> left, Collection<Long> right) {
        List<ReconMatchItem> list = new ArrayList<>();
        for (Long id : left) {
            list.add(item(matchId, id, "A"));
        }
        for (Long id : right) {
            list.add(item(matchId, id, "B"));
        }
        items.saveAll(list);
    }

    private static ReconMatchItem item(Long matchId, Long txnId, String side) {
        ReconMatchItem i = new ReconMatchItem();
        i.setMatchId(matchId);
        i.setTransactionId(txnId);
        i.setSide(side);
        return i;
    }

    static List<MatchItem> toItems(List<FinTransaction> list) {
        List<MatchItem> out = new ArrayList<>(list.size());
        for (FinTransaction t : list) {
            out.add(new MatchItem(t.getId(), t.getTxnDate(), t.getAmount(), t.getDirection(), t.getCurrency(),
                    t.getNormCounterparty(), t.getNormDescription(), IngestionService.tokens(t.getRefTokens())));
        }
        return out;
    }

    static ReconException exception(Long orgId, ReconRun run, Enums.ExceptionType type, Enums.Severity severity,
                                    Long txnId, Long matchId, BigDecimal amount, String period, String details) {
        ReconException e = new ReconException();
        e.setOrgId(orgId);
        e.setRunId(run == null ? null : run.getId());
        e.setType(type);
        e.setSeverity(severity);
        e.setStatus(Enums.ExceptionStatus.OPEN);
        e.setTransactionId(txnId);
        e.setMatchId(matchId);
        e.setAmount(amount);
        e.setPeriodKey(period);
        e.setDetails(IngestionService.truncate(details, 1000));
        e.setCreatedAt(Instant.now());
        return e;
    }

    static void resolve(ReconException e, AuthUser user, Enums.Resolution resolution, String note) {
        e.setStatus(Enums.ExceptionStatus.RESOLVED);
        e.setResolution(resolution);
        e.setResolutionNote(IngestionService.truncate(note, 1000));
        e.setResolvedBy(user.userId());
        e.setResolvedAt(Instant.now());
    }

    private static Enums.Severity severity(BigDecimal amount, ReconRules r, boolean amountMismatch) {
        if (amount.compareTo(r.getHighValueThreshold()) >= 0) {
            return Enums.Severity.HIGH;
        }
        if (amountMismatch || amount.compareTo(r.getHighValueThreshold().divide(BigDecimal.TEN)) >= 0) {
            return Enums.Severity.MEDIUM;
        }
        return Enums.Severity.LOW;
    }

    private static String describe(FinTransaction t) {
        String who = t.getNormCounterparty() != null ? t.getNormCounterparty()
                : (t.getDescription() == null ? "transaction" : t.getDescription());
        return t.getDirection().name().toLowerCase() + " of " + t.getCurrency() + " " + t.getAmount().stripTrailingZeros().toPlainString()
                + " on " + t.getTxnDate() + " (" + IngestionService.truncate(who, 60) + ", #" + t.getId() + ")";
    }

    private static BigDecimal sum(List<FinTransaction> list, com.finrecon.core.model.Direction d) {
        return list.stream().filter(t -> t.getDirection() == d).map(FinTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
