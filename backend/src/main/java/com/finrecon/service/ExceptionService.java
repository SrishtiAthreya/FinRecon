package com.finrecon.service;

import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.ReconException;
import com.finrecon.domain.ReconRun;
import com.finrecon.repo.ExceptionRepository;
import com.finrecon.repo.RunRepository;
import com.finrecon.repo.TransactionRepository;
import com.finrecon.repo.UserRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Exception (discrepancy) workflow: OPEN -> IN_PROGRESS (assigned) -> RESOLVED, with a mandatory resolution. */
@Service
public class ExceptionService {

    /** Resolutions that explain an unmatched item as a legitimate reconciling item for the tally. */
    public static final Set<Enums.Resolution> EXPLAINING = EnumSet.of(Enums.Resolution.TIMING_DIFFERENCE,
            Enums.Resolution.WRITTEN_OFF, Enums.Resolution.ACCEPTED_VARIANCE, Enums.Resolution.OTHER);

    public record Filter(Enums.ExceptionStatus status, Enums.ExceptionType type, Enums.Severity severity, Long runId,
                         Long assignedTo, String period, Boolean openOnly) {
    }

    private final ExceptionRepository repo;
    private final TransactionRepository txns;
    private final UserRepository users;
    private final PeriodService periods;
    private final AuditService audit;
    private final RunRepository runs;
    private final TallyService tally;

    public ExceptionService(ExceptionRepository repo, TransactionRepository txns, UserRepository users,
                            PeriodService periods, AuditService audit, RunRepository runs, TallyService tally) {
        this.repo = repo;
        this.txns = txns;
        this.users = users;
        this.periods = periods;
        this.audit = audit;
        this.runs = runs;
        this.tally = tally;
    }

    @Transactional(readOnly = true)
    public Page<ReconException> search(Long orgId, Filter f, int page, int size) {
        Specification<ReconException> spec = (root, q, cb) -> {
            List<Predicate> p = new ArrayList<>();
            p.add(cb.equal(root.get("orgId"), orgId));
            if (f.status() != null) {
                p.add(cb.equal(root.get("status"), f.status()));
            } else if (Boolean.TRUE.equals(f.openOnly())) {
                p.add(root.get("status").in(Enums.ExceptionStatus.OPEN, Enums.ExceptionStatus.IN_PROGRESS));
            } else {
                p.add(cb.notEqual(root.get("status"), Enums.ExceptionStatus.SUPERSEDED));
            }
            if (f.type() != null) {
                p.add(cb.equal(root.get("type"), f.type()));
            }
            if (f.severity() != null) {
                p.add(cb.equal(root.get("severity"), f.severity()));
            }
            if (f.runId() != null) {
                p.add(cb.equal(root.get("runId"), f.runId()));
            }
            if (f.assignedTo() != null) {
                p.add(cb.equal(root.get("assignedTo"), f.assignedTo()));
            }
            if (f.period() != null && !f.period().isBlank()) {
                p.add(cb.equal(root.get("periodKey"), f.period()));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        return repo.findAll(spec, PageRequest.of(page, Math.min(size, 200),
                Sort.by(Sort.Direction.DESC, "amount").and(Sort.by("id"))));
    }

    @Transactional
    public ReconException assign(AuthUser user, Long id, Long assigneeId) {
        ReconException e = get(user.orgId(), id);
        requireOpen(e);
        if (assigneeId != null) {
            users.findByIdAndOrgId(assigneeId, user.orgId()).orElseThrow(() -> ApiException.badRequest("Unknown user"));
        }
        e.setAssignedTo(assigneeId);
        e.setStatus(assigneeId == null ? Enums.ExceptionStatus.OPEN : Enums.ExceptionStatus.IN_PROGRESS);
        audit.log(user, "EXCEPTION_ASSIGNED", "Exception", id, AuditService.kv("assignedTo", assigneeId));
        return e;
    }

    @Transactional
    public ReconException resolve(AuthUser user, Long id, Enums.Resolution resolution, String note) {
        ReconException e = get(user.orgId(), id);
        requireOpen(e);
        if (e.getPeriodKey() != null && periods.isClosed(user.orgId(), e.getPeriodKey())) {
            throw ApiException.conflict("Period " + e.getPeriodKey() + " is closed");
        }
        switch (e.getType()) {
            case MATCH_REVIEW, AMOUNT_MISMATCH ->
                    throw ApiException.badRequest("Confirm or reject the proposed match to resolve this exception");
            case POSSIBLE_DUPLICATE -> {
                FinTransaction t = txns.findByIdAndOrgId(e.getTransactionId(), user.orgId()).orElseThrow();
                if (resolution == Enums.Resolution.CONFIRMED_DUPLICATE) {
                    t.setStatus(Enums.TxnStatus.EXCLUDED);
                } else if (resolution == Enums.Resolution.NOT_DUPLICATE) {
                    t.setStatus(Enums.TxnStatus.UNRECONCILED);
                    t.setDuplicateOfId(null);
                    t.setDuplicateScore(null);
                } else {
                    throw ApiException.badRequest("Use CONFIRMED_DUPLICATE or NOT_DUPLICATE");
                }
            }
            case MISSING_IN_A, MISSING_IN_B -> {
                if (resolution == Enums.Resolution.MATCHED_MANUALLY || resolution == Enums.Resolution.CONFIRMED_DUPLICATE
                        || resolution == Enums.Resolution.NOT_DUPLICATE) {
                    throw ApiException.badRequest("Use a manual match to match this item, or pick an explanation");
                }
                if (note == null || note.isBlank()) {
                    throw ApiException.badRequest("A note is required to explain an unmatched item");
                }
            }
            case AMOUNT_VARIANCE -> {
                // informational; any resolution is fine
            }
        }
        ReconciliationService.resolve(e, user, resolution, note);
        refreshTally(user.orgId(), e);
        audit.log(user, "EXCEPTION_RESOLVED", "Exception", id, AuditService.kv("type", e.getType().name(),
                "resolution", resolution.name(), "note", note, "amount", e.getAmount()));
        return e;
    }

    /** Keeps the stored tally status of affected runs in step with reviewer decisions. */
    private void refreshTally(Long orgId, ReconException e) {
        List<ReconRun> affected = new ArrayList<>();
        if (e.getRunId() != null) {
            runs.findById(e.getRunId()).filter(r -> r.getStatus() == Enums.RunStatus.COMPLETED).ifPresent(affected::add);
        } else if (e.getPeriodKey() != null) {
            affected.addAll(runs.findByOrgIdAndPeriodKeyAndStatus(orgId, e.getPeriodKey(), Enums.RunStatus.COMPLETED));
        }
        for (ReconRun r : affected) {
            r.setTallyStatus(tally.compute(r).result().status().name());
        }
    }

    private ReconException get(Long orgId, Long id) {
        return repo.findByIdAndOrgId(id, orgId).orElseThrow(() -> ApiException.notFound("Exception"));
    }

    private static void requireOpen(ReconException e) {
        if (e.getStatus() != Enums.ExceptionStatus.OPEN && e.getStatus() != Enums.ExceptionStatus.IN_PROGRESS) {
            throw ApiException.conflict("Exception is already " + e.getStatus());
        }
    }
}
