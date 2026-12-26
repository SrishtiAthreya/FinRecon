package com.finrecon.service;

import com.finrecon.core.model.Direction;
import com.finrecon.core.model.SourceType;
import com.finrecon.core.report.TallyCalculator;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.ReconRun;
import com.finrecon.domain.TxnSource;
import com.finrecon.repo.RunRepository;
import com.finrecon.repo.TransactionRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests ReportService: the reconciliation report downloads (CSV and Excel).
 * The run lookup and the tally calculation are faked, so we test ONLY "turn results into a file".
 */
@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    // fakes: one per constructor parameter of ReportService
    @Mock RunRepository runs;                 // fake database access for reconciliation runs
    @Mock TransactionRepository txns;         // not used here, but the constructor needs it
    @Mock SourceService sources;              // not used here, but the constructor needs it
    @Mock TallyService tally;                 // fake "work out the tally" helper
    @Mock AuditService audit;                 // fake audit log

    @InjectMocks ReportService service;       // the REAL class under test

    private final AuthUser analyst = new AuthUser(1L, 10L, "analyst@demo.co", Enums.Role.ANALYST);

    /*
     * STORY: a transaction's description starts with "=" (for example "=SUM(A1)") and gets exported to CSV.
     * EXPECT: a ' is added in front, so Excel shows it as text instead of running it as a formula.
     * PROTECTS AGAINST: "CSV injection", a real security attack. No mocks needed for this one.
     */
    @Test
    void csvCellsCannotRunAsExcelFormulas() {
        assertThat(ReportService.csvCell("=SUM(A1)")).isEqualTo("\"'=SUM(A1)\"");
        assertThat(ReportService.csvCell("ACME \"Supplies\"")).isEqualTo("\"ACME \"\"Supplies\"\"\"");  // quotes doubled
        assertThat(ReportService.csvCell(null)).isEqualTo("");
    }

    /*
     * STORY: someone asks for the report of run #99, which doesn't exist for their company.
     * EXPECT: a "not found" error.
     */
    @Test
    void reportForUnknownRunGivesNotFound() {
        when(runs.findByIdAndOrgId(99L, 10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.tallyReport(10L, 99L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not found");
    }

    /*
     * STORY: a user downloads the January report as CSV.
     * EXPECT: a .csv file that starts with the UTF-8 "BOM" (so Excel shows ₹ correctly),
     *         lists unmatched and matched rows, includes the tally status, and the download is audited.
     */
    @Test
    void csvExportContainsSectionsStatusAndBom() {
        // Arrange: fake run #7 and a fake tally result
        stubRunWithResults();

        // Act
        ReportService.Export file = service.export(analyst, 7L, "csv");

        // Assert
        assertThat(file.fileName()).isEqualTo("finrecon-2026-01-run7.csv");
        byte[] b = file.bytes();
        assertThat(new byte[]{b[0], b[1], b[2]}).containsExactly((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);  // the BOM
        String text = new String(b, StandardCharsets.UTF_8);
        assertThat(text).contains("UNMATCHED", "MATCHED", "summary,status,NOT_TALLIED");
        verify(audit).log(eq(analyst), eq("REPORT_EXPORTED"), eq("ReconRun"), eq(7L), anyMap());
    }

    /*
     * STORY: a user downloads the same report as Excel.
     * EXPECT: a real .xlsx file. Every .xlsx is a zip, and every zip file starts with the letters "PK".
     */
    @Test
    void excelExportIsARealSpreadsheet() {
        stubRunWithResults();

        ReportService.Export file = service.export(analyst, 7L, "xlsx");

        assertThat(file.fileName()).isEqualTo("finrecon-2026-01-run7.xlsx");
        assertThat(file.contentType()).contains("spreadsheetml");
        assertThat(file.bytes()[0]).isEqualTo((byte) 'P');
        assertThat(file.bytes()[1]).isEqualTo((byte) 'K');
    }

    // ---------------------------------------------------------------------------------- shared arrange code

    /** Scripts the fakes: run #7 exists, and its tally shows 2 matched rows and 1 unmatched bank row. */
    private void stubRunWithResults() {
        ReconRun run = new ReconRun();
        run.setId(7L);
        run.setOrgId(10L);
        run.setPeriodKey("2026-01");

        TxnSource bank = source(1L, "Bank");
        TxnSource books = source(2L, "Books");
        FinTransaction bankMatched = txn(11L, 1L, "5000.00", "ACME SUPPLIES");
        FinTransaction bankUnmatched = txn(12L, 1L, "250.00", "SMS CHARGES");
        FinTransaction booksMatched = txn(21L, 2L, "5000.00", "ACME SUPPLIES");

        TallyCalculator.Result result = new TallyCalculator.Result(TallyCalculator.Status.NOT_TALLIED,
                new BigDecimal("-250.00"), new BigDecimal("-250.00"), 66.7,
                List.of("1 Bank transaction(s) worth 250.00 have no match in Books"), List.of());

        TallyService.Breakdown breakdown = new TallyService.Breakdown(
                bank, books,
                List.of(bankMatched, bankUnmatched), List.of(booksMatched),   // all rows in the month
                Set.of(11L, 21L), Set.of(), Set.of(), Set.of(),              // matched / cross-period / explained / pending
                List.of(bankUnmatched), List.of(),                           // unmatched bank / unmatched books
                List.of(), result);                                          // open exceptions, result

        when(runs.findByIdAndOrgId(7L, 10L)).thenReturn(Optional.of(run));
        when(tally.compute(run)).thenReturn(breakdown);
    }

    private static TxnSource source(long id, String name) {
        TxnSource s = new TxnSource();
        s.setId(id);
        s.setName(name);
        s.setSourceType(SourceType.BANK);
        s.setCurrency("INR");
        return s;
    }

    private static FinTransaction txn(long id, long sourceId, String amount, String party) {
        FinTransaction t = new FinTransaction();
        t.setId(id);
        t.setSourceId(sourceId);
        t.setTxnDate(LocalDate.of(2026, 1, 15));
        t.setAmount(new BigDecimal(amount));
        t.setDirection(Direction.OUTFLOW);
        t.setCurrency("INR");
        t.setNormCounterparty(party);
        t.setDescription(party);
        t.setStatus(Enums.TxnStatus.UNRECONCILED);
        return t;
    }
}
