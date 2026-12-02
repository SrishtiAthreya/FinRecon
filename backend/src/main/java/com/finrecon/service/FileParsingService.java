package com.finrecon.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.finrecon.config.AppProperties;
import com.finrecon.core.ingest.DelimitedTextReader;
import com.finrecon.core.ingest.DocumentTextExtractor;
import com.finrecon.core.ingest.DocumentTypeDetector;
import com.finrecon.core.ingest.FileFormatDetector;
import com.finrecon.core.ingest.GridTableBuilder;
import com.finrecon.core.ingest.XmlRecordReader;
import com.finrecon.core.model.CanonicalField;
import com.finrecon.core.model.FileFormat;
import com.finrecon.core.model.SourceType;
import com.finrecon.core.model.TabularData;
import com.finrecon.core.normalize.DateParser;
import com.finrecon.web.ApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Turns any supported upload into a {@link TabularData}: CSV/TSV/TXT, Excel (xlsx/xls), JSON, XML and PDF
 * (single invoices or text statements). Also detects what kind of document it is.
 */
@Service
public class FileParsingService {

    public record ParsedFile(FileFormat format, TabularData table, DocumentTypeDetector.Detection detection,
                             Map<CanonicalField, String> fixedMapping, List<String> warnings) {
    }

    private final Jsons json;
    private final int maxRows;

    public FileParsingService(Jsons json, AppProperties props) {
        this.json = json;
        this.maxRows = props.ingestion().maxRows();
    }

    public ParsedFile parse(String fileName, byte[] bytes, boolean dayFirst) {
        FileFormat format = FileFormatDetector.detect(fileName, bytes);
        List<String> warnings = new ArrayList<>();
        try {
            ParsedFile pf = switch (format) {
                case CSV, TSV, TXT -> delimited(format, bytes, warnings);
                case XLSX, XLS -> excel(format, bytes, warnings);
                case JSON -> jsonFile(bytes, warnings);
                case XML -> tabular(format, XmlRecordReader.read(bytes), warnings);
                case PDF -> pdf(bytes, dayFirst, warnings);
                case UNKNOWN -> throw ApiException.badRequest(
                        "Unsupported file type. Upload CSV, TSV, TXT, XLSX, XLS, JSON, XML or a text-based PDF.");
            };
            if (pf.table().headers().isEmpty() || pf.table().rows().isEmpty()) {
                throw ApiException.badRequest("No transaction rows were found in this file");
            }
            if (pf.table().rows().size() > maxRows) {
                throw ApiException.badRequest("File has " + pf.table().rows().size() + " rows; the limit is " + maxRows
                        + ". Split it into smaller files.");
            }
            return pf;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("Could not read the file as " + format + ": " + e.getMessage());
        }
    }

    private ParsedFile delimited(FileFormat format, byte[] bytes, List<String> warnings) {
        String text = DelimitedTextReader.decode(bytes);
        char delimiter = format == FileFormat.TSV ? '\t' : DelimitedTextReader.sniffDelimiter(text);
        TabularData table = GridTableBuilder.build(DelimitedTextReader.parse(text, delimiter));
        return tabular(format, table, warnings);
    }

    private ParsedFile tabular(FileFormat format, TabularData table, List<String> warnings) {
        DocumentTypeDetector.Detection d = DocumentTypeDetector.detect(table.headers(), table.preamble());
        return new ParsedFile(format, table, d, null, warnings);
    }

    // ---------------------------------------------------------------------------------------------- Excel

