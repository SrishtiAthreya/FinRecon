package com.finrecon.repo;

import com.finrecon.domain.MappingTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MappingTemplateRepository extends JpaRepository<MappingTemplate, Long> {
    Optional<MappingTemplate> findByOrgIdAndHeaderFingerprint(Long orgId, String fingerprint);

    List<MappingTemplate> findByOrgIdOrderByUpdatedAtDesc(Long orgId);

    Optional<MappingTemplate> findByIdAndOrgId(Long id, Long orgId);
}
