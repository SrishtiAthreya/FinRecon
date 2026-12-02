package com.finrecon.repo;

import com.finrecon.domain.CategoryTokenStat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CategoryTokenStatRepository extends JpaRepository<CategoryTokenStat, Long> {
    List<CategoryTokenStat> findByOrgIdAndTokenIn(Long orgId, Collection<String> tokens);

    Optional<CategoryTokenStat> findByOrgIdAndTokenAndCategory(Long orgId, String token, String category);
}
