package com.finrecon.repo;

import com.finrecon.domain.Enums;
import com.finrecon.domain.ReconException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExceptionRepository extends JpaRepository<ReconException, Long>, JpaSpecificationExecutor<ReconException> {
    Optional<ReconException> findByIdAndOrgId(Long id, Long orgId);

    List<ReconException> findByRunIdAndStatusIn(Long runId, Collection<Enums.ExceptionStatus> statuses);

    List<ReconException> findByOrgIdAndTransactionIdInAndStatusIn(Long orgId, Collection<Long> txnIds,
                                                                 Collection<Enums.ExceptionStatus> statuses);

    List<ReconException> findByOrgIdAndMatchIdAndStatusIn(Long orgId, Long matchId, Collection<Enums.ExceptionStatus> statuses);

    List<ReconException> findByRunId(Long runId);

    long countByRunIdAndStatusIn(Long runId, Collection<Enums.ExceptionStatus> statuses);
}
