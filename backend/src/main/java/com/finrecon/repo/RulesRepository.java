package com.finrecon.repo;

import com.finrecon.domain.ReconRules;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RulesRepository extends JpaRepository<ReconRules, Long> {
    Optional<ReconRules> findByOrgId(Long orgId);
}
