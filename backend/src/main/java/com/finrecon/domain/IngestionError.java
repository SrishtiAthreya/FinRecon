package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "ingestion_errors")
@Getter
@Setter
public class IngestionError {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long batchId;
    private int lineNo;
    @Enumerated(EnumType.STRING)
    private Enums.RowIssueKind kind;
    private String reason;
    private String rawData;
}
