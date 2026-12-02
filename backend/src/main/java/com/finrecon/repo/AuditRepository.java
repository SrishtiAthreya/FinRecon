package com.finrecon.repo;

import com.finrecon.domain.AuditEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AuditRepository extends JpaRepository<AuditEntry, Long> {
    Optional<AuditEntry> findTopByOrgIdOrderByIdDesc(Long orgId);

    Page<AuditEntry> findByOrgIdOrderByIdDesc(Long orgId, Pageable pageable);

    Page<AuditEntry> findByOrgIdAndEntityTypeAndEntityIdOrderByIdDesc(Long orgId, String entityType, String entityId, Pageable pageable);

    List<AuditEntry> findByOrgIdOrderByIdAsc(Long orgId);
}
