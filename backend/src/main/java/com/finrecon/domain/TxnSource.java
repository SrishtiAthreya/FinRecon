package com.finrecon.domain;

import com.finrecon.core.model.SignConvention;
import com.finrecon.core.model.SourceType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Where transactions come from: a bank account, the books, a gateway, a card, an invoice feed. */
@Entity
@Table(name = "sources")
@Getter
@Setter
public class TxnSource {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private String name;
    @Enumerated(EnumType.STRING)
    private SourceType sourceType;
    private String currency;
    @Enumerated(EnumType.STRING)
    private SignConvention signConvention;
    /** Flip directions on import (e.g. a ledger exported from the books' debit/credit perspective). */
    private boolean invertDirection;
    /** Counted in spend analytics. Only cash sources by default, so bank + ledger aren't double counted. */
    private boolean analyticsPrimary;
    private Instant createdAt;
}
