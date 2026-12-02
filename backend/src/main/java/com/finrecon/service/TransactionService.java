package com.finrecon.service;

import com.finrecon.core.model.Direction;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.ReconException;
import com.finrecon.domain.ReconMatchItem;
import com.finrecon.repo.ExceptionRepository;
import com.finrecon.repo.MatchItemRepository;
import com.finrecon.repo.MatchRepository;
import com.finrecon.repo.TransactionRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class TransactionService {

    public record Filter(LocalDate from, LocalDate to, String period, Long sourceId, Long batchId, Enums.TxnStatus status,
                         Direction direction, String category, String q, BigDecimal minAmount, BigDecimal maxAmount,
                         Boolean uncategorized) {
    }

    private final TransactionRepository repo;
    private final MatchItemRepository matchItems;
    private final MatchRepository matches;
    private final ExceptionRepository exceptions;
    private final LearningService learning;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public TransactionService(TransactionRepository repo, MatchItemRepository matchItems, MatchRepository matches,
                              ExceptionRepository exceptions, LearningService learning, AuditService audit, JdbcTemplate jdbc) {
        this.repo = repo;
        this.matchItems = matchItems;
        this.matches = matches;
        this.exceptions = exceptions;
        this.learning = learning;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Page<FinTransaction> search(Long orgId, Filter f, int page, int size, String sort) {
        Specification<FinTransaction> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            p.add(cb.equal(root.get("orgId"), orgId));
            if (f.from() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("txnDate"), f.from()));
            }
            if (f.to() != null) {
                p.add(cb.lessThanOrEqualTo(root.get("txnDate"), f.to()));
            }
            if (f.period() != null && !f.period().isBlank()) {
                p.add(cb.equal(root.get("periodKey"), f.period()));
            }
            if (f.sourceId() != null) {
                p.add(cb.equal(root.get("sourceId"), f.sourceId()));
            }
            if (f.batchId() != null) {
                p.add(cb.equal(root.get("batchId"), f.batchId()));
            }
            if (f.status() != null) {
                p.add(cb.equal(root.get("status"), f.status()));
            }
            if (f.direction() != null) {
                p.add(cb.equal(root.get("direction"), f.direction()));
            }
            if (f.category() != null && !f.category().isBlank()) {
                p.add(cb.equal(root.get("category"), f.category()));
            }
            if (Boolean.TRUE.equals(f.uncategorized())) {
                p.add(cb.isNull(root.get("category")));
            }
            if (f.minAmount() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("amount"), f.minAmount()));
            }
            if (f.maxAmount() != null) {
                p.add(cb.lessThanOrEqualTo(root.get("amount"), f.maxAmount()));
            }
            if (f.q() != null && !f.q().isBlank()) {
                String like = "%" + f.q().trim().toUpperCase(Locale.ROOT).replace("%", "").replace("_", "") + "%";
                p.add(cb.or(cb.like(root.get("normDescription"), like), cb.like(root.get("normCounterparty"), like),
                        cb.like(cb.upper(root.get("reference")), like), cb.like(cb.upper(root.get("invoiceNumber")), like)));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        Sort s = switch (sort == null ? "" : sort) {
            case "amount" -> Sort.by(Sort.Direction.DESC, "amount");
            case "oldest" -> Sort.by(Sort.Direction.ASC, "txnDate").and(Sort.by("id"));
            default -> Sort.by(Sort.Direction.DESC, "txnDate").and(Sort.by(Sort.Direction.DESC, "id"));
        };
        return repo.findAll(spec, PageRequest.of(page, Math.min(size, 500), s));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long orgId, Long id) {
        FinTransaction t = get(orgId, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("transaction", t);
        List<ReconMatchItem> items = matchItems.findByTransactionIdsAndMatchStatus(List.of(id), EnumSet.allOf(Enums.MatchStatus.class));
        List<Map<String, Object>> m = new ArrayList<>();
        for (ReconMatchItem i : items) {
            matches.findById(i.getMatchId()).ifPresent(match -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("match", match);
                row.put("counterparts", matchItems.findByMatchId(match.getId()).stream()
                        .filter(x -> !x.getTransactionId().equals(id)).map(ReconMatchItem::getTransactionId).toList());
                m.add(row);
            });
        }
        out.put("matches", m);
        out.put("exceptions", exceptions.findByOrgIdAndTransactionIdInAndStatusIn(orgId, List.of(id),
                EnumSet.allOf(Enums.ExceptionStatus.class)));
        if (t.getDuplicateOfId() != null) {
            repo.findByIdAndOrgId(t.getDuplicateOfId(), orgId).ifPresent(d -> out.put("duplicateOf", d));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public FinTransaction get(Long orgId, Long id) {
        return repo.findByIdAndOrgId(id, orgId).orElseThrow(() -> ApiException.notFound("Transaction"));
    }

    @Transactional(readOnly = true)
    public List<String> categories(Long orgId) {
        return jdbc.queryForList("select distinct category from transactions where org_id = ? and category is not null "
                + "union select distinct category from category_rules where org_id = ? order by 1", String.class, orgId, orgId);
    }

    @Transactional
    public FinTransaction setCategory(AuthUser user, Long id, String category) {
        FinTransaction t = get(user.orgId(), id);
        String before = t.getCategory();
        t.setCategory(category.trim());
        t.setCategorySource(Enums.CategorySource.MANUAL);
        t.setCategoryConfidence(BigDecimal.ONE);
        learning.learnCategory(user.orgId(), t, category.trim());
        audit.log(user, "CATEGORY_SET", "Transaction", id, AuditService.kv("before", before, "after", t.getCategory()));
        return t;
    }

    /** Excluding removes a transaction from matching and analytics without deleting it (it stays auditable). */
    @Transactional
    public FinTransaction exclude(AuthUser user, Long id, String note) {
        FinTransaction t = get(user.orgId(), id);
        if (t.getStatus() == Enums.TxnStatus.MATCHED || t.getStatus() == Enums.TxnStatus.IN_REVIEW) {
            throw ApiException.conflict("Unmatch this transaction before excluding it");
        }
        Enums.TxnStatus before = t.getStatus();
        t.setStatus(Enums.TxnStatus.EXCLUDED);
        closeOpenExceptions(user, t, Enums.Resolution.OTHER, "Transaction excluded: " + (note == null ? "" : note));
        audit.log(user, "TXN_EXCLUDED", "Transaction", id, AuditService.kv("before", before.name(), "note", note));
        return t;
    }

    @Transactional
    public FinTransaction restore(AuthUser user, Long id) {
        FinTransaction t = get(user.orgId(), id);
        if (t.getStatus() != Enums.TxnStatus.EXCLUDED) {
            throw ApiException.conflict("Only excluded transactions can be restored");
        }
        t.setStatus(Enums.TxnStatus.UNRECONCILED);
        audit.log(user, "TXN_RESTORED", "Transaction", id, AuditService.kv());
        return t;
    }

    private void closeOpenExceptions(AuthUser user, FinTransaction t, Enums.Resolution resolution, String note) {
        for (ReconException e : exceptions.findByOrgIdAndTransactionIdInAndStatusIn(user.orgId(), List.of(t.getId()),
                EnumSet.of(Enums.ExceptionStatus.OPEN, Enums.ExceptionStatus.IN_PROGRESS))) {
            e.setStatus(Enums.ExceptionStatus.RESOLVED);
            e.setResolution(resolution);
            e.setResolutionNote(IngestionService.truncate(note, 1000));
            e.setResolvedBy(user.userId());
            e.setResolvedAt(java.time.Instant.now());
        }
    }
}
