package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "recon_runs")
@Getter
@Setter
public class ReconRun {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private String periodKey;
    @Column(name = "source_a_id")
    private Long sourceAId;
    @Column(name = "source_b_id")
    private Long sourceBId;
    @Enumerated(EnumType.STRING)
    private Enums.RunStatus status;
    private String idempotencyKey;
    @Column(name = "count_a")
    private int countA;
    @Column(name = "count_b")
    private int countB;
    private int autoMatched;
    private int suggested;
    @Column(name = "unmatched_a")
    private int unmatchedA;
    @Column(name = "unmatched_b")
    private int unmatchedB;
    @Column(name = "inflow_a")
    private BigDecimal inflowA = BigDecimal.ZERO;
    @Column(name = "outflow_a")
    private BigDecimal outflowA = BigDecimal.ZERO;
    @Column(name = "inflow_b")
    private BigDecimal inflowB = BigDecimal.ZERO;
    @Column(name = "outflow_b")
    private BigDecimal outflowB = BigDecimal.ZERO;
    private String tallyStatus;
    /** The exact rules used, so a past result can always be explained even after rules change. */
    private String rulesSnapshot;
    private String message;
    private Long createdBy;
    private Instant startedAt;
    private Instant finishedAt;
    @Version
    private Long version;
}
