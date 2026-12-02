package com.finrecon.repo;

import com.finrecon.domain.AccountingPeriod;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PeriodRepository extends JpaRepository<AccountingPeriod, Long> {
    Optional<AccountingPeriod> findByOrgIdAndPeriodKey(Long orgId, String periodKey);

    List<AccountingPeriod> findByOrgIdOrderByPeriodKeyDesc(Long orgId);
}
