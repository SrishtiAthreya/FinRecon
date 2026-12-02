package com.finrecon.service;

import com.finrecon.domain.TxnSource;
import com.finrecon.web.ApiException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dashboard analytics, computed in SQL on exact DECIMAL values.
 *
 * <p>Reliability rules: spend figures use only "analytics primary" sources (cash sources by default), so the same
 * payment seen in the bank and in the ledger is not counted twice; EXCLUDED rows and suspected duplicates are kept
 * out of totals (suspects are shown separately as "pending review"); every figure comes with the row count
 * behind it.
 */
@Service
public class DashboardService {

    private static final String COUNTED = "t.status not in ('EXCLUDED','DUPLICATE_SUSPECT')";

    private final NamedParameterJdbcTemplate jdbc;
    private final SourceService sources;

    public DashboardService(NamedParameterJdbcTemplate jdbc, SourceService sources) {
        this.jdbc = jdbc;
        this.sources = sources;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(Long orgId, String fromPeriod, String toPeriod, List<Long> sourceIds) {
        YearMonth to = toPeriod == null ? latestPeriod(orgId) : YearMonth.parse(toPeriod);
        YearMonth from = fromPeriod == null ? to.minusMonths(5) : YearMonth.parse(fromPeriod);
        if (from.isAfter(to)) {
            throw ApiException.badRequest("'from' must not be after 'to'");
        }
        List<TxnSource> all = sources.list(orgId);
        List<Long> basis = sourceIds != null && !sourceIds.isEmpty() ? sourceIds
                : all.stream().filter(TxnSource::isAnalyticsPrimary).map(TxnSource::getId).toList();
        if (basis.isEmpty()) {
            basis = all.stream().map(TxnSource::getId).toList();
        }
        final List<Long> basisIds = basis;
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("org", orgId)
                .addValue("from", from.atDay(1))
                .addValue("to", to.atEndOfMonth())
                .addValue("src", basisIds.isEmpty() ? List.of(-1L) : basisIds);
        String base = " from transactions t where t.org_id = :org and t.source_id in (:src) and t.txn_date between :from and :to ";

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from.toString());
        out.put("to", to.toString());
        out.put("basisSources", all.stream().filter(s -> basisIds.contains(s.getId()))
                .map(s -> Map.of("id", s.getId(), "name", s.getName(), "type", s.getSourceType().name())).toList());
        out.put("generatedAt", Instant.now());

        // ---- KPIs (current window vs. previous window of equal length)
        Map<String, Object> kpi = kpis(base + "and " + COUNTED, p);
        long months = from.until(to, java.time.temporal.ChronoUnit.MONTHS) + 1;
        MapSqlParameterSource prev = new MapSqlParameterSource(p.getValues())
                .addValue("from", from.minusMonths(months).atDay(1))
                .addValue("to", from.minusMonths(1).atEndOfMonth());
        Map<String, Object> prevKpi = kpis(base + "and " + COUNTED, prev);
        kpi.put("outflowChangePct", changePct((BigDecimal) prevKpi.get("outflow"), (BigDecimal) kpi.get("outflow")));
        kpi.put("inflowChangePct", changePct((BigDecimal) prevKpi.get("inflow"), (BigDecimal) kpi.get("inflow")));
        Map<String, Object> pending = jdbc.queryForMap("select count(*) as cnt, coalesce(sum(t.amount),0) as amt" + base
                + "and t.status = 'DUPLICATE_SUSPECT'", p);
        kpi.put("pendingDuplicateCount", ((Number) pending.get("cnt")).longValue());
        kpi.put("pendingDuplicateAmount", money(pending.get("amt")));
        out.put("kpis", kpi);

        // ---- monthly series, gap-filled so charts never skip a month
        Map<String, Map<String, Object>> monthly = new LinkedHashMap<>();
        for (YearMonth m = from; !m.isAfter(to); m = m.plusMonths(1)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("period", m.toString());
            row.put("inflow", BigDecimal.ZERO);
            row.put("outflow", BigDecimal.ZERO);
            row.put("count", 0L);
            monthly.put(m.toString(), row);
        }
        jdbc.query("select t.period_key, "
                + "coalesce(sum(case when t.direction = 'INFLOW' then t.amount else 0 end),0) as inflow, "
                + "coalesce(sum(case when t.direction = 'OUTFLOW' then t.amount else 0 end),0) as outflow, count(*) as cnt"
                + base + "and " + COUNTED + " group by t.period_key", p, rs -> {
            Map<String, Object> row = monthly.get(rs.getString("period_key"));
            if (row != null) {
                row.put("inflow", money(rs.getBigDecimal("inflow")));
                row.put("outflow", money(rs.getBigDecimal("outflow")));
                row.put("count", rs.getLong("cnt"));
            }
        });
        out.put("monthly", new ArrayList<>(monthly.values()));

        // ---- spend by category (outflows)
        List<Map<String, Object>> cats = jdbc.query("select coalesce(t.category,'Uncategorised') as category, "
                + "sum(t.amount) as total, count(*) as cnt" + base + "and " + COUNTED + " and t.direction = 'OUTFLOW' "
                + "group by coalesce(t.category,'Uncategorised') order by total desc", p, (rs, i) -> row(
                "category", rs.getString("category"), "total", money(rs.getBigDecimal("total")), "count", rs.getLong("cnt")));
        out.put("byCategory", topN(cats, 8, "category"));

        // ---- top counterparties (outflows)
        out.put("topCounterparties", jdbc.query("select coalesce(t.norm_counterparty,'(unknown)') as name, sum(t.amount) as total, "
                + "count(*) as cnt" + base + "and " + COUNTED + " and t.direction = 'OUTFLOW' "
                + "group by coalesce(t.norm_counterparty,'(unknown)') order by total desc limit 10", p, (rs, i) -> row(
                "name", rs.getString("name"), "total", money(rs.getBigDecimal("total")), "count", rs.getLong("cnt"))));

        // ---- largest outflows (drill-down)
        out.put("largestOutflows", jdbc.query("select t.id, t.txn_date, t.amount, t.currency, t.norm_counterparty, t.description, t.category"
                + base + "and " + COUNTED + " and t.direction = 'OUTFLOW' order by t.amount desc limit 5", p, (rs, i) -> row(
                "id", rs.getLong("id"), "date", rs.getDate("txn_date").toLocalDate(), "amount", money(rs.getBigDecimal("amount")),
                "currency", rs.getString("currency"), "counterparty", rs.getString("norm_counterparty"),
                "description", rs.getString("description"), "category", rs.getString("category"))));

        // ---- every source (not only the basis), for context
        MapSqlParameterSource ps = new MapSqlParameterSource().addValue("org", orgId)
                .addValue("from", from.atDay(1)).addValue("to", to.atEndOfMonth());
        out.put("bySource", jdbc.query("select s.id, s.name, s.source_type, s.analytics_primary, count(t.id) as cnt, "
                + "coalesce(sum(case when t.direction = 'INFLOW' then t.amount else 0 end),0) as inflow, "
                + "coalesce(sum(case when t.direction = 'OUTFLOW' then t.amount else 0 end),0) as outflow, "
                + "coalesce(sum(case when t.status = 'UNRECONCILED' then 1 else 0 end),0) as unreconciled "
                + "from sources s left join transactions t on t.source_id = s.id and t.txn_date between :from and :to "
                + "and t.status not in ('EXCLUDED') where s.org_id = :org group by s.id, s.name, s.source_type, s.analytics_primary "
                + "order by s.name", ps, (rs, i) -> row("id", rs.getLong("id"), "name", rs.getString("name"),
                "type", rs.getString("source_type"), "analyticsPrimary", rs.getBoolean("analytics_primary"),
                "count", rs.getLong("cnt"), "inflow", money(rs.getBigDecimal("inflow")),
                "outflow", money(rs.getBigDecimal("outflow")), "unreconciled", rs.getLong("unreconciled"))));

        // ---- reconciliation status per month (latest completed run per pair)
        MapSqlParameterSource pr = new MapSqlParameterSource().addValue("org", orgId)
                .addValue("fromP", from.toString()).addValue("toP", to.toString());
        out.put("reconciliation", jdbc.query("select r.id, r.period_key, r.tally_status, r.count_a, r.count_b, r.auto_matched, "
                + "r.suggested, r.unmatched_a, r.unmatched_b, sa.name as a_name, sb.name as b_name "
                + "from recon_runs r join sources sa on sa.id = r.source_a_id join sources sb on sb.id = r.source_b_id "
                + "where r.org_id = :org and r.status = 'COMPLETED' and r.period_key between :fromP and :toP "
                + "order by r.period_key, r.id", pr, (rs, i) -> {
            int total = rs.getInt("count_a") + rs.getInt("count_b");
            int unmatched = rs.getInt("unmatched_a") + rs.getInt("unmatched_b");
            return row("runId", rs.getLong("id"), "period", rs.getString("period_key"),
                    "pair", rs.getString("a_name") + " ↔ " + rs.getString("b_name"),
                    "tallyStatus", rs.getString("tally_status"),
                    "matchRatePct", total == 0 ? 100.0 : Math.round(1000.0 * (total - unmatched) / total) / 10.0,
                    "suggested", rs.getInt("suggested"), "unmatched", unmatched);
        }));

        // ---- open exceptions by type and age
        MapSqlParameterSource pe = new MapSqlParameterSource().addValue("org", orgId)
                .addValue("d7", java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(7))
                .addValue("d30", java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(30));
        out.put("exceptionsByType", jdbc.query("select e.exception_type, e.severity, count(*) as cnt, coalesce(sum(e.amount),0) as amt "
                + "from recon_exceptions e where e.org_id = :org and e.status in ('OPEN','IN_PROGRESS') "
                + "group by e.exception_type, e.severity order by cnt desc", pe, (rs, i) -> row(
                "type", rs.getString("exception_type"), "severity", rs.getString("severity"), "count", rs.getLong("cnt"),
                "amount", money(rs.getBigDecimal("amt")))));
        out.put("exceptionAging", jdbc.queryForMap("select "
                + "coalesce(sum(case when e.created_at >= :d7 then 1 else 0 end),0) as under7, "
                + "coalesce(sum(case when e.created_at < :d7 and e.created_at >= :d30 then 1 else 0 end),0) as d7to30, "
                + "coalesce(sum(case when e.created_at < :d30 then 1 else 0 end),0) as over30 "
                + "from recon_exceptions e where e.org_id = :org and e.status in ('OPEN','IN_PROGRESS')", pe));

        // ---- data quality
        Map<String, Object> dq = jdbc.queryForMap("select count(*) as batches, coalesce(sum(b.total_rows),0) as total_rows, "
                + "coalesce(sum(b.imported_rows),0) as imported, coalesce(sum(b.duplicate_rows),0) as duplicates, "
                + "coalesce(sum(b.error_rows),0) as rejected, coalesce(sum(b.suspect_rows),0) as suspects "
                + "from ingestion_batches b where b.org_id = :org and b.status = 'COMPLETED'", new MapSqlParameterSource("org", orgId));
        Map<String, Object> cat = jdbc.queryForMap("select count(*) as total, "
                + "coalesce(sum(case when t.category is null then 1 else 0 end),0) as uncategorised, "
                + "coalesce(sum(case when t.category_source in ('LEARNED','RULE') then 1 else 0 end),0) as auto_categorised"
                + base + "and " + COUNTED, p);
        Map<String, Object> quality = new LinkedHashMap<>(dq);
        quality.putAll(cat);
        out.put("dataQuality", quality);
        return out;
    }

