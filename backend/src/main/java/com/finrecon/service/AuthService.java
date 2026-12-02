package com.finrecon.service;

import com.finrecon.domain.AppUser;
import com.finrecon.domain.Enums;
import com.finrecon.domain.Organization;
import com.finrecon.repo.OrganizationRepository;
import com.finrecon.repo.UserRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.security.JwtService;
import com.finrecon.web.ApiException;
import com.finrecon.web.Dtos;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class AuthService {

    private final UserRepository users;
    private final OrganizationRepository orgs;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AuditService audit;
    private final SourceService sources;
    private final RulesService rules;

    public AuthService(UserRepository users, OrganizationRepository orgs, PasswordEncoder encoder, JwtService jwt,
                       AuditService audit, SourceService sources, RulesService rules) {
        this.users = users;
        this.orgs = orgs;
        this.encoder = encoder;
        this.jwt = jwt;
        this.audit = audit;
        this.sources = sources;
        this.rules = rules;
    }

    /** Creates a new organisation with its first ADMIN user, default rules and two starter sources. */
    @Transactional
    public Dtos.AuthResponse register(Dtos.RegisterRequest req) {
        if (users.existsByEmailIgnoreCase(req.email())) {
            throw ApiException.conflict("An account with this email already exists");
        }
        Organization org = new Organization();
        org.setName(req.organizationName().trim());
        org.setBaseCurrency(req.baseCurrency() == null ? "INR" : req.baseCurrency());
        org.setDayFirst(true);
        org.setCreatedAt(Instant.now());
        orgs.save(org);

        AppUser u = newUser(org.getId(), req.email(), req.fullName(), req.password(), Enums.Role.ADMIN);
        AuthUser principal = toPrincipal(u);
        rules.getOrCreate(org.getId());
        sources.createDefaults(principal, org.getBaseCurrency());
        audit.log(principal, "ORG_REGISTERED", "Organization", org.getId(), Map.of("name", org.getName()));
        return new Dtos.AuthResponse(jwt.issue(principal), jwt.ttlMinutes(), view(u, org));
    }

    @Transactional(readOnly = true)
    public Dtos.AuthResponse login(Dtos.LoginRequest req) {
        AppUser u = users.findByEmailIgnoreCase(req.email())
                .filter(AppUser::isActive)
                .filter(x -> encoder.matches(req.password(), x.getPasswordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Invalid email or password"));
        Organization org = orgs.findById(u.getOrgId()).orElseThrow();
        return new Dtos.AuthResponse(jwt.issue(toPrincipal(u)), jwt.ttlMinutes(), view(u, org));
    }

    @Transactional(readOnly = true)
    public Dtos.UserView me(AuthUser user) {
        AppUser u = users.findById(user.userId()).orElseThrow(() -> ApiException.notFound("User"));
        return view(u, orgs.findById(u.getOrgId()).orElseThrow());
    }

    @Transactional(readOnly = true)
    public List<Dtos.UserView> listUsers(AuthUser admin) {
        Organization org = orgs.findById(admin.orgId()).orElseThrow();
        return users.findByOrgIdOrderByCreatedAtAsc(admin.orgId()).stream().map(u -> view(u, org)).toList();
    }

    @Transactional
    public Dtos.UserView createUser(AuthUser admin, Dtos.CreateUserRequest req) {
        if (users.existsByEmailIgnoreCase(req.email())) {
            throw ApiException.conflict("An account with this email already exists");
        }
        AppUser u = newUser(admin.orgId(), req.email(), req.fullName(), req.password(), req.role());
        audit.log(admin, "USER_CREATED", "User", u.getId(), Map.of("email", u.getEmail(), "role", u.getRole().name()));
        return view(u, orgs.findById(admin.orgId()).orElseThrow());
    }

    @Transactional
    public Dtos.UserView updateUser(AuthUser admin, Long userId, Dtos.UpdateUserRequest req) {
        AppUser u = users.findByIdAndOrgId(userId, admin.orgId()).orElseThrow(() -> ApiException.notFound("User"));
        if (u.getId().equals(admin.userId()) && (req.role() != null && req.role() != Enums.Role.ADMIN
                || Boolean.FALSE.equals(req.active()))) {
            throw ApiException.badRequest("You cannot remove your own admin access");
        }
        if (req.role() != null) {
            u.setRole(req.role());
        }
        if (req.active() != null) {
            u.setActive(req.active());
        }
        audit.log(admin, "USER_UPDATED", "User", u.getId(), Map.of("role", u.getRole().name(), "active", u.isActive()));
        return view(u, orgs.findById(admin.orgId()).orElseThrow());
    }

    private AppUser newUser(Long orgId, String email, String name, String password, Enums.Role role) {
        AppUser u = new AppUser();
        u.setOrgId(orgId);
        u.setEmail(email.trim().toLowerCase());
        u.setFullName(name.trim());
        u.setPasswordHash(encoder.encode(password));
        u.setRole(role);
        u.setActive(true);
        u.setCreatedAt(Instant.now());
        return users.save(u);
    }

    private static AuthUser toPrincipal(AppUser u) {
        return new AuthUser(u.getId(), u.getOrgId(), u.getEmail(), u.getRole());
    }

    private static Dtos.UserView view(AppUser u, Organization org) {
        return new Dtos.UserView(u.getId(), u.getEmail(), u.getFullName(), u.getRole(), u.isActive(), org.getId(), org.getName());
    }
}
