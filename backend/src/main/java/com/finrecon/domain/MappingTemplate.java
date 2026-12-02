package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A confirmed column mapping for a header layout. Next file with the same layout imports with no questions. */
@Entity
@Table(name = "mapping_templates")
@Getter
@Setter
public class MappingTemplate {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private Long sourceId;
    private String headerFingerprint;
    private String headersJson;
    private String mappingJson;
    private int usageCount;
    private Instant createdAt;
    private Instant updatedAt;
}