    private Map<String, Object> kpis(String base, MapSqlParameterSource p) {
        Map<String, Object> r = jdbc.queryForMap("select "
                + "coalesce(sum(case when t.direction = 'INFLOW' then t.amount else 0 end),0) as inflow, "
                + "coalesce(sum(case when t.direction = 'OUTFLOW' then t.amount else 0 end),0) as outflow, "
                + "count(*) as cnt, "
                + "coalesce(max(case when t.direction = 'OUTFLOW' then t.amount end),0) as largest, "
                + "coalesce(sum(case when t.direction = 'OUTFLOW' then 1 else 0 end),0) as outflow_count" + base, p);
        BigDecimal inflow = money(r.get("inflow"));
        BigDecimal outflow = money(r.get("outflow"));
        long outCount = ((Number) r.get("outflow_count")).longValue();
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("inflow", inflow);
        k.put("outflow", outflow);
        k.put("net", inflow.subtract(outflow));
        k.put("transactionCount", ((Number) r.get("cnt")).longValue());
        k.put("outflowCount", outCount);
        k.put("averageOutflow", outCount == 0 ? BigDecimal.ZERO : outflow.divide(BigDecimal.valueOf(outCount), 2, RoundingMode.HALF_UP));
        k.put("largestOutflow", money(r.get("largest")));
        return k;
    }

