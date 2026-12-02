package com.finrecon.repo;

import com.finrecon.domain.Enums;
import com.finrecon.domain.ReconMatch;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MatchRepository extends JpaRepository<ReconMatch, Long> {
    Optional<ReconMatch> findByIdAndOrgId(Long id, Long orgId);

    List<ReconMatch> findByRunIdOrderByIdAsc(Long runId);

    List<ReconMatch> findByRunIdAndStatusIn(Long runId, Collection<Enums.MatchStatus> statuses);

    long countByRunIdAndStatus(Long runId, Enums.MatchStatus status);
}
