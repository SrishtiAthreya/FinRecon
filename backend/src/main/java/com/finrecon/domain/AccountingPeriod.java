package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A month (YYYY-MM). Closing it freezes imports and reconciliation for that month. */
@Entity
@Table(name = "accounting_periods")
@Getter
@Setter
public class AccountingPeriod {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private String periodKey;
    @Enumerated(EnumType.STRING)
    private Enums.PeriodStatus status;
    private Long closedBy;
    private Instant closedAt;
}
