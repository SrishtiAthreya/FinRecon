package com.finrecon.web;

import com.finrecon.domain.TxnSource;
import com.finrecon.repo.OrganizationRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.security.CurrentUser;
import com.finrecon.service.SourceService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/sources")
public class SourceController {

    private final SourceService sources;
    private final OrganizationRepository orgs;

    public SourceController(SourceService sources, OrganizationRepository orgs) {
        this.sources = sources;
        this.orgs = orgs;
    }

    @GetMapping
    public List<TxnSource> list() {
        return sources.list(CurrentUser.orgId());
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public TxnSource create(@Valid @RequestBody Dtos.SourceRequest req) {
        AuthUser u = CurrentUser.get();
        return sources.create(u, req, orgs.findById(u.orgId()).orElseThrow().getBaseCurrency());
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public TxnSource update(@PathVariable Long id, @Valid @RequestBody Dtos.SourceRequest req) {
        return sources.update(CurrentUser.get(), id, req);
    }
}