    private ParsedFile excel(FileFormat format, byte[] bytes, List<String> warnings) throws Exception {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            DataFormatter formatter = new DataFormatter();
            Sheet best = null;
            int bestRows = -1;
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                Sheet s = wb.getSheetAt(i);
                int n = s.getPhysicalNumberOfRows();
                if (n > bestRows) {
                    best = s;
                    bestRows = n;
                }
            }
            if (best == null) {
                throw ApiException.badRequest("Workbook has no sheets");
            }
            if (wb.getNumberOfSheets() > 1) {
                warnings.add("Workbook has " + wb.getNumberOfSheets() + " sheets; imported the largest: '" + best.getSheetName() + "'");
            }
            List<List<String>> grid = new ArrayList<>();
            for (Row row : best) {
                List<String> cells = new ArrayList<>();
                short last = row.getLastCellNum();
                for (int c = 0; c < Math.max(0, last); c++) {
                    cells.add(cellText(row.getCell(c), formatter));
                }
                while (grid.size() < row.getRowNum()) {
                    grid.add(new ArrayList<>()); // keep blank rows so line numbers match Excel
                }
                grid.add(cells);
            }
            return tabular(format, GridTableBuilder.build(grid), warnings);
        }
    }

    /** Dates become ISO strings and numbers plain decimals, so Excel's display formats can't mislead parsing. */
    private static String cellText(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (type) {
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? DateParser.fromExcelSerial(cell.getNumericCellValue()).toString()
                    : BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case BLANK, ERROR, _NONE -> null;
            default -> formatter.formatCellValue(cell);
        };
    }

    // ---------------------------------------------------------------------------------------------- JSON

    private ParsedFile jsonFile(byte[] bytes, List<String> warnings) throws Exception {
        JsonNode root = json.mapper().readTree(bytes);
        JsonNode records = findRecordArray(root, 0);
        if (records == null) {
            throw ApiException.badRequest("JSON must be an array of transaction objects (or contain one)");
        }
        LinkedHashSet<String> headers = new LinkedHashSet<>();
        List<Map<String, String>> rows = new ArrayList<>();
        for (JsonNode n : records) {
            if (!n.isObject()) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            flatten(n, "", row, 0);
            headers.addAll(row.keySet());
            rows.add(row);
        }
        List<Map<String, String>> aligned = new ArrayList<>();
        for (Map<String, String> r : rows) {
            Map<String, String> m = new LinkedHashMap<>();
            headers.forEach(h -> m.put(h, r.get(h)));
            aligned.add(m);
        }
        return tabular(FileFormat.JSON, new TabularData(new ArrayList<>(headers), aligned, 0, List.of()), warnings);
    }

    private static JsonNode findRecordArray(JsonNode node, int depth) {
        if (node.isArray() && node.size() > 0 && node.get(0).isObject()) {
            return node;
        }
        if (node.isObject() && depth < 3) {
            JsonNode best = null;
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                JsonNode found = findRecordArray(it.next().getValue(), depth + 1);
                if (found != null && (best == null || found.size() > best.size())) {
                    best = found;
                }
            }
            return best;
        }
        return null;
    }

    private static void flatten(JsonNode n, String prefix, Map<String, String> row, int depth) {
        Iterator<Map.Entry<String, JsonNode>> it = n.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode v = e.getValue();
            String key = prefix + e.getKey();
            if (v.isValueNode()) {
                row.put(key, v.isNull() ? null : v.asText());
            } else if (v.isObject() && depth < 1) {
                flatten(v, key + " ", row, depth + 1);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- PDF

    private ParsedFile pdf(byte[] bytes, boolean dayFirst, List<String> warnings) throws Exception {
        String text;
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            text = stripper.getText(doc);
        }
        if (text == null || text.replaceAll("\\s", "").length() < 20) {
            throw ApiException.badRequest("This PDF has no extractable text (it looks scanned). OCR is not supported "
                    + "in this version — export the statement as CSV/Excel or upload a text-based PDF.");
        }
        if (DocumentTextExtractor.looksLikeInvoice(text)) {
            Map<String, String> row = DocumentTextExtractor.extractInvoice(text);
            if (row == null) {
                throw ApiException.badRequest("Looks like an invoice, but no invoice date and total could be found");
            }
            TabularData t = new TabularData(DocumentTextExtractor.INVOICE_HEADERS, List.of(row), 0, List.of());
            Map<CanonicalField, String> m = new EnumMap<>(CanonicalField.class);
            m.put(CanonicalField.TXN_DATE, "Invoice Date");
            m.put(CanonicalField.INVOICE_NUMBER, "Invoice Number");
            m.put(CanonicalField.REFERENCE, "Invoice Number");
            m.put(CanonicalField.COUNTERPARTY, "Vendor");
            m.put(CanonicalField.AMOUNT, "Amount");
            m.put(CanonicalField.CURRENCY, "Currency");
            m.put(CanonicalField.DESCRIPTION, "Description");
            if (row.get("Invoice Number") == null) {
                warnings.add("No invoice number found in the PDF");
            }
            return new ParsedFile(FileFormat.PDF, t,
                    new DocumentTypeDetector.Detection(SourceType.INVOICE_PAYABLE, 0.8, "PDF invoice layout"), m, warnings);
        }
        List<Map<String, String>> lines = DocumentTextExtractor.extractStatementLines(text, dayFirst);
        TabularData t = new TabularData(DocumentTextExtractor.STATEMENT_HEADERS, lines, 0, List.of());
        Map<CanonicalField, String> m = new EnumMap<>(CanonicalField.class);
        m.put(CanonicalField.TXN_DATE, "Date");
        m.put(CanonicalField.DESCRIPTION, "Description");
        m.put(CanonicalField.DEBIT, "Debit");
        m.put(CanonicalField.CREDIT, "Credit");
        m.put(CanonicalField.BALANCE, "Balance");
        warnings.add("PDF statement lines were extracted from text; review the imported rows");
        return new ParsedFile(FileFormat.PDF, t,
                new DocumentTypeDetector.Detection(SourceType.BANK, 0.6, "dated lines with amounts and balances"), m, warnings);
    }
}
