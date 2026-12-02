package com.finrecon.service;

import com.finrecon.core.match.MatchConfig;
import com.finrecon.domain.ReconRules;
import com.finrecon.repo.RulesRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import com.finrecon.web.Dtos;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiPredicate;

@Service
public class RulesService {

    private final RulesRepository repo;
    private final AuditService audit;

    public RulesService(RulesRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
    }

    @Transactional
    public ReconRules getOrCreate(Long orgId) {
        return repo.findByOrgId(orgId).orElseGet(() -> {
            ReconRules r = new ReconRules();
            r.setOrgId(orgId);
            r.setUpdatedAt(Instant.now());
            return repo.save(r);
        });
    }

    @Transactional
    public ReconRules update(AuthUser user, Dtos.RulesRequest req) {
        if (req.suggestScore().compareTo(req.autoMatchScore()) > 0) {
            throw ApiException.badRequest("Suggest score must not exceed the auto-match score");
        }
        ReconRules r = getOrCreate(user.orgId());
        Map<String, Object> before = snapshot(r);
        r.setDateToleranceDays(req.dateToleranceDays());
        r.setAmountToleranceAbs(req.amountToleranceAbs());
        r.setAmountTolerancePct(req.amountTolerancePct());
        r.setAutoMatchScore(req.autoMatchScore());
        r.setSuggestScore(req.suggestScore());
        r.setGroupMatching(req.groupMatching());
        r.setMaxGroupSize(req.maxGroupSize());
        r.setDuplicateWindowDays(req.duplicateWindowDays());
        r.setDuplicateThreshold(req.duplicateThreshold());
        r.setHighValueThreshold(req.highValueThreshold());
        r.setUpdatedAt(Instant.now());
        audit.log(user, "RULES_UPDATED", "ReconRules", r.getId(), Map.of("before", before, "after", snapshot(r)));
        return r;
    }

    public MatchConfig toMatchConfig(ReconRules r, BiPredicate<String, String> aliases) {
        return new MatchConfig(r.getDateToleranceDays(), r.getAmountToleranceAbs(), r.getAmountTolerancePct().doubleValue(),
                r.getAutoMatchScore().doubleValue(), r.getSuggestScore().doubleValue(), r.isGroupMatching(),
                r.getMaxGroupSize(), aliases);
    }

    public Map<String, Object> snapshot(ReconRules r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dateToleranceDays", r.getDateToleranceDays());
        m.put("amountToleranceAbs", r.getAmountToleranceAbs());
        m.put("amountTolerancePct", r.getAmountTolerancePct());
        m.put("autoMatchScore", r.getAutoMatchScore());
        m.put("suggestScore", r.getSuggestScore());
        m.put("groupMatching", r.isGroupMatching());
        m.put("maxGroupSize", r.getMaxGroupSize());
        m.put("duplicateWindowDays", r.getDuplicateWindowDays());
        m.put("duplicateThreshold", r.getDuplicateThreshold());
        m.put("highValueThreshold", r.getHighValueThreshold());
        return m;
    }
}
