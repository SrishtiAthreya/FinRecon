package com.finrecon.web;

import com.finrecon.domain.Enums;
import com.finrecon.domain.ReconException;
import com.finrecon.security.CurrentUser;
import com.finrecon.service.ExceptionService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/exceptions")
public class ExceptionController {

    private final ExceptionService service;

    public ExceptionController(ExceptionService service) {
        this.service = service;
    }

    @GetMapping
    public Page<ReconException> search(@RequestParam(required = false) Enums.ExceptionStatus status,
                                       @RequestParam(required = false) Enums.ExceptionType type,
                                       @RequestParam(required = false) Enums.Severity severity,
                                       @RequestParam(required = false) Long runId,
                                       @RequestParam(required = false) Long assignedTo,
                                       @RequestParam(required = false) String period,
                                       @RequestParam(required = false) Boolean openOnly,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        return service.search(CurrentUser.orgId(), new ExceptionService.Filter(status, type, severity, runId, assignedTo,
                period, openOnly), page, size);
    }

    @PostMapping("/{id}/assign")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public ReconException assign(@PathVariable Long id, @RequestBody Dtos.AssignRequest req) {
        return service.assign(CurrentUser.get(), id, req.userId());
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public ReconException resolve(@PathVariable Long id, @Valid @RequestBody Dtos.ResolveRequest req) {
        return service.resolve(CurrentUser.get(), id, req.resolution(), req.note());
    }
}
