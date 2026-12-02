package com.finrecon.service;

import com.finrecon.domain.AccountingPeriod;
import com.finrecon.domain.Enums;
import com.finrecon.repo.PeriodRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Monthly accounting periods. A CLOSED period rejects new imports and reconciliation runs. */
@Service
public class PeriodService {

    private final PeriodRepository repo;
    private final AuditService audit;

    public PeriodService(PeriodRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<AccountingPeriod> list(Long orgId) {
        return repo.findByOrgIdOrderByPeriodKeyDesc(orgId);
    }

    @Transactional(readOnly = true)
    public boolean isClosed(Long orgId, String periodKey) {
        return repo.findByOrgIdAndPeriodKey(orgId, periodKey)
                .map(p -> p.getStatus() == Enums.PeriodStatus.CLOSED).orElse(false);
    }

    @Transactional(readOnly = true)
    public Set<String> closedAmong(Long orgId, Collection<String> keys) {
        Set<String> closed = new HashSet<>();
        for (String k : new HashSet<>(keys)) {
            if (isClosed(orgId, k)) {
                closed.add(k);
            }
        }
        return closed;
    }

    @Transactional
    public void ensureExists(Long orgId, Collection<String> keys) {
        for (String k : new HashSet<>(keys)) {
            if (repo.findByOrgIdAndPeriodKey(orgId, k).isEmpty()) {
                AccountingPeriod p = new AccountingPeriod();
                p.setOrgId(orgId);
                p.setPeriodKey(k);
                p.setStatus(Enums.PeriodStatus.OPEN);
                repo.save(p);
            }
        }
    }

    @Transactional
    public AccountingPeriod close(AuthUser user, String key) {
        AccountingPeriod p = repo.findByOrgIdAndPeriodKey(user.orgId(), key).orElseThrow(() -> ApiException.notFound("Period"));
        if (p.getStatus() == Enums.PeriodStatus.CLOSED) {
            return p;
        }
        p.setStatus(Enums.PeriodStatus.CLOSED);
        p.setClosedBy(user.userId());
        p.setClosedAt(Instant.now());
        audit.log(user, "PERIOD_CLOSED", "Period", key, Map.of());
        return p;
    }

    @Transactional
    public AccountingPeriod reopen(AuthUser user, String key) {
        AccountingPeriod p = repo.findByOrgIdAndPeriodKey(user.orgId(), key).orElseThrow(() -> ApiException.notFound("Period"));
        p.setStatus(Enums.PeriodStatus.OPEN);
        p.setClosedBy(null);
        p.setClosedAt(null);
        audit.log(user, "PERIOD_REOPENED", "Period", key, Map.of());
        return p;
    }
}