    private YearMonth latestPeriod(Long orgId) {
        List<String> p = jdbc.queryForList("select max(period_key) from transactions where org_id = :org",
                new MapSqlParameterSource("org", orgId), String.class);
        return p.isEmpty() || p.get(0) == null ? YearMonth.from(LocalDate.now()) : YearMonth.parse(p.get(0));
    }

    private static Double changePct(BigDecimal before, BigDecimal now) {
        if (before == null || before.signum() == 0) {
            return null;
        }
        return now.subtract(before).multiply(BigDecimal.valueOf(100)).divide(before, 1, RoundingMode.HALF_UP).doubleValue();
    }

    private static List<Map<String, Object>> topN(List<Map<String, Object>> rows, int n, String labelKey) {
        if (rows.size() <= n) {
            return rows;
        }
        List<Map<String, Object>> out = new ArrayList<>(rows.subList(0, n));
        BigDecimal rest = BigDecimal.ZERO;
        long count = 0;
        for (Map<String, Object> r : rows.subList(n, rows.size())) {
            rest = rest.add((BigDecimal) r.get("total"));
            count += (Long) r.get("count");
        }
        out.add(row(labelKey, "Other", "total", rest, "count", count));
        return out;
    }

    private static BigDecimal money(Object v) {
        if (v == null) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal b = v instanceof BigDecimal bd ? bd : new BigDecimal(v.toString());
        return b.setScale(2, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
