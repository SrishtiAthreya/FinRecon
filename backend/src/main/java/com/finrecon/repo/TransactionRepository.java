package com.finrecon.repo;

import com.finrecon.core.model.Direction;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TransactionRepository extends JpaRepository<FinTransaction, Long>, JpaSpecificationExecutor<FinTransaction> {

    Optional<FinTransaction> findByIdAndOrgId(Long id, Long orgId);

    List<FinTransaction> findByIdInAndOrgId(Collection<Long> ids, Long orgId);

    @Query("select t.fingerprint from FinTransaction t where t.orgId = :org and t.sourceId = :src and t.fingerprint in :fps")
    List<String> findExistingFingerprints(@Param("org") Long orgId, @Param("src") Long sourceId,
                                          @Param("fps") Collection<String> fingerprints);

    @Query("select t from FinTransaction t where t.orgId = :org and t.sourceId = :src and t.fingerprint in :fps")
    List<FinTransaction> findByFingerprints(@Param("org") Long orgId, @Param("src") Long sourceId,
                                            @Param("fps") Collection<String> fingerprints);

    /** Duplicate candidates: same source, other batches, same amount and direction, within a date window. */
    @Query("""
            select t from FinTransaction t
            where t.orgId = :org and t.sourceId = :src and t.batchId <> :batch
              and t.amount = :amount and t.direction = :dir
              and t.txnDate between :from and :to and t.status in :statuses
            """)
    List<FinTransaction> findDuplicateCandidates(@Param("org") Long orgId, @Param("src") Long sourceId,
                                                 @Param("batch") Long batchId, @Param("amount") BigDecimal amount,
                                                 @Param("dir") Direction direction, @Param("from") LocalDate from,
                                                 @Param("to") LocalDate to,
                                                 @Param("statuses") Collection<Enums.TxnStatus> statuses);

    @Query("""
            select t from FinTransaction t
            where t.orgId = :org and t.sourceId = :src and t.txnDate between :from and :to and t.status in :statuses
            order by t.txnDate, t.id
            """)
    List<FinTransaction> findForMatching(@Param("org") Long orgId, @Param("src") Long sourceId,
                                         @Param("from") LocalDate from, @Param("to") LocalDate to,
                                         @Param("statuses") Collection<Enums.TxnStatus> statuses);

    @Query("""
            select t from FinTransaction t
            where t.orgId = :org and t.sourceId = :src and t.periodKey = :period and t.status in :statuses
            """)
    List<FinTransaction> findInPeriod(@Param("org") Long orgId, @Param("src") Long sourceId, @Param("period") String period,
                                      @Param("statuses") Collection<Enums.TxnStatus> statuses);

    long countByOrgIdAndStatus(Long orgId, Enums.TxnStatus status);
}
