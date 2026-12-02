package com.finrecon.repo;

import com.finrecon.domain.IngestionError;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IngestionErrorRepository extends JpaRepository<IngestionError, Long> {
    List<IngestionError> findByBatchIdOrderByLineNoAsc(Long batchId);
}
