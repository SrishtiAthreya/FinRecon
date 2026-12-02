package com.finrecon.repo;

import com.finrecon.domain.Enums;
import com.finrecon.domain.ReconMatchItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface MatchItemRepository extends JpaRepository<ReconMatchItem, Long> {
    List<ReconMatchItem> findByMatchId(Long matchId);

    List<ReconMatchItem> findByMatchIdIn(Collection<Long> matchIds);

    /** Items of matches between a given source pair (any run/period) touching the given transactions. */
    @Query("select i from ReconMatchItem i, ReconMatch m, ReconRun r where i.matchId = m.id and m.runId = r.id "
            + "and r.orgId = :org and r.sourceAId = :a and r.sourceBId = :b and i.transactionId in :txnIds and m.status in :statuses")
    List<ReconMatchItem> findForPair(@Param("org") Long orgId, @Param("a") Long sourceA, @Param("b") Long sourceB,
                                     @Param("txnIds") Collection<Long> txnIds,
                                     @Param("statuses") Collection<Enums.MatchStatus> statuses);

    @Query("select i from ReconMatchItem i, ReconMatch m where i.matchId = m.id and i.transactionId in :txnIds "
            + "and m.status in :statuses")
    List<ReconMatchItem> findByTransactionIdsAndMatchStatus(@Param("txnIds") Collection<Long> txnIds,
                                                            @Param("statuses") Collection<Enums.MatchStatus> statuses);
}
