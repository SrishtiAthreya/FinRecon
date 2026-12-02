package com.finrecon.repo;

import com.finrecon.domain.Enums;
import com.finrecon.domain.ReconRun;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RunRepository extends JpaRepository<ReconRun, Long> {
    Optional<ReconRun> findByIdAndOrgId(Long id, Long orgId);

    Optional<ReconRun> findByOrgIdAndIdempotencyKey(Long orgId, String key);

    List<ReconRun> findByOrgIdAndPeriodKeyAndSourceAIdAndSourceBIdAndStatusIn(Long orgId, String periodKey, Long sourceAId,
                                                                              Long sourceBId, Collection<Enums.RunStatus> statuses);

    List<ReconRun> findByOrgIdAndPeriodKeyAndStatus(Long orgId, String periodKey, Enums.RunStatus status);

    Page<ReconRun> findByOrgIdOrderByStartedAtDesc(Long orgId, Pageable pageable);

    List<ReconRun> findByOrgIdAndStatusOrderByPeriodKeyAsc(Long orgId, Enums.RunStatus status);
}
