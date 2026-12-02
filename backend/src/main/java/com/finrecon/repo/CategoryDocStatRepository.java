package com.finrecon.repo;

import com.finrecon.domain.CategoryDocStat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CategoryDocStatRepository extends JpaRepository<CategoryDocStat, Long> {
    List<CategoryDocStat> findByOrgId(Long orgId);

    Optional<CategoryDocStat> findByOrgIdAndCategory(Long orgId, String category);
}
