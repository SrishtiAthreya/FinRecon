package com.finrecon.security;

import com.finrecon.domain.Enums;

/** The authenticated principal. Every service call is scoped by {@link #orgId()} for tenant isolation. */
public record AuthUser(Long userId, Long orgId, String email, Enums.Role role) {
}
