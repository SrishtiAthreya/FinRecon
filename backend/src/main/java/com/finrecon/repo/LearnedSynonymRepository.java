package com.finrecon.repo;

import com.finrecon.domain.LearnedSynonym;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LearnedSynonymRepository extends JpaRepository<LearnedSynonym, Long> {
    List<LearnedSynonym> findByOrgId(Long orgId);

    Optional<LearnedSynonym> findByOrgIdAndHeaderNormAndFieldName(Long orgId, String headerNorm, String fieldName);

    Optional<LearnedSynonym> findByIdAndOrgId(Long id, Long orgId);
}
