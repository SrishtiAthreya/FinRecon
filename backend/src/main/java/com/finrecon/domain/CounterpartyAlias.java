package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Two names confirmed (through a reviewed match) to be the same party, e.g. "AMZN MKTP" = "AMAZON SELLER SERVICES". */
@Entity
@Table(name = "counterparty_aliases")
@Getter
@Setter
public class CounterpartyAlias {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    @Column(name = "name_a")
    private String nameA;
    @Column(name = "name_b")
    private String nameB;
    private int confirmations;
}
