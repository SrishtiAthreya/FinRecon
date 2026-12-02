import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api, type Run, type Source } from '../api'
import { Badge, Card, Empty, ErrorBox, Loading, PageHeader, useLoad } from '../components/ui'
import { money, num, period } from '../format'

interface PeriodSummary {
  period: string
  sources: { source: Source; count: number; inflow: number; outflow: number; unreconciled: number; inReview: number; suspectedDuplicates: number }[]
  runs: Run[]
}

export default function Reports() {
  const periods = useLoad(() => api.get<{ periodKey: string; status: string }[]>('/api/periods'))
  const [p, setP] = useState('')
  const chosen = p || periods.data?.[0]?.periodKey || ''
  const summary = useLoad<PeriodSummary | null>(() => chosen ? api.get<PeriodSummary>(`/api/reports/periods/${chosen}`) : Promise.resolve(null), [chosen])
  const sources = useLoad(() => api.get<Source[]>('/api/sources'))
  const name = (id: number) => sources.data?.find((s) => s.id === id)?.name ?? `#${id}`

  return (
    <>
      <PageHeader title="Reports" subtitle="Tally / not-tally status per month, with downloadable reconciliation statements."
                  actions={<label className="field">Month<select value={chosen} onChange={(e) => setP(e.target.value)}>
                    {periods.data?.map((x) => <option key={x.periodKey} value={x.periodKey}>{period(x.periodKey)}{x.status === 'CLOSED' ? ' (closed)' : ''}</option>)}</select></label>} />
      <ErrorBox error={summary.error} />
      {!chosen ? <Card><Empty>Import data to see reports.</Empty></Card> : summary.loading && !summary.data ? <Loading /> : summary.data && (
        <>
          <Card title={`Tally status · ${period(chosen)}`}>
            {summary.data.runs.length === 0 ? <Empty>This month hasn&apos;t been reconciled yet. <Link to="/reconcile">Run reconciliation</Link></Empty> : (
              <table>
                <thead><tr><th>Sources</th><th>Status</th><th className="r">Auto</th><th className="r">Reviewed/pending</th><th className="r">Unmatched at run</th><th>Statement</th></tr></thead>
                <tbody>{summary.data.runs.map((r) => (
                  <tr key={r.id}>
                    <td><Link to={`/reconcile/${r.id}`}>{name(r.sourceAId)} ⇄ {name(r.sourceBId)}</Link></td>
                    <td><Badge value={r.tallyStatus} /></td>
                    <td className="r">{r.autoMatched}</td><td className="r">{r.suggested}</td><td className="r">{r.unmatchedA + r.unmatchedB}</td>
                    <td className="actions">
                      <button className="btn small" onClick={() => api.download(`/api/reports/runs/${r.id}/export?format=xlsx`, 'report.xlsx')}>Excel</button>
                      <button className="btn small" onClick={() => api.download(`/api/reports/runs/${r.id}/export?format=csv`, 'report.csv')}>CSV</button>
                    </td>
                  </tr>))}</tbody>
              </table>
            )}
          </Card>
          <div style={{ marginTop: 16 }}>
            <Card title="Totals by source">
              <table>
                <thead><tr><th>Source</th><th className="r">Rows</th><th className="r">Money in</th><th className="r">Money out</th><th className="r">Net</th><th className="r">Unreconciled</th><th className="r">In review</th><th className="r">Suspected duplicates</th></tr></thead>
                <tbody>{summary.data.sources.map((s) => (
                  <tr key={s.source.id}><td>{s.source.name}</td><td className="r">{num(s.count)}</td><td className="r">{money(s.inflow)}</td>
                    <td className="r">{money(s.outflow)}</td><td className="r">{money(s.inflow - s.outflow)}</td><td className="r">{num(s.unreconciled)}</td>
                    <td className="r">{num(s.inReview)}</td><td className="r">{num(s.suspectedDuplicates)}</td></tr>))}</tbody>
              </table>
            </Card>
          </div>
        </>
      )}
    </>
  )
}
