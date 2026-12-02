package com.finrecon.repo;

import com.finrecon.core.model.SourceType;
import com.finrecon.domain.TxnSource;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SourceRepository extends JpaRepository<TxnSource, Long> {
    List<TxnSource> findByOrgIdOrderByNameAsc(Long orgId);

    Optional<TxnSource> findByIdAndOrgId(Long id, Long orgId);

    Optional<TxnSource> findByOrgIdAndNameIgnoreCase(Long orgId, String name);

    List<TxnSource> findByOrgIdAndSourceType(Long orgId, SourceType type);
}
