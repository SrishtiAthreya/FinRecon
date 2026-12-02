package com.finrecon.repo;

import com.finrecon.domain.Enums;
import com.finrecon.domain.IngestionBatch;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface BatchRepository extends JpaRepository<IngestionBatch, Long> {
    Optional<IngestionBatch> findByIdAndOrgId(Long id, Long orgId);

    List<IngestionBatch> findByOrgIdAndFileHashAndStatusIn(Long orgId, String fileHash, Collection<Enums.BatchStatus> statuses);

    Page<IngestionBatch> findByOrgIdOrderByCreatedAtDesc(Long orgId, Pageable pageable);
}
