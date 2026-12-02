package com.finrecon.service;

import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.ReconException;
import com.finrecon.domain.ReconRun;
import com.finrecon.domain.TxnSource;
import com.finrecon.repo.RunRepository;
import com.finrecon.repo.TransactionRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.web.ApiException;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Tally / not-tally reports, period summaries and downloadable XLSX/CSV exports. */
@Service
public class ReportService {

    private final RunRepository runs;
    private final TransactionRepository txns;
    private final SourceService sources;
    private final TallyService tally;
    private final AuditService audit;

    public ReportService(RunRepository runs, TransactionRepository txns, SourceService sources, TallyService tally,
                         AuditService audit) {
        this.runs = runs;
        this.txns = txns;
        this.sources = sources;
        this.tally = tally;
        this.audit = audit;
    }

    public record Export(String fileName, String contentType, byte[] bytes) {
    }

    @Transactional
    public Map<String, Object> tallyReport(Long orgId, Long runId) {
        ReconRun run = runs.findByIdAndOrgId(runId, orgId).orElseThrow(() -> ApiException.notFound("Run"));
        TallyService.Breakdown b = tally.compute(run);
        if (run.getStatus() == Enums.RunStatus.COMPLETED) {
            run.setTallyStatus(b.result().status().name());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run", run);
        out.put("period", run.getPeriodKey());
        out.put("status", b.result().status());
        out.put("reasons", b.result().reasons());
        out.put("notes", b.result().notes());
        out.put("netDifference", b.result().netDifference());
        out.put("adjustedDifference", b.result().adjustedDifference());
        out.put("matchRatePct", b.result().matchRatePct());
        out.put("sideA", side(b.sourceA(), b.monthA(), b));
        out.put("sideB", side(b.sourceB(), b.monthB(), b));
        out.put("unmatchedA", b.unmatchedA());
        out.put("unmatchedB", b.unmatchedB());
        out.put("explained", explainedItems(b));
        out.put("openExceptions", b.openExceptions());
        out.put("superseded", run.getStatus() == Enums.RunStatus.SUPERSEDED);
        out.put("generatedAt", Instant.now());
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> periodSummary(Long orgId, String period) {
        List<Map<String, Object>> perSource = new ArrayList<>();
        Set<Enums.TxnStatus> counted = EnumSet.complementOf(EnumSet.of(Enums.TxnStatus.EXCLUDED));
        for (TxnSource s : sources.list(orgId)) {
            List<FinTransaction> list = txns.findInPeriod(orgId, s.getId(), period, counted);
            if (list.isEmpty()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("source", s);
            row.put("count", list.size());
            row.put("inflow", sum(list, com.finrecon.core.model.Direction.INFLOW));
            row.put("outflow", sum(list, com.finrecon.core.model.Direction.OUTFLOW));
            row.put("unreconciled", list.stream().filter(t -> t.getStatus() == Enums.TxnStatus.UNRECONCILED).count());
            row.put("inReview", list.stream().filter(t -> t.getStatus() == Enums.TxnStatus.IN_REVIEW).count());
            row.put("suspectedDuplicates", list.stream().filter(t -> t.getStatus() == Enums.TxnStatus.DUPLICATE_SUSPECT).count());
            perSource.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("period", period);
        out.put("sources", perSource);
        out.put("runs", runs.findByOrgIdAndPeriodKeyAndStatus(orgId, period, Enums.RunStatus.COMPLETED));
        return out;
    }

    // ============================================================================================ exports

    @Transactional
    public Export export(AuthUser user, Long runId, String format) {
        ReconRun run = runs.findByIdAndOrgId(runId, user.orgId()).orElseThrow(() -> ApiException.notFound("Run"));
        TallyService.Breakdown b = tally.compute(run);
        String base = "finrecon-" + run.getPeriodKey() + "-run" + run.getId();
        Export e = "csv".equalsIgnoreCase(format) ? csv(base, run, b) : xlsx(base, run, b);
        audit.log(user, "REPORT_EXPORTED", "ReconRun", runId, AuditService.kv("format", format, "status", b.result().status().name()));
        return e;
    }

    private Export xlsx(String base, ReconRun run, TallyService.Breakdown b) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = wb.createCellStyle();
            Font f = wb.createFont();
            f.setBold(true);
            bold.setFont(f);
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));

            Sheet s = wb.createSheet("Summary");
            int r = 0;
            r = kv(s, r, bold, "FinRecon reconciliation report", "");
            r = kv(s, r, bold, "Period", run.getPeriodKey());
            r = kv(s, r, bold, "Source A", b.sourceA().getName());
            r = kv(s, r, bold, "Source B", b.sourceB().getName());
            r = kv(s, r, bold, "Status", b.result().status().name());
            r = kv(s, r, bold, "Match rate %", String.valueOf(b.result().matchRatePct()));
            r = kv(s, r, bold, "Net difference", b.result().netDifference().toPlainString());
            r = kv(s, r, bold, "Difference after reconciling items", b.result().adjustedDifference().toPlainString());
            r = kv(s, r, bold, "Generated at (UTC)", Instant.now().toString());
            r++;
            Row h = s.createRow(r++);
            String[] cols = {"", "Count", "Inflow", "Outflow", "Net"};
            for (int i = 0; i < cols.length; i++) {
                h.createCell(i).setCellValue(cols[i]);
                h.getCell(i).setCellStyle(bold);
            }
            r = totalsRow(s, r, money, b.sourceA().getName(), b.monthA());
            r = totalsRow(s, r, money, b.sourceB().getName(), b.monthB());
            r++;
            s.createRow(r++).createCell(0).setCellValue("Reasons");
            for (String reason : b.result().reasons()) {
                s.createRow(r++).createCell(0).setCellValue("• " + reason);
            }
            for (String note : b.result().notes()) {
                s.createRow(r++).createCell(0).setCellValue("ℹ " + note);
            }
            s.setColumnWidth(0, 12000);
            s.setColumnWidth(1, 9000);

            txnSheet(wb, "Unmatched " + safeSheet(b.sourceA().getName()), b.unmatchedA(), bold, money);
            txnSheet(wb, "Unmatched " + safeSheet(b.sourceB().getName()), b.unmatchedB(), bold, money);
            List<FinTransaction> matched = new ArrayList<>();
            b.monthA().stream().filter(t -> b.matched().contains(t.getId())).forEach(matched::add);
            b.monthB().stream().filter(t -> b.matched().contains(t.getId())).forEach(matched::add);
            txnSheet(wb, "Matched", matched, bold, money);
            List<FinTransaction> explained = new ArrayList<>();
            b.monthA().stream().filter(t -> b.explained().contains(t.getId()) || b.crossPeriod().contains(t.getId())).forEach(explained::add);
            b.monthB().stream().filter(t -> b.explained().contains(t.getId()) || b.crossPeriod().contains(t.getId())).forEach(explained::add);
            txnSheet(wb, "Reconciling items", explained, bold, money);
            exceptionSheet(wb, b.openExceptions(), bold, money);
            wb.write(out);
            return new Export(base + ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Export csv(String base, ReconRun run, TallyService.Breakdown b) {
        StringBuilder sb = new StringBuilder();
        sb.append("section,source,transaction_id,date,direction,amount,currency,counterparty,description,reference,status\n");
        Map<Long, String> sourceName = Map.of(b.sourceA().getId(), b.sourceA().getName(), b.sourceB().getId(), b.sourceB().getName());
        appendCsv(sb, "UNMATCHED", b.unmatchedA(), sourceName);
        appendCsv(sb, "UNMATCHED", b.unmatchedB(), sourceName);
        appendCsv(sb, "MATCHED", b.monthA().stream().filter(t -> b.matched().contains(t.getId())).toList(), sourceName);
        appendCsv(sb, "MATCHED", b.monthB().stream().filter(t -> b.matched().contains(t.getId())).toList(), sourceName);
        appendCsv(sb, "RECONCILING_ITEM", concat(b.monthA(), b.monthB()).stream()
                .filter(t -> b.explained().contains(t.getId()) || b.crossPeriod().contains(t.getId())).toList(), sourceName);
        sb.append("\nsummary,status,").append(b.result().status()).append('\n');
        sb.append("summary,net_difference,").append(b.result().netDifference().toPlainString()).append('\n');
        sb.append("summary,adjusted_difference,").append(b.result().adjustedDifference().toPlainString()).append('\n');
        for (String reason : b.result().reasons()) {
            sb.append("summary,reason,").append(csvCell(reason)).append('\n');
        }
        // UTF-8 BOM so Excel opens ₹ and other symbols correctly
        byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[body.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(body, 0, withBom, 3, body.length);
        return new Export(base + ".csv", "text/csv; charset=utf-8", withBom);
    }

    // ============================================================================================ helpers

    private Map<String, Object> side(TxnSource s, List<FinTransaction> month, TallyService.Breakdown b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", s);
        m.put("count", month.size());
        BigDecimal in = sum(month, com.finrecon.core.model.Direction.INFLOW);
        BigDecimal out = sum(month, com.finrecon.core.model.Direction.OUTFLOW);
        m.put("inflow", in);
        m.put("outflow", out);
        m.put("net", in.subtract(out));
        m.put("matched", month.stream().filter(t -> b.matched().contains(t.getId())).count());
        m.put("crossPeriod", month.stream().filter(t -> b.crossPeriod().contains(t.getId())).count());
        m.put("explained", month.stream().filter(t -> b.explained().contains(t.getId())).count());
        m.put("pending", month.stream().filter(t -> b.pending().contains(t.getId())).count());
        m.put("unmatched", month.stream().filter(t -> !b.matched().contains(t.getId()) && !b.crossPeriod().contains(t.getId())
                && !b.explained().contains(t.getId()) && !b.pending().contains(t.getId())).count());
        return m;
    }

    private static List<FinTransaction> explainedItems(TallyService.Breakdown b) {
        return concat(b.monthA(), b.monthB()).stream()
                .filter(t -> b.explained().contains(t.getId()) || b.crossPeriod().contains(t.getId()))
                .collect(Collectors.toList());
    }

    private static List<FinTransaction> concat(List<FinTransaction> a, List<FinTransaction> b) {
        List<FinTransaction> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static int kv(Sheet s, int r, CellStyle bold, String k, String v) {
        Row row = s.createRow(r);
        row.createCell(0).setCellValue(k);
        row.getCell(0).setCellStyle(bold);
        row.createCell(1).setCellValue(v);
        return r + 1;
    }

    private static int totalsRow(Sheet s, int r, CellStyle money, String name, List<FinTransaction> list) {
        BigDecimal in = sum(list, com.finrecon.core.model.Direction.INFLOW);
        BigDecimal out = sum(list, com.finrecon.core.model.Direction.OUTFLOW);
        Row row = s.createRow(r);
        row.createCell(0).setCellValue(name);
        row.createCell(1).setCellValue(list.size());
        money(row, 2, in, money);
        money(row, 3, out, money);
        money(row, 4, in.subtract(out), money);
        return r + 1;
    }

    private static void txnSheet(XSSFWorkbook wb, String name, List<FinTransaction> list, CellStyle bold, CellStyle money) {
        Sheet s = wb.createSheet(uniqueSheetName(wb, name));
        String[] cols = {"ID", "Date", "Direction", "Amount", "Currency", "Counterparty", "Description", "Reference", "Invoice", "Status", "Category"};
        Row h = s.createRow(0);
        for (int i = 0; i < cols.length; i++) {
            h.createCell(i).setCellValue(cols[i]);
            h.getCell(i).setCellStyle(bold);
        }
        int r = 1;
        for (FinTransaction t : list) {
            Row row = s.createRow(r++);
            row.createCell(0).setCellValue(t.getId());
            row.createCell(1).setCellValue(t.getTxnDate().toString());
            row.createCell(2).setCellValue(t.getDirection().name());
            money(row, 3, t.getAmount(), money);
            row.createCell(4).setCellValue(t.getCurrency());
            row.createCell(5).setCellValue(nz(t.getNormCounterparty()));
            row.createCell(6).setCellValue(nz(t.getDescription()));
            row.createCell(7).setCellValue(nz(t.getReference()));
            row.createCell(8).setCellValue(nz(t.getInvoiceNumber()));
            row.createCell(9).setCellValue(t.getStatus().name());
            row.createCell(10).setCellValue(nz(t.getCategory()));
        }
        s.createFreezePane(0, 1);
        for (int i = 0; i < cols.length; i++) {
            s.setColumnWidth(i, i == 6 ? 14000 : 4500);
        }
    }

    private static void exceptionSheet(XSSFWorkbook wb, List<ReconException> list, CellStyle bold, CellStyle money) {
        Sheet s = wb.createSheet("Open exceptions");
        String[] cols = {"ID", "Type", "Severity", "Status", "Amount", "Transaction", "Details"};
        Row h = s.createRow(0);
        for (int i = 0; i < cols.length; i++) {
            h.createCell(i).setCellValue(cols[i]);
            h.getCell(i).setCellStyle(bold);
        }
        int r = 1;
        for (ReconException e : list) {
            Row row = s.createRow(r++);
            row.createCell(0).setCellValue(e.getId());
            row.createCell(1).setCellValue(e.getType().name());
            row.createCell(2).setCellValue(e.getSeverity().name());
            row.createCell(3).setCellValue(e.getStatus().name());
            if (e.getAmount() != null) {
                money(row, 4, e.getAmount(), money);
            }
            row.createCell(5).setCellValue(e.getTransactionId() == null ? "" : String.valueOf(e.getTransactionId()));
            row.createCell(6).setCellValue(nz(e.getDetails()));
        }
        s.setColumnWidth(6, 20000);
    }

    private static void money(Row row, int col, BigDecimal v, CellStyle style) {
        row.createCell(col).setCellValue(v.doubleValue());
        row.getCell(col).setCellStyle(style);
    }

    private static String uniqueSheetName(XSSFWorkbook wb, String name) {
        String n = name.length() > 31 ? name.substring(0, 31) : name;
        int i = 2;
        while (wb.getSheet(n) != null) {
            String suffix = " " + i++;
            n = (name.length() > 31 - suffix.length() ? name.substring(0, 31 - suffix.length()) : name) + suffix;
        }
        return n;
    }

    private static String safeSheet(String s) {
        return s.replaceAll("[\\\\/?*\\[\\]:]", " ");
    }

    private static void appendCsv(StringBuilder sb, String section, List<FinTransaction> list, Map<Long, String> sourceName) {
        for (FinTransaction t : list) {
            sb.append(section).append(',')
                    .append(csvCell(sourceName.getOrDefault(t.getSourceId(), ""))).append(',')
                    .append(t.getId()).append(',')
                    .append(t.getTxnDate()).append(',')
                    .append(t.getDirection()).append(',')
                    .append(t.getAmount().toPlainString()).append(',')
                    .append(t.getCurrency()).append(',')
                    .append(csvCell(t.getNormCounterparty())).append(',')
                    .append(csvCell(t.getDescription())).append(',')
                    .append(csvCell(t.getReference())).append(',')
                    .append(t.getStatus()).append('\n');
        }
    }

    /** Quotes cells and neutralises spreadsheet formula injection (=, +, -, @ prefixes). */
    static String csvCell(String v) {
        if (v == null) {
            return "";
        }
        String s = v;
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static BigDecimal sum(List<FinTransaction> list, com.finrecon.core.model.Direction d) {
        return list.stream().filter(t -> t.getDirection() == d).map(FinTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
