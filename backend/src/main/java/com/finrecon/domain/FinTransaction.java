package com.finrecon.domain;

import com.finrecon.core.model.Direction;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** A normalized transaction. Amount is always positive; {@link #direction} carries the sign. */
@Entity
@Table(name = "transactions")
@Getter
@Setter
public class FinTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private Long sourceId;
    private Long batchId;
    private LocalDate txnDate;
    private LocalDate valueDate;
    private String periodKey;
    private BigDecimal amount;
    @Enumerated(EnumType.STRING)
    private Direction direction;
    private String currency;
    private String description;
    @Column(name = "norm_description")
    private String normDescription;
    private String counterparty;
    @Column(name = "norm_counterparty")
    private String normCounterparty;
    private String reference;
    private String invoiceNumber;
    private String accountRef;
    private String category;
    @Enumerated(EnumType.STRING)
    private Enums.CategorySource categorySource;
    private BigDecimal categoryConfidence;
    /** Space-separated reference tokens used by the matching engine. */
    private String refTokens;
    private String fingerprint;
    @Enumerated(EnumType.STRING)
    private Enums.TxnStatus status;
    private Long duplicateOfId;
    private BigDecimal duplicateScore;
    private Integer lineNo;
    private String rawData;
    private Instant createdAt;
    @Version
    private Long version;

    public BigDecimal signedAmount() {
        return direction == Direction.INFLOW ? amount : amount.negate();
    }
}
