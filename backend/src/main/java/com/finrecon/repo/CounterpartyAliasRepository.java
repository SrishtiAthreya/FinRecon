package com.finrecon.repo;

import com.finrecon.domain.CounterpartyAlias;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CounterpartyAliasRepository extends JpaRepository<CounterpartyAlias, Long> {
    List<CounterpartyAlias> findByOrgId(Long orgId);

    Optional<CounterpartyAlias> findByOrgIdAndNameAAndNameB(Long orgId, String nameA, String nameB);

    Optional<CounterpartyAlias> findByIdAndOrgId(Long id, Long orgId);
}
