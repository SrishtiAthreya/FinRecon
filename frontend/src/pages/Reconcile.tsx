import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api, type Page, type Run, type Source } from '../api'
import { useAuth } from '../auth'
import { Badge, Card, Empty, ErrorBox, Loading, PageHeader, Pager, useAction, useLoad } from '../components/ui'
import { dateTime, period } from '../format'

export default function Reconcile() {
  const { can } = useAuth()
  const nav = useNavigate()
  const [page, setPage] = useState(0)
  const sources = useLoad(() => api.get<Source[]>('/api/sources'))
  const periods = useLoad(() => api.get<{ periodKey: string }[]>('/api/periods'))
  const runs = useLoad(() => api.get<Page<Run>>(`/api/recon/runs?page=${page}&size=20`), [page])
  const [form, setForm] = useState({ periodKey: '', sourceAId: '', sourceBId: '' })
  const act = useAction()
  const name = (id: number) => sources.data?.find((s) => s.id === id)?.name ?? `#${id}`

  useEffect(() => {
    if (!sources.data || !periods.data || form.sourceAId) return
    const bank = sources.data.find((s) => s.sourceType === 'BANK')
    const books = sources.data.find((s) => s.sourceType === 'LEDGER')
    // periods exist only for months with imported data (newest first)
    setForm({ periodKey: periods.data[0]?.periodKey ?? '',
      sourceAId: bank ? String(bank.id) : '', sourceBId: books ? String(books.id) : '' })
  }, [sources.data, periods.data, form.sourceAId])

  const start = () => act.run(async () => {
    // A fresh key per click: a network retry of the same click can't create two runs.
    const key = `${form.periodKey}-${form.sourceAId}-${form.sourceBId}-${Date.now()}`
    const run = await api.post<Run>('/api/recon/runs', {
      periodKey: form.periodKey, sourceAId: Number(form.sourceAId), sourceBId: Number(form.sourceBId),
    }, { 'Idempotency-Key': key })
    nav(`/reconcile/${run.id}`)
  })

  return (
    <>
      <PageHeader title="Reconciliation runs" subtitle="Match two sources for a month. Re-running keeps every human decision and replaces only machine suggestions." />
      {can('write') && (
        <Card title="New run">
          <div className="filters">
            <label className="field">Month<select value={form.periodKey} onChange={(e) => setForm({ ...form, periodKey: e.target.value })}>
              <option value="">Choose…</option>{periods.data?.map((p) => <option key={p.periodKey} value={p.periodKey}>{period(p.periodKey)}</option>)}</select></label>
            <label className="field">Source A (e.g. bank)<select value={form.sourceAId} onChange={(e) => setForm({ ...form, sourceAId: e.target.value })}>
              <option value="">Choose…</option>{sources.data?.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
            <span style={{ paddingBottom: 8 }}>⇄</span>
            <label className="field">Source B (e.g. books)<select value={form.sourceBId} onChange={(e) => setForm({ ...form, sourceBId: e.target.value })}>
              <option value="">Choose…</option>{sources.data?.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
            <button className="btn primary" disabled={act.busy || !form.periodKey || !form.sourceAId || !form.sourceBId || form.sourceAId === form.sourceBId} onClick={start}>
              {act.busy ? 'Matching…' : 'Run reconciliation'}
            </button>
          </div>
          <ErrorBox error={act.error} />
        </Card>
      )}
      <div style={{ marginTop: 16 }}>
        <Card title="History">
          {runs.loading && !runs.data ? <Loading /> : runs.data?.content.length === 0 ? <Empty>No runs yet.</Empty> : (
            <div className="table-wrap">
              <table>
                <thead><tr><th>Run</th><th>Month</th><th>Sources</th><th>Run status</th><th>Tally</th><th className="r">Auto</th><th className="r">To review</th><th className="r">Unmatched</th><th>Started</th></tr></thead>
                <tbody>{runs.data?.content.map((r) => (
                  <tr key={r.id}>
                    <td><Link to={`/reconcile/${r.id}`}>#{r.id}</Link></td><td>{period(r.periodKey)}</td>
                    <td>{name(r.sourceAId)} ⇄ {name(r.sourceBId)}</td><td><Badge value={r.status} /></td>
                    <td>{r.status === 'COMPLETED' ? <Badge value={r.tallyStatus} /> : <span className="muted">—</span>}</td>
                    <td className="r">{r.autoMatched}</td><td className="r">{r.suggested}</td><td className="r">{r.unmatchedA + r.unmatchedB}</td>
                    <td className="small">{dateTime(r.startedAt)}</td>
                  </tr>))}</tbody>
              </table>
            </div>
          )}
          {runs.data && <Pager page={page} totalPages={runs.data.page.totalPages} onPage={setPage} />}
        </Card>
      </div>
    </>
  )
}
