package com.finrecon.domain;

import com.finrecon.core.model.FileFormat;
import com.finrecon.core.model.SourceType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** One uploaded file and everything we learned while importing it. */
@Entity
@Table(name = "ingestion_batches")
@Getter
@Setter
public class IngestionBatch {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private Long sourceId;
    private String fileName;
    private String fileHash;
    private long fileSize;
    @Enumerated(EnumType.STRING)
    private FileFormat fileFormat;
    @Enumerated(EnumType.STRING)
    private SourceType detectedType;
    private BigDecimal detectionConfidence;
    private String detectionReason;
    private String storageKey;
    @Enumerated(EnumType.STRING)
    private Enums.BatchStatus status;
    private String headersJson;
    private String headerFingerprint;
    private String mappingJson;
    private BigDecimal mappingConfidence;
    @Enumerated(EnumType.STRING)
    private Enums.MappingOrigin mappingOrigin;
    private int totalRows;
    private int importedRows;
    private int duplicateRows;
    private int suspectRows;
    private int errorRows;
    private BigDecimal totalInflow;
    private BigDecimal totalOutflow;
    private LocalDate periodFrom;
    private LocalDate periodTo;
    private String message;
    private Long uploadedBy;
    private Instant createdAt;
    private Instant completedAt;
    @Version
    private Long version;
}
