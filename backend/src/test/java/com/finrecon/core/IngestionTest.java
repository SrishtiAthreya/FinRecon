package com.finrecon.core;

import com.finrecon.core.ingest.DelimitedTextReader;
import com.finrecon.core.ingest.DocumentTextExtractor;
import com.finrecon.core.ingest.DocumentTypeDetector;
import com.finrecon.core.ingest.FieldMapper;
import com.finrecon.core.ingest.FileFormatDetector;
import com.finrecon.core.ingest.GridTableBuilder;
import com.finrecon.core.ingest.RecordNormalizer;
import com.finrecon.core.ingest.XmlRecordReader;
import com.finrecon.core.model.CanonicalField;
import com.finrecon.core.model.Direction;
import com.finrecon.core.model.FileFormat;
import com.finrecon.core.model.NormalizeOptions;
import com.finrecon.core.model.NormalizedRecord;
import com.finrecon.core.model.SignConvention;
import com.finrecon.core.model.SourceType;
import com.finrecon.core.model.TabularData;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class IngestionTest {

    private static final String BANK_CSV = """
            HDFC BANK LTD
            Statement of account for 01/01/2026 to 31/01/2026
            Account No: XXXX1234

            Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance
            02/01/26,NEFT-HDFC0001234-ACME SUPPLIES PVT LTD-INV1043,UTR0000123401,02/01/26,"1,18,000.00",,"8,82,000.00"
            05/01/26,UPI/412233445566/SWIGGY LIMITED/okaxis,412233445566,05/01/26,450.00,,"8,81,550.00"
            15/01/26,NEFT CR-GLOBEX CORP-PAYMENT FOR INV-S-221,UTR0000999911,15/01/26,,"2,50,000.00","11,31,550.00"
            ,Closing Balance,,,,,"11,31,550.00"
            """;

    private TabularData bankTable() {
        String text = DelimitedTextReader.decode(BANK_CSV.getBytes(StandardCharsets.UTF_8));
        return GridTableBuilder.build(DelimitedTextReader.parse(text, DelimitedTextReader.sniffDelimiter(text)));
    }

    @Test
    void detectsHeaderBelowPreamble() {
        TabularData t = bankTable();
        assertEquals("Date", t.headers().get(0));
        assertEquals(4, t.rows().size());
        assertTrue(t.preamble().get(0).contains("HDFC"));
    }

    @Test
    void suggestsMappingForBankStatement() {
        FieldMapper.Suggestion s = FieldMapper.suggest(bankTable().headers(), Map.of());
        assertEquals("Date", s.mapping().get(CanonicalField.TXN_DATE));
        assertEquals("Withdrawal Amt.", s.mapping().get(CanonicalField.DEBIT));
        assertEquals("Deposit Amt.", s.mapping().get(CanonicalField.CREDIT));
        assertEquals("Narration", s.mapping().get(CanonicalField.DESCRIPTION));
        assertEquals("Chq./Ref.No.", s.mapping().get(CanonicalField.REFERENCE));
        assertEquals("Closing Balance", s.mapping().get(CanonicalField.BALANCE));
        assertTrue(s.isComplete());
        assertTrue(s.overallConfidence() >= 0.8, "confidence " + s.overallConfidence());
    }

    @Test
    void learnedSynonymOverridesUnknownHeader() {
        FieldMapper.Suggestion before = FieldMapper.suggest(List.of("Posted On", "Txn Amt", "Info"), Map.of());
        assertFalse(before.isComplete());
        FieldMapper.Suggestion after = FieldMapper.suggest(List.of("Posted On", "Txn Amt", "Info"),
                Map.of("posted on", CanonicalField.TXN_DATE, "txn amt", CanonicalField.AMOUNT));
        assertTrue(after.isComplete());
        assertEquals("Posted On", after.mapping().get(CanonicalField.TXN_DATE));
    }

    @Test
    void normalizesBankRowsAndSkipsSummaryLines() {
        TabularData t = bankTable();
        FieldMapper.Suggestion s = FieldMapper.suggest(t.headers(), Map.of());
        RecordNormalizer.BatchResult r = RecordNormalizer.normalizeAll(t, s.mapping(), NormalizeOptions.defaults());
        assertEquals(3, r.records().size());
        assertEquals(0, r.errors().size());
        NormalizedRecord first = r.records().get(0);
        assertEquals(new BigDecimal("118000.00"), first.amount());
        assertEquals(Direction.OUTFLOW, first.direction());
        assertEquals("ACME SUPPLIES", first.normalizedCounterparty());
        assertEquals("INV-1043", first.invoiceNumber());
        assertEquals("2026-01", first.periodKey());
        assertEquals(Direction.INFLOW, r.records().get(2).direction());
    }

    @Test
    void signConventionAndInversionApply() {
        TabularData t = new TabularData(List.of("Date", "Amount", "Payee"),
                List.of(Map.of("Date", "2026-01-10", "Amount", "500", "Payee", "Uber")), 0, List.of());
        Map<CanonicalField, String> m = Map.of(CanonicalField.TXN_DATE, "Date", CanonicalField.AMOUNT, "Amount",
                CanonicalField.COUNTERPARTY, "Payee");
        NormalizeOptions expense = new NormalizeOptions(true, "INR", SignConvention.POSITIVE_IS_OUTFLOW, false);
        assertEquals(Direction.OUTFLOW, RecordNormalizer.normalizeAll(t, m, expense).records().get(0).direction());
        NormalizeOptions inverted = new NormalizeOptions(true, "INR", SignConvention.POSITIVE_IS_OUTFLOW, true);
        assertEquals(Direction.INFLOW, RecordNormalizer.normalizeAll(t, m, inverted).records().get(0).direction());
    }

    @Test
    void rejectsBadRowsWithReasons() {
        TabularData t = new TabularData(List.of("Date", "Amount"),
                List.of(Map.of("Date", "not a date", "Amount", "10"), Map.of("Date", "2026-01-01", "Amount", "abc")),
                0, List.of());
        RecordNormalizer.BatchResult r = RecordNormalizer.normalizeAll(t,
                Map.of(CanonicalField.TXN_DATE, "Date", CanonicalField.AMOUNT, "Amount"), NormalizeOptions.defaults());
        assertEquals(0, r.records().size());
        assertEquals(2, r.errors().size());
        assertTrue(r.errors().get(0).reason().contains("Unrecognised date"));
    }

    @Test
    void detectsFormatsAndDocumentTypes() {
        assertEquals(FileFormat.PDF, FileFormatDetector.detect("x.bin", "%PDF-1.7".getBytes()));
        assertEquals(FileFormat.JSON, FileFormatDetector.detect("x.txt", "  [{\"a\":1}]".getBytes()));
        assertEquals(FileFormat.XML, FileFormatDetector.detect("x", "<?xml version=\"1.0\"?><a/>".getBytes()));
        assertEquals(FileFormat.CSV, FileFormatDetector.detect("x.csv", "a,b\n1,2".getBytes()));
        assertEquals(SourceType.BANK, DocumentTypeDetector.detect(bankTable().headers(), bankTable().preamble()).type());
        assertEquals(SourceType.LEDGER, DocumentTypeDetector.detect(
                List.of("Voucher No", "Voucher Date", "Ledger", "Particulars", "Debit Amount", "Credit Amount"), List.of()).type());
        assertEquals(SourceType.LEDGER, DocumentTypeDetector.detect(
                List.of("Voucher Date", "Voucher No", "Party Name", "Narration", "Payment", "Receipt", "Ref/Invoice No"), List.of()).type());
    }

    @Test
    void extractsInvoiceFromPdfText() {
        String text = """
                Acme Supplies Pvt Ltd
                GSTIN: 27ABCDE1234F1Z5
                TAX INVOICE
                Invoice No: INV-1043
                Invoice Date: 28/12/2025
                Bill To: FinRecon Demo Co
                Subtotal 1,00,000.00
                GST 18% 18,000.00
                Grand Total ₹1,18,000.00
                """;
        assertTrue(DocumentTextExtractor.looksLikeInvoice(text));
        Map<String, String> row = DocumentTextExtractor.extractInvoice(text);
        assertNotNull(row);
        assertEquals("INV-1043", row.get("Invoice Number"));
        assertEquals("28/12/2025", row.get("Invoice Date"));
        assertEquals("₹1,18,000.00", row.get("Amount"));
        assertEquals("Acme Supplies Pvt Ltd", row.get("Vendor"));
    }

    @Test
    void extractsStatementLinesUsingBalanceMovement() {
        String text = """
                01/01/2026 Opening balance 0.00 10,000.00
                02/01/2026 NEFT ACME SUPPLIES 1,000.00 9,000.00
                03/01/2026 SALARY CREDIT JAN 5,000.00 14,000.00
                """;
        List<Map<String, String>> rows = DocumentTextExtractor.extractStatementLines(text, true);
        assertEquals(2, rows.size());
        assertEquals("1000.00", rows.get(0).get("Debit"));
        assertEquals("5000.00", rows.get(1).get("Credit"));
    }

    @Test
    void readsXmlRecords() throws Exception {
        String xml = """
                <?xml version="1.0"?>
                <Export><Header><Company>Demo</Company></Header>
                  <Txn><Date>2026-01-02</Date><Amount>100.00</Amount><Payee>A</Payee></Txn>
                  <Txn><Date>2026-01-03</Date><Amount>200.00</Amount><Payee>B</Payee></Txn>
                </Export>
                """;
        TabularData t = XmlRecordReader.read(xml.getBytes(StandardCharsets.UTF_8));
        assertEquals(2, t.rows().size());
        assertEquals("200.00", t.rows().get(1).get("Amount"));
    }
}
