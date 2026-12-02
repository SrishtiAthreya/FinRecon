import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis, type TooltipProps } from 'recharts'
import { api, qs, type Source } from '../api'
import { Badge, Card, Empty, ErrorBox, Loading, PageHeader, Stat, useLoad } from '../components/ui'
import { date, money, num, period, title } from '../format'

interface Dash {
  from: string; to: string; generatedAt: string
  basisSources: { id: number; name: string; type: string }[]
  kpis: { inflow: number; outflow: number; net: number; transactionCount: number; outflowCount: number; averageOutflow: number
    largestOutflow: number; outflowChangePct: number | null; inflowChangePct: number | null; pendingDuplicateCount: number; pendingDuplicateAmount: number }
  monthly: { period: string; inflow: number; outflow: number; count: number }[]
  byCategory: { category: string; total: number; count: number }[]
  topCounterparties: { name: string; total: number; count: number }[]
  largestOutflows: { id: number; date: string; amount: number; currency: string; counterparty: string; description: string; category: string }[]
  bySource: { id: number; name: string; type: string; analyticsPrimary: boolean; count: number; inflow: number; outflow: number; unreconciled: number }[]
  reconciliation: { runId: number; period: string; pair: string; tallyStatus: string; matchRatePct: number; suggested: number; unmatched: number }[]
  exceptionsByType: { type: string; severity: string; count: number; amount: number }[]
  exceptionAging: { under7: number; d7to30: number; over30: number }
  dataQuality: { batches: number; total_rows: number; imported: number; duplicates: number; rejected: number; suspects: number; total: number; uncategorised: number; auto_categorised: number }
}

const TYPE_LABEL: Record<string, string> = {
  MISSING_IN_A: 'Missing in source A', MISSING_IN_B: 'Missing in source B', MATCH_REVIEW: 'Match to review',
  AMOUNT_MISMATCH: 'Amount mismatch', POSSIBLE_DUPLICATE: 'Possible duplicate', AMOUNT_VARIANCE: 'Amount variance',
}

const axisTick = { fill: '#52514e', fontSize: 12 }

function MoneyTip({ active, payload, label }: TooltipProps<number, string>) {
  if (!active || !payload?.length) return null
  return (
    <div className="chart-tip">
      <strong>{label}</strong>
      {payload.map((p) => (
        <div className="row" key={String(p.dataKey)}>
          <span><i style={{ display: 'inline-block', width: 8, height: 8, borderRadius: 2, background: p.color, marginRight: 6 }} />{p.name}</span>
          <span className="num">{money(p.value as number)}</span>
        </div>
      ))}
    </div>
  )
}

function change(pct: number | null, goodWhenUp: boolean) {
  if (pct === null) return 'no earlier data to compare'
  const up = pct >= 0
  const arrow = up ? '▲' : '▼'
  const good = up === goodWhenUp
  return <span style={{ color: good ? '#0b6b0b' : '#a12a2a' }}>{arrow} {Math.abs(pct)}% vs previous period</span>
}

