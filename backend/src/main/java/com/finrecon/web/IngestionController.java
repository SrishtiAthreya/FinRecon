package com.finrecon.web;

import com.finrecon.core.model.CanonicalField;
import com.finrecon.domain.IngestionBatch;
import com.finrecon.domain.IngestionError;
import com.finrecon.security.CurrentUser;
import com.finrecon.service.IngestionService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ingestion")
public class IngestionController {

    private final IngestionService ingestion;

    public IngestionController(IngestionService ingestion) {
        this.ingestion = ingestion;
    }

    /** Upload any supported file. Returns the batch; status COMPLETED when auto-imported, NEEDS_MAPPING otherwise. */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public IngestionService.BatchView upload(@RequestParam("file") MultipartFile file,
                                             @RequestParam(value = "sourceId", required = false) Long sourceId) {
        return ingestion.upload(CurrentUser.get(), file, sourceId);
    }

    @GetMapping("/batches")
    public Page<IngestionBatch> batches(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ingestion.list(CurrentUser.orgId(), page, size);
    }

    @GetMapping("/batches/{id}")
    public IngestionService.BatchView batch(@PathVariable Long id) {
        return ingestion.get(CurrentUser.orgId(), id);
    }

    @PostMapping("/batches/{id}/preview")
    public List<IngestionService.PreviewRow> preview(@PathVariable Long id, @Valid @RequestBody Dtos.MappingRequest req) {
        return ingestion.preview(CurrentUser.orgId(), id, req.mapping());
    }

    @PostMapping("/batches/{id}/process")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public IngestionService.BatchView process(@PathVariable Long id, @RequestBody(required = false) Dtos.MappingRequest req) {
        return ingestion.process(CurrentUser.get(), id, req == null ? null : req.mapping(),
                req != null && !Boolean.FALSE.equals(req.saveTemplate()));
    }

    @GetMapping("/batches/{id}/issues")
    public List<IngestionError> issues(@PathVariable Long id) {
        return ingestion.issues(CurrentUser.orgId(), id);
    }

    /** The canonical schema, for the mapping UI. */
    @GetMapping("/fields")
    public List<Map<String, Object>> fields() {
        return Arrays.stream(CanonicalField.values())
                .map(f -> Map.<String, Object>of("name", f.name(), "required", f.isRequired(), "examples", f.synonyms().stream().limit(4).toList()))
                .toList();
    }
}
