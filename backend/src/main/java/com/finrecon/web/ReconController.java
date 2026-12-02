package com.finrecon.web;

import com.finrecon.domain.ReconMatch;
import com.finrecon.domain.ReconRun;
import com.finrecon.security.CurrentUser;
import com.finrecon.service.ReconciliationService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/recon")
public class ReconController {

    private final ReconciliationService recon;

    public ReconController(ReconciliationService recon) {
        this.recon = recon;
    }

    /** Send an {@code Idempotency-Key} header to make retries safe: the same key returns the same run. */
    @PostMapping("/runs")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public ReconRun run(@Valid @RequestBody Dtos.RunRequest req,
                        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return recon.run(CurrentUser.get(), req, idempotencyKey);
    }

    @GetMapping("/runs")
    public Page<ReconRun> runs(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return recon.list(CurrentUser.orgId(), page, size);
    }

    @GetMapping("/runs/{id}")
    public Map<String, Object> run(@PathVariable Long id) {
        return recon.detail(CurrentUser.orgId(), id);
    }

    @PostMapping("/runs/{id}/manual-match")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public ReconMatch manual(@PathVariable Long id, @Valid @RequestBody Dtos.ManualMatchRequest req) {
        return recon.manualMatch(CurrentUser.get(), id, req);
    }

    @PostMapping("/matches/{id}/confirm")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public ReconMatch confirm(@PathVariable Long id, @RequestBody(required = false) Dtos.NoteRequest req) {
        return recon.confirm(CurrentUser.get(), id, req == null ? null : req.note());
    }

    @PostMapping("/matches/{id}/reject")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public ReconMatch reject(@PathVariable Long id, @RequestBody(required = false) Dtos.NoteRequest req) {
        return recon.reject(CurrentUser.get(), id, req == null ? null : req.note());
    }
}
