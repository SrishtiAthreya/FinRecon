package com.finrecon.web;

import com.finrecon.security.CurrentUser;
import com.finrecon.service.DashboardService;
import com.finrecon.service.ReportService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ReportController {

    private final ReportService reports;
    private final DashboardService dashboard;

    public ReportController(ReportService reports, DashboardService dashboard) {
        this.reports = reports;
        this.dashboard = dashboard;
    }

    @GetMapping("/reports/runs/{id}/tally")
    public Map<String, Object> tally(@PathVariable Long id) {
        return reports.tallyReport(CurrentUser.orgId(), id);
    }

    @GetMapping("/reports/runs/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id, @RequestParam(defaultValue = "xlsx") String format) {
        ReportService.Export e = reports.export(CurrentUser.get(), id, format);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(e.fileName()).build().toString())
                .contentType(MediaType.parseMediaType(e.contentType()))
                .body(e.bytes());
    }

    @GetMapping("/reports/periods/{period}")
    public Map<String, Object> period(@PathVariable String period) {
        if (!period.matches("\\d{4}-(0[1-9]|1[0-2])")) {
            throw ApiException.badRequest("Period must look like 2026-01");
        }
        return reports.periodSummary(CurrentUser.orgId(), period);
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard(@RequestParam(required = false) String from,
                                         @RequestParam(required = false) String to,
                                         @RequestParam(required = false) List<Long> sourceIds) {
        return dashboard.dashboard(CurrentUser.orgId(), blankToNull(from), blankToNull(to), sourceIds);
    }

    private static String blankToNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        if (!s.matches("\\d{4}-(0[1-9]|1[0-2])")) {
            throw ApiException.badRequest("Periods must look like 2026-01");
        }
        return s;
    }
}
