package com.finrecon.repo;

import com.finrecon.domain.CategoryRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CategoryRuleRepository extends JpaRepository<CategoryRule, Long> {
    Optional<CategoryRule> findByOrgIdAndNormCounterparty(Long orgId, String normCounterparty);

    List<CategoryRule> findByOrgIdOrderByHitsDesc(Long orgId);

    Optional<CategoryRule> findByIdAndOrgId(Long id, Long orgId);
}
