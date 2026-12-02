package com.finrecon.service;

import com.finrecon.core.model.SignConvention;
import com.finrecon.core.model.SourceType;
import com.finrecon.domain.TxnSource;
import com.finrecon.repo.SourceRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import com.finrecon.web.Dtos;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class SourceService {

    private final SourceRepository repo;
    private final AuditService audit;

    public SourceService(SourceRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<TxnSource> list(Long orgId) {
        return repo.findByOrgIdOrderByNameAsc(orgId);
    }

    @Transactional(readOnly = true)
    public TxnSource get(Long orgId, Long id) {
        return repo.findByIdAndOrgId(id, orgId).orElseThrow(() -> ApiException.notFound("Source"));
    }

    @Transactional
    public TxnSource create(AuthUser user, Dtos.SourceRequest req, String defaultCurrency) {
        if (repo.findByOrgIdAndNameIgnoreCase(user.orgId(), req.name().trim()).isPresent()) {
            throw ApiException.conflict("A source with this name already exists");
        }
        TxnSource s = new TxnSource();
        s.setOrgId(user.orgId());
        s.setCreatedAt(Instant.now());
        apply(s, req, defaultCurrency);
        repo.save(s);
        audit.log(user, "SOURCE_CREATED", "Source", s.getId(), Map.of("name", s.getName(), "type", s.getSourceType().name()));
        return s;
    }

    @Transactional
    public TxnSource update(AuthUser user, Long id, Dtos.SourceRequest req) {
        TxnSource s = get(user.orgId(), id);
        repo.findByOrgIdAndNameIgnoreCase(user.orgId(), req.name().trim())
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw ApiException.conflict("A source with this name already exists");
                });
        apply(s, req, s.getCurrency());
        audit.log(user, "SOURCE_UPDATED", "Source", s.getId(), Map.of("name", s.getName(),
                "invertDirection", s.isInvertDirection(), "analyticsPrimary", s.isAnalyticsPrimary()));
        return s;
    }

    /** Used when a file is uploaded without choosing a source: one auto source per detected type. */
    @Transactional
    public TxnSource findOrCreateForType(AuthUser user, SourceType type, String currency) {
        String name = "Auto: " + label(type);
        return repo.findByOrgIdAndNameIgnoreCase(user.orgId(), name).orElseGet(() ->
                create(user, new Dtos.SourceRequest(name, type, currency, defaultSign(type), false, type.isCashSource()), currency));
    }

    @Transactional
    public void createDefaults(AuthUser user, String currency) {
        create(user, new Dtos.SourceRequest("Bank - Primary Account", SourceType.BANK, currency,
                SignConvention.POSITIVE_IS_INFLOW, false, true), currency);
        create(user, new Dtos.SourceRequest("Books - General Ledger", SourceType.LEDGER, currency,
                SignConvention.POSITIVE_IS_INFLOW, false, false), currency);
    }

    public static SignConvention defaultSign(SourceType type) {
        return switch (type) {
            case CARD, INVOICE_PAYABLE -> SignConvention.POSITIVE_IS_OUTFLOW;
            default -> SignConvention.POSITIVE_IS_INFLOW;
        };
    }

    private static void apply(TxnSource s, Dtos.SourceRequest req, String defaultCurrency) {
        s.setName(req.name().trim());
        s.setSourceType(req.sourceType());
        s.setCurrency(req.currency() != null ? req.currency() : (defaultCurrency == null ? "INR" : defaultCurrency));
        s.setSignConvention(req.signConvention() != null ? req.signConvention() : defaultSign(req.sourceType()));
        s.setInvertDirection(Boolean.TRUE.equals(req.invertDirection()));
        s.setAnalyticsPrimary(req.analyticsPrimary() != null ? req.analyticsPrimary() : req.sourceType().isCashSource());
    }

    private static String label(SourceType t) {
        return switch (t) {
            case BANK -> "Bank Statement";
            case LEDGER -> "Ledger";
            case PAYMENT_GATEWAY -> "Payment Gateway";
            case CARD -> "Card Statement";
            case INVOICE_PAYABLE -> "Vendor Invoices";
            case INVOICE_RECEIVABLE -> "Customer Invoices";
            case OTHER -> "Other";
        };
    }
}
