package com.finrecon.service;

import com.finrecon.core.dedup.Fingerprinter;
import com.finrecon.domain.AuditEntry;
import com.finrecon.repo.AuditRepository;
import com.finrecon.repo.OrganizationRepository;
import com.finrecon.security.AuthUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * Tamper-evident audit trail. Each entry stores the hash of the previous entry of the same organisation, so
 * editing or deleting any historical row breaks the chain and {@link #verify} reports exactly where.
 * Entries are written in the caller's transaction: if the business change rolls back, so does its audit row.
 */
@Service
public class AuditService {

    public static final String GENESIS = "0".repeat(64);

    private final AuditRepository repo;
    private final OrganizationRepository orgs;
    private final Jsons json;

    public AuditService(AuditRepository repo, OrganizationRepository orgs, Jsons json) {
        this.repo = repo;
        this.orgs = orgs;
        this.json = json;
    }

    public record VerifyResult(boolean valid, long entriesChecked, Long firstBrokenId, String message) {
    }

    /** Null-tolerant map builder for audit details: kv("batch", 12, "file", null). */
    public static Map<String, Object> kv(Object... pairs) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return m;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void log(AuthUser actor, String action, String entityType, Object entityId, Map<String, ?> details) {
        log(actor.orgId(), actor.userId(), actor.email(), action, entityType, entityId, details);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void log(Long orgId, Long actorId, String actorEmail, String action, String entityType, Object entityId,
                    Map<String, ?> details) {
        orgs.lockById(orgId); // serialise chain appends per organisation, across app instances
        String prev = repo.findTopByOrgIdOrderByIdDesc(orgId).map(AuditEntry::getRowHash).orElse(GENESIS);
        AuditEntry e = new AuditEntry();
        e.setOrgId(orgId);
        e.setActorId(actorId);
        e.setActorEmail(actorEmail);
        e.setAction(action);
        e.setEntityType(entityType);
        e.setEntityId(entityId == null ? null : String.valueOf(entityId));
        e.setDetails(details == null ? null : json.write(details));
        e.setCreatedAt(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        e.setPrevHash(prev);
        e.setRowHash(hash(e));
        repo.save(e);
    }

    @Transactional(readOnly = true)
    public Page<AuditEntry> list(Long orgId, String entityType, String entityId, int page, int size) {
        PageRequest pr = PageRequest.of(page, Math.min(size, 200));
        if (entityType != null && entityId != null) {
            return repo.findByOrgIdAndEntityTypeAndEntityIdOrderByIdDesc(orgId, entityType, entityId, pr);
        }
        return repo.findByOrgIdOrderByIdDesc(orgId, pr);
    }

    @Transactional(readOnly = true)
    public VerifyResult verify(Long orgId) {
        List<AuditEntry> all = repo.findByOrgIdOrderByIdAsc(orgId);
        String prev = GENESIS;
        for (AuditEntry e : all) {
            if (!e.getPrevHash().equals(prev)) {
                return new VerifyResult(false, all.size(), e.getId(), "Entry " + e.getId() + " does not follow the previous entry (row removed or reordered)");
            }
            if (!hash(e).equals(e.getRowHash())) {
                return new VerifyResult(false, all.size(), e.getId(), "Entry " + e.getId() + " content was modified");
            }
            prev = e.getRowHash();
        }
        return new VerifyResult(true, all.size(), null, "Audit chain intact");
    }

    private static String hash(AuditEntry e) {
        String content = e.getPrevHash() + "|" + e.getOrgId() + "|" + e.getActorId() + "|" + e.getActorEmail() + "|"
                + e.getAction() + "|" + e.getEntityType() + "|" + e.getEntityId() + "|" + e.getDetails() + "|"
                + e.getCreatedAt().toEpochMilli();
        return Fingerprinter.sha256(content);
    }
}
