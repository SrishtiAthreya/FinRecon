package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "recon_matches")
@Getter
@Setter
public class ReconMatch {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private Long runId;
    @Enumerated(EnumType.STRING)
    private Enums.MatchType matchType;
    @Enumerated(EnumType.STRING)
    private Enums.MatchStatus status;
    private BigDecimal score;
    private BigDecimal amountDifference;
    private int dateDifferenceDays;
    /** Factor breakdown + reasons from the engine, so every match is explainable. */
    private String explanationJson;
    private String note;
    private Long decidedBy;
    private Instant decidedAt;
    private Instant createdAt;
    @Version
    private Long version;
}
