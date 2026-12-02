package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/** A discrepancy that needs a human: missing items, amount mismatches, suggested matches, suspected duplicates. */
@Entity
@Table(name = "recon_exceptions")
@Getter
@Setter
public class ReconException {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private Long runId;
    @Enumerated(EnumType.STRING)
    @Column(name = "exception_type")
    private Enums.ExceptionType type;
    @Enumerated(EnumType.STRING)
    private Enums.Severity severity;
    @Enumerated(EnumType.STRING)
    private Enums.ExceptionStatus status;
    private Long transactionId;
    private Long matchId;
    private BigDecimal amount;
    private String periodKey;
    private String details;
    private Long assignedTo;
    @Enumerated(EnumType.STRING)
    private Enums.Resolution resolution;
    private String resolutionNote;
    private Long resolvedBy;
    private Instant resolvedAt;
    private Instant createdAt;
    @Version
    private Long version;
}
