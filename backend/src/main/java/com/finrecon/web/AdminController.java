package com.finrecon.web;

import com.finrecon.domain.AccountingPeriod;
import com.finrecon.domain.AuditEntry;
import com.finrecon.domain.CategoryRule;
import com.finrecon.domain.ReconRules;
import com.finrecon.security.AuthUser;
import com.finrecon.security.CurrentUser;
import com.finrecon.service.AuditService;
import com.finrecon.service.LearningService;
import com.finrecon.service.PeriodService;
import com.finrecon.service.RulesService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Business rules, accounting periods, the learning store, and the audit trail. */
@RestController
@RequestMapping("/api")
public class AdminController {

    private final RulesService rules;
    private final PeriodService periods;
    private final LearningService learning;
    private final AuditService audit;

    public AdminController(RulesService rules, PeriodService periods, LearningService learning, AuditService audit) {
        this.rules = rules;
        this.periods = periods;
        this.learning = learning;
        this.audit = audit;
    }

    @GetMapping("/rules")
    public ReconRules getRules() {
        return rules.getOrCreate(CurrentUser.orgId());
    }

    @PutMapping("/rules")
    @PreAuthorize("hasRole('ADMIN')")
    public ReconRules updateRules(@Valid @RequestBody Dtos.RulesRequest req) {
        return rules.update(CurrentUser.get(), req);
    }

    @GetMapping("/periods")
    public List<AccountingPeriod> periods() {
        return periods.list(CurrentUser.orgId());
    }

    @PostMapping("/periods/{key}/close")
    @PreAuthorize("hasRole('ADMIN')")
    public AccountingPeriod close(@PathVariable String key) {
        return periods.close(CurrentUser.get(), key);
    }

    @PostMapping("/periods/{key}/reopen")
    @PreAuthorize("hasRole('ADMIN')")
    public AccountingPeriod reopen(@PathVariable String key) {
        return periods.reopen(CurrentUser.get(), key);
    }

    @GetMapping("/learning")
    public Map<String, Object> learning() {
        return learning.overview(CurrentUser.orgId());
    }

    @PostMapping("/learning/category-rules")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    @Transactional
    public CategoryRule addCategoryRule(@Valid @RequestBody Dtos.CategoryRuleRequest req) {
        AuthUser u = CurrentUser.get();
        CategoryRule r = learning.upsertRule(u.orgId(), req.counterparty(), req.category());
        audit.log(u, "CATEGORY_RULE_SET", "CategoryRule", r.getId(), AuditService.kv("counterparty", r.getNormCounterparty(),
                "category", r.getCategory()));
        return r;
    }

    @DeleteMapping("/learning/{kind}/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void forget(@PathVariable String kind, @PathVariable Long id) {
        AuthUser u = CurrentUser.get();
        switch (kind) {
            case "templates" -> learning.deleteTemplate(u.orgId(), id);
            case "synonyms" -> learning.deleteSynonym(u.orgId(), id);
            case "category-rules" -> learning.deleteCategoryRule(u.orgId(), id);
            case "aliases" -> learning.deleteAlias(u.orgId(), id);
            default -> throw ApiException.notFound("Learning store '" + kind + "'");
        }
        audit.log(u, "LEARNING_DELETED", "Learning", kind + ":" + id, AuditService.kv());
    }

    @GetMapping("/audit")
    public Page<AuditEntry> audit(@RequestParam(required = false) String entityType,
                                  @RequestParam(required = false) String entityId,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "50") int size) {
        return audit.list(CurrentUser.orgId(), entityType, entityId, page, size);
    }

    @GetMapping("/audit/verify")
    public AuditService.VerifyResult verify() {
        return audit.verify(CurrentUser.orgId());
    }
}
