package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/** Organisation-level business rules for duplicate detection and matching. */
@Entity
@Table(name = "recon_rules")
@Getter
@Setter
public class ReconRules {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private int dateToleranceDays = 3;
    private BigDecimal amountToleranceAbs = new BigDecimal("1.00");
    private BigDecimal amountTolerancePct = BigDecimal.ZERO;
    private BigDecimal autoMatchScore = new BigDecimal("85");
    private BigDecimal suggestScore = new BigDecimal("60");
    private boolean groupMatching = true;
    private int maxGroupSize = 4;
    private int duplicateWindowDays = 3;
    private BigDecimal duplicateThreshold = new BigDecimal("0.85");
    private BigDecimal highValueThreshold = new BigDecimal("100000");
    private Instant updatedAt;
    @Version
    private Long version;
}