export default function Dashboard() {
  const [range, setRange] = useState({ from: '', to: '' })
  const [basis, setBasis] = useState<number | ''>('')
  const [showTable, setShowTable] = useState(false)
  const sources = useLoad(() => api.get<Source[]>('/api/sources'))
  const { data, error, loading } = useLoad(
    () => api.get<Dash>('/api/dashboard' + qs({ from: range.from, to: range.to, sourceIds: basis })),
    [range.from, range.to, basis],
  )

  return (
    <>
      <PageHeader
        title="Dashboard"
        subtitle={data ? <>Cash movement {period(data.from)} – {period(data.to)} · counted from {data.basisSources.map((s) => s.name).join(', ') || 'no sources'}</> : 'Where the money went, and whether the books agree'}
        actions={
          <div className="filters" style={{ margin: 0 }}>
            <label className="field">From<input type="month" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} /></label>
            <label className="field">To<input type="month" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} /></label>
            <label className="field">Count spend from
              <select value={basis} onChange={(e) => setBasis(e.target.value ? Number(e.target.value) : '')}>
                <option value="">Cash sources (default)</option>
                {sources.data?.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
              </select>
            </label>
          </div>
        }
      />
      <ErrorBox error={error} />
      {loading && !data && <Loading />}
      {data && data.kpis.transactionCount === 0 && (
        <Card><Empty>No transactions in this range yet. <Link to="/imports">Import a bank statement</Link> to get started.</Empty></Card>
      )}
      {data && data.kpis.transactionCount > 0 && (
        <>
          <div className="grid cols-4">
            <Stat label="Money out" value={money(data.kpis.outflow)} hint={change(data.kpis.outflowChangePct, false)} />
            <Stat label="Money in" value={money(data.kpis.inflow)} hint={change(data.kpis.inflowChangePct, true)} />
            <Stat label="Net cash flow" value={money(data.kpis.net)} tone={data.kpis.net >= 0 ? 'good' : 'bad'}
                  hint={`${num(data.kpis.transactionCount)} transactions`} />
            <Stat label="Average payment" value={money(data.kpis.averageOutflow)} hint={`largest ${money(data.kpis.largestOutflow)}`} />
          </div>
          {data.kpis.pendingDuplicateCount > 0 && (
            <div className="alert warn" style={{ marginTop: 12 }}>
              ! {data.kpis.pendingDuplicateCount} suspected duplicate(s) worth {money(data.kpis.pendingDuplicateAmount)} are <strong>not</strong> counted above until reviewed.{' '}
              <Link to="/exceptions?type=POSSIBLE_DUPLICATE">Review them</Link>
            </div>
          )}

          <div className="grid cols-3" style={{ marginTop: 16 }}>
            <Card className="span-2" title="Money in and out by month"
                  extra={<div className="actions"><div className="legend"><span><i style={{ background: 'var(--series-1)' }} />Money in</span><span><i style={{ background: 'var(--series-2)' }} />Money out</span></div>
                    <button className="btn small ghost" onClick={() => setShowTable(!showTable)}>{showTable ? 'Chart' : 'Table'}</button></div>}>
              {showTable ? (
                <table>
                  <thead><tr><th>Month</th><th className="r">Money in</th><th className="r">Money out</th><th className="r">Net</th><th className="r">Rows</th></tr></thead>
                  <tbody>{data.monthly.map((m) => (
                    <tr key={m.period}><td>{period(m.period)}</td><td className="r">{money(m.inflow)}</td><td className="r">{money(m.outflow)}</td>
                      <td className="r">{money(m.inflow - m.outflow)}</td><td className="r">{m.count}</td></tr>))}</tbody>
                </table>
              ) : (
                <ResponsiveContainer width="100%" height={260}>
                  <BarChart data={data.monthly.map((m) => ({ ...m, label: period(m.period) }))} barGap={2} margin={{ left: 8, right: 8, top: 8 }}>
                    <CartesianGrid vertical={false} stroke="#ecebe6" />
                    <XAxis dataKey="label" tick={axisTick} axisLine={{ stroke: '#d6d5cf' }} tickLine={false} />
                    <YAxis tick={axisTick} axisLine={false} tickLine={false} width={64} tickFormatter={(v) => money(v, 'INR', true)} />
                    <Tooltip content={<MoneyTip />} cursor={{ fill: '#00000008' }} />
                    <Bar dataKey="inflow" name="Money in" fill="var(--series-1)" radius={[4, 4, 0, 0]} maxBarSize={28} />
                    <Bar dataKey="outflow" name="Money out" fill="var(--series-2)" radius={[4, 4, 0, 0]} maxBarSize={28} />
                  </BarChart>
                </ResponsiveContainer>
              )}
            </Card>
            <Card title="Spend by category">
              {data.byCategory.length === 0 ? <Empty>No spend</Empty> : (
                <ResponsiveContainer width="100%" height={260}>
                  <BarChart data={data.byCategory} layout="vertical" margin={{ left: 8, right: 16 }}>
                    <XAxis type="number" hide />
                    <YAxis type="category" dataKey="category" tick={axisTick} width={120} axisLine={false} tickLine={false} />
                    <Tooltip content={<MoneyTip />} cursor={{ fill: '#00000008' }} />
                    <Bar dataKey="total" name="Spend" fill="var(--series-1)" radius={[0, 4, 4, 0]} maxBarSize={16} />
                  </BarChart>
                </ResponsiveContainer>
              )}
              <p className="small muted">
                {num(data.dataQuality.auto_categorised)} auto-categorised · {num(data.dataQuality.uncategorised)} uncategorised{' '}
                {data.dataQuality.uncategorised > 0 && <Link to="/transactions?uncategorized=true">categorise</Link>}
              </p>
            </Card>
          </div>

          <div className="grid cols-3" style={{ marginTop: 16 }}>
            <Card title="Reconciliation status" extra={<Link to="/reconcile">All runs</Link>}>
              {data.reconciliation.length === 0 ? <Empty>No runs yet. <Link to="/reconcile">Reconcile a month</Link></Empty> : (
                <table>
                  <thead><tr><th>Month</th><th>Status</th><th className="r">Matched</th></tr></thead>
                  <tbody>{data.reconciliation.map((r) => (
                    <tr key={r.runId}>
                      <td><Link to={`/reconcile/${r.runId}`}>{period(r.period)}</Link><div className="small muted">{r.pair}</div></td>
                      <td><Badge value={r.tallyStatus} /></td>
                      <td className="r">{r.matchRatePct}%</td>
                    </tr>))}</tbody>
                </table>
              )}
            </Card>
            <Card title="Open exceptions" extra={<Link to="/exceptions">Work queue</Link>}>
              {data.exceptionsByType.length === 0 ? <Empty>✓ Nothing waiting for review</Empty> : (
                <>
                  <table>
                    <thead><tr><th>Type</th><th>Severity</th><th className="r">Count</th><th className="r">Amount</th></tr></thead>
                    <tbody>{data.exceptionsByType.map((e) => (
                      <tr key={e.type + e.severity}><td>{TYPE_LABEL[e.type] ?? title(e.type)}</td><td><Badge value={e.severity} /></td>
                        <td className="r">{e.count}</td><td className="r">{money(e.amount)}</td></tr>))}</tbody>
                  </table>
                  <p className="small muted">Age: {data.exceptionAging.under7} under 7 days · {data.exceptionAging.d7to30} 7–30 days · {data.exceptionAging.over30} older</p>
                </>
              )}
            </Card>
            <Card title="Data quality">
              <dl className="kv">
                <dt>Files imported</dt><dd className="num">{num(data.dataQuality.batches)}</dd>
                <dt>Rows read</dt><dd className="num">{num(data.dataQuality.total_rows)}</dd>
                <dt>Imported</dt><dd className="num">{num(data.dataQuality.imported)}</dd>
                <dt>Exact duplicates skipped</dt><dd className="num">{num(data.dataQuality.duplicates)}</dd>
                <dt>Suspected duplicates</dt><dd className="num">{num(data.dataQuality.suspects)}</dd>
                <dt>Rejected rows</dt><dd className="num">{num(data.dataQuality.rejected)}</dd>
              </dl>
            </Card>
          </div>

          <div className="grid cols-2" style={{ marginTop: 16 }}>
            <Card title="Top payees">
              <table>
                <thead><tr><th>Counterparty</th><th className="r">Payments</th><th className="r">Total</th></tr></thead>
                <tbody>{data.topCounterparties.map((c) => (
                  <tr key={c.name}><td><Link to={`/transactions?q=${encodeURIComponent(c.name)}`}>{c.name}</Link></td><td className="r">{c.count}</td><td className="r">{money(c.total)}</td></tr>))}</tbody>
              </table>
            </Card>
            <Card title="Largest payments">
              <table>
                <thead><tr><th>Date</th><th>Counterparty</th><th>Category</th><th className="r">Amount</th></tr></thead>
                <tbody>{data.largestOutflows.map((t) => (
                  <tr key={t.id}><td>{date(t.date)}</td><td>{t.counterparty ?? t.description}</td><td>{t.category ?? <span className="muted">—</span>}</td>
                    <td className="r">{money(t.amount, t.currency)}</td></tr>))}</tbody>
              </table>
            </Card>
          </div>

          <div style={{ marginTop: 16 }}><Card title="All sources in this range">
            <table>
              <thead><tr><th>Source</th><th>Type</th><th>Counted in spend</th><th className="r">Rows</th><th className="r">In</th><th className="r">Out</th><th className="r">Unreconciled</th></tr></thead>
              <tbody>{data.bySource.map((s) => (
                <tr key={s.id}><td><Link to={`/transactions?sourceId=${s.id}`}>{s.name}</Link></td><td>{title(s.type)}</td>
                  <td>{s.analyticsPrimary ? <Badge value="COMPLETED" label="Yes" /> : <span className="muted">No (avoids double counting)</span>}</td>
                  <td className="r">{num(s.count)}</td><td className="r">{money(s.inflow)}</td><td className="r">{money(s.outflow)}</td><td className="r">{num(s.unreconciled)}</td></tr>))}</tbody>
            </table>
            <p className="small muted">Figures are exact decimal sums computed by the database · generated {new Date(data.generatedAt).toLocaleString()}</p>
          </Card></div>
        </>
      )}
    </>
  )
}
