package com.finrecon.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "users")
@Getter
@Setter
public class AppUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orgId;
    private String email;
    private String passwordHash;
    private String fullName;
    @Enumerated(EnumType.STRING)
    @Column(name = "user_role")
    private Enums.Role role;
    private boolean active;
    private Instant createdAt;
}
