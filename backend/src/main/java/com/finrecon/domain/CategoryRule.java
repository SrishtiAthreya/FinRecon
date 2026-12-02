package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Counterparty -> category, learned from manual categorisation (or created by an admin). */
@Entity
@Table(name = "category_rules")
@Getter
@Setter
public class CategoryRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private String normCounterparty;
    private String category;
    private int hits;
    /** LEARNED or MANUAL */
    private String ruleOrigin;
}
