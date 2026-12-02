package com.finrecon.web;

import com.finrecon.core.model.Direction;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.security.CurrentUser;
import com.finrecon.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {

    private final TransactionService txns;

    public TransactionController(TransactionService txns) {
        this.txns = txns;
    }

    @GetMapping
    public Page<FinTransaction> search(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestParam(required = false) String period,
                                       @RequestParam(required = false) Long sourceId,
                                       @RequestParam(required = false) Long batchId,
                                       @RequestParam(required = false) Enums.TxnStatus status,
                                       @RequestParam(required = false) Direction direction,
                                       @RequestParam(required = false) String category,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(required = false) BigDecimal minAmount,
                                       @RequestParam(required = false) BigDecimal maxAmount,
                                       @RequestParam(required = false) Boolean uncategorized,
                                       @RequestParam(defaultValue = "newest") String sort,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        return txns.search(CurrentUser.orgId(), new TransactionService.Filter(from, to, period, sourceId, batchId, status,
                direction, category, q, minAmount, maxAmount, uncategorized), page, size, sort);
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable Long id) {
        return txns.detail(CurrentUser.orgId(), id);
    }

    @GetMapping("/categories")
    public List<String> categories() {
        return txns.categories(CurrentUser.orgId());
    }

    @PatchMapping("/{id}/category")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public FinTransaction category(@PathVariable Long id, @Valid @RequestBody Dtos.CategoryRequest req) {
        return txns.setCategory(CurrentUser.get(), id, req.category());
    }

    @PostMapping("/{id}/exclude")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public FinTransaction exclude(@PathVariable Long id, @Valid @RequestBody(required = false) Dtos.NoteRequest req) {
        return txns.exclude(CurrentUser.get(), id, req == null ? null : req.note());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize("hasAnyRole('ADMIN','ANALYST')")
    public FinTransaction restore(@PathVariable Long id) {
        return txns.restore(CurrentUser.get(), id);
    }
}
