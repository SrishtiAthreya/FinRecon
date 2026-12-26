package com.finrecon.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finrecon.config.AppProperties;
import com.finrecon.core.model.FileFormat;
import com.finrecon.core.model.SourceType;
import com.finrecon.web.ApiException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests FileParsingService: "turn any uploaded file into rows and columns".
 * NO mocks here on purpose: this service has no database or network helpers,
 * so we use the real objects. (Rule: only fake what is slow, external, or not under test.)
 * The sample files come from the project's samples/data folder.
 */
class FileParsingServiceTest {

    // build the real service by hand, with a 50,000-row limit
    private final FileParsingService parser = new FileParsingService(
            new Jsons(new ObjectMapper()),
            new AppProperties(null, null, null, new AppProperties.Ingestion(50000, 0.85)));

    // reads a sample file; tests run from the backend folder, so samples are one level up
    private static byte[] sample(String name) throws Exception {
        return Files.readAllBytes(Path.of("..", "samples", "data", name));
    }

    /*
     * STORY: a user uploads a corporate card statement in Excel.
     * EXPECT: recognised as Excel; the title row is skipped; 6 rows; dates come out as 2026-01-04 (not 46026).
     * PROTECTS AGAINST: Excel dates being read as raw numbers, or the title row being treated as data.
     */
    @Test
    void readsExcelCardStatement() throws Exception {
        FileParsingService.ParsedFile pf = parser.parse("card.xlsx", sample("06_card_statement_jan2026.xlsx"), true);

        assertThat(pf.format()).isEqualTo(FileFormat.XLSX);
        assertThat(pf.table().rows()).hasSize(6);
        assertThat(pf.table().rows().get(0).get("Transaction Date")).isEqualTo("2026-01-04");
        assertThat(pf.table().rows().get(0).get("Merchant Name")).isEqualTo("ZOMATO ORDER");
    }

    /*
     * STORY: a user uploads payment-gateway settlements as JSON, where the records are nested inside "data.items".
     * EXPECT: the 2 records are found automatically; nested fields like fees.total become a column "fees total".
     * PROTECTS AGAINST: only flat JSON working.
     */
    @Test
    void findsNestedJsonRecordsAndFlattensThem() throws Exception {
        FileParsingService.ParsedFile pf = parser.parse("gateway.json", sample("05_gateway_razorpay_jan2026.json"), true);

        assertThat(pf.format()).isEqualTo(FileFormat.JSON);
        assertThat(pf.table().rows()).hasSize(2);
        assertThat(pf.table().headers()).contains("utr", "fees total");
        assertThat(pf.table().rows().get(0).get("utr")).isEqualTo("N014260055501");
    }

    /*
     * STORY: a user uploads a vendor invoice as a PDF.
     * EXPECT: one row, invoice number INV-1043, recognised as a payable invoice.
     * PROTECTS AGAINST: PDF invoices being misread as bank statements.
     */
    @Test
    void extractsOneRowFromPdfInvoice() throws Exception {
        FileParsingService.ParsedFile pf = parser.parse("invoice.pdf", sample("07_invoice_acme_INV-1043.pdf"), true);

        assertThat(pf.format()).isEqualTo(FileFormat.PDF);
        assertThat(pf.detection().type()).isEqualTo(SourceType.INVOICE_PAYABLE);
        assertThat(pf.table().rows()).hasSize(1);
        Map<String, String> invoice = pf.table().rows().get(0);
        assertThat(invoice.get("Invoice Number")).isEqualTo("INV-1043");
        assertThat(invoice.get("Amount")).contains("1,18,000.00");
    }

    /*
     * STORY: someone uploads a random binary file (e.g. a zip or an image renamed).
     * EXPECT: a clear "unsupported file type" error instead of a crash.
     */
    @Test
    void rejectsUnsupportedBinaryFile() {
        byte[] junk = {0, 1, 2, 3, 0, 5, 6, 7};

        assertThatThrownBy(() -> parser.parse("mystery.bin", junk, true))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Unsupported file type");
    }

    /*
     * STORY: someone uploads a CSV that has headers but no transactions.
     * EXPECT: a clear error, so an empty import never looks successful.
     */
    @Test
    void rejectsFileWithHeadersButNoRows() {
        byte[] csv = "Date,Narration,Amount\n".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parser.parse("empty.csv", csv, true))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("No transaction rows");
    }

    /*
     * STORY: a file has more rows than the configured limit.
     * EXPECT: a clear error telling the user to split it (protects the server from huge uploads).
     */
    @Test
    void rejectsFilesOverTheRowLimit() {
        FileParsingService smallLimit = new FileParsingService(new Jsons(new ObjectMapper()),
                new AppProperties(null, null, null, new AppProperties.Ingestion(2, 0.85)));
        byte[] csv = """
                Date,Narration,Amount
                2026-01-01,A,100
                2026-01-02,B,200
                2026-01-03,C,300
                """.getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> smallLimit.parse("big.csv", csv, true))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("the limit is 2");
    }
}
