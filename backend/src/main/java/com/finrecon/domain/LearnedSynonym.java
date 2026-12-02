package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** "In this organisation, a column called X means canonical field Y" — learned from mapping corrections. */
@Entity
@Table(name = "learned_synonyms")
@Getter
@Setter
public class LearnedSynonym {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private String headerNorm;
    private String fieldName;
    private int hits;
}
