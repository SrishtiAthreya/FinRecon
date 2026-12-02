import { Fragment, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { api, qs, type Exc, type Match, type Page, type Source, type Txn } from '../api'
import { useAuth } from '../auth'
import { Amount, Badge, Card, Empty, ErrorBox, Loading, Modal, PageHeader, Pager, useAction, useLoad } from '../components/ui'
import { date, money, num, title } from '../format'

interface Detail { transaction: Txn; matches: { match: Match; counterparts: number[] }[]; exceptions: Exc[]; duplicateOf?: Txn }

function TxnModal({ id, onClose, onChanged }: { id: number; onClose: () => void; onChanged: () => void }) {
  const { can } = useAuth()
  const d = useLoad(() => api.get<Detail>(`/api/transactions/${id}`), [id])
  const cats = useLoad(() => api.get<string[]>('/api/transactions/categories'))
  const [category, setCategory] = useState('')
  const act = useAction()
  const t = d.data?.transaction
  const raw = t?.rawData ? (JSON.parse(t.rawData) as Record<string, string>) : {}

  const save = (fn: () => Promise<unknown>) => act.run(async () => { await fn(); await d.reload(); onChanged() })

  return (
    <Modal title={`Transaction #${id}`} onClose={onClose}>
      {!t ? <Loading /> : (
        <>
          <ErrorBox error={act.error} />
          <dl className="kv">
            <dt>Date</dt><dd>{date(t.txnDate)} <span className="muted">(period {t.periodKey})</span></dd>
            <dt>Amount</dt><dd><Amount value={t.amount} direction={t.direction} currency={t.currency} /></dd>
            <dt>Counterparty</dt><dd>{t.normCounterparty ?? '—'} {t.counterparty && t.counterparty !== t.normCounterparty && <span className="muted">(as written: {t.counterparty})</span>}</dd>
            <dt>Description</dt><dd>{t.description ?? '—'}</dd>
            <dt>Reference</dt><dd>{t.reference ?? '—'}{t.invoiceNumber && <> · invoice {t.invoiceNumber}</>}</dd>
            <dt>Status</dt><dd><Badge value={t.status} /></dd>
            <dt>Category</dt><dd>{t.category ?? '—'} {t.categorySource && <span className="muted small">({title(t.categorySource)}{t.categoryConfidence ? `, ${Math.round(t.categoryConfidence * 100)}%` : ''})</span>}</dd>
            <dt>Imported from</dt><dd><Link to={`/imports/${t.batchId}`}>batch #{t.batchId}</Link>, line {t.lineNo}</dd>
          </dl>
          {d.data?.duplicateOf && (
            <div className="alert warn" style={{ marginTop: 12 }}>
              Looks like a duplicate ({Math.round((t.duplicateScore ?? 0) * 100)}%) of #{d.data.duplicateOf.id}: {date(d.data.duplicateOf.txnDate)} · {money(d.data.duplicateOf.amount)} · {d.data.duplicateOf.description}
            </div>
          )}
          {can('write') && (
            <div className="filters" style={{ marginTop: 12 }}>
              <label className="field">Set category (FinRecon learns from this)
                <input list="cats" value={category} onChange={(e) => setCategory(e.target.value)} placeholder={t.category ?? 'e.g. Travel'} />
                <datalist id="cats">{cats.data?.map((c) => <option key={c} value={c} />)}</datalist>
              </label>
              <button className="btn primary" disabled={!category.trim() || act.busy}
                      onClick={() => save(() => api.patch(`/api/transactions/${id}/category`, { category: category.trim() }))}>Save category</button>
              {t.status === 'EXCLUDED'
                ? <button className="btn" onClick={() => save(() => api.post(`/api/transactions/${id}/restore`))}>Restore</button>
                : t.status === 'UNRECONCILED' && <button className="btn danger" onClick={() => save(() => api.post(`/api/transactions/${id}/exclude`, { note: 'Excluded from transactions view' }))}>Exclude</button>}
            </div>
          )}
          {d.data!.matches.length > 0 && (<><h3>Matches</h3>{d.data!.matches.map((m) => (
            <div key={m.match.id} className="small"><Badge value={m.match.status} /> {title(m.match.matchType)} · score {m.match.score} · with #{m.counterparts.join(', #')} · <Link to={`/reconcile/${m.match.runId}`}>run #{m.match.runId}</Link></div>))}</>)}
          {d.data!.exceptions.length > 0 && (<><h3>Exceptions</h3>{d.data!.exceptions.map((e) => (
            <div key={e.id} className="small"><Badge value={e.status} /> {title(e.type)} — {e.details}</div>))}</>)}
          <h3>Original row</h3>
          <dl className="kv mono">{Object.entries(raw).map(([k, v]) => <Fragment key={k}><dt>{k}</dt><dd>{v ?? ''}</dd></Fragment>)}</dl>
        </>
      )}
    </Modal>
  )
}

export default function Transactions() {
  const [params, setParams] = useSearchParams()
  const [page, setPage] = useState(0)
  const [open, setOpen] = useState<number | null>(null)
  const f = Object.fromEntries(params.entries())
  const sources = useLoad(() => api.get<Source[]>('/api/sources'))
  const list = useLoad(() => api.get<Page<Txn>>('/api/transactions' + qs({ ...f, page, size: 50 })), [params.toString(), page])
  const set = (k: string, v: string) => {
    const p = new URLSearchParams(params)
    if (v) p.set(k, v)
    else p.delete(k)
    setParams(p)
    setPage(0)
  }
  const srcName = (id: number) => sources.data?.find((s) => s.id === id)?.name ?? `#${id}`

  return (
    <>
      <PageHeader title="Transactions" subtitle="Every imported record in the standard format, with its original row kept for audit." />
      <Card>
        <div className="filters">
          <label className="field">Search<input placeholder="counterparty, narration, reference" defaultValue={f.q ?? ''} onKeyDown={(e) => e.key === 'Enter' && set('q', (e.target as HTMLInputElement).value)} /></label>
          <label className="field">Source<select value={f.sourceId ?? ''} onChange={(e) => set('sourceId', e.target.value)}>
            <option value="">All</option>{sources.data?.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
          <label className="field">Month<input type="month" value={f.period ?? ''} onChange={(e) => set('period', e.target.value)} /></label>
          <label className="field">Status<select value={f.status ?? ''} onChange={(e) => set('status', e.target.value)}>
            <option value="">All</option>{['UNRECONCILED', 'IN_REVIEW', 'MATCHED', 'DUPLICATE_SUSPECT', 'EXCLUDED'].map((s) => <option key={s} value={s}>{title(s)}</option>)}</select></label>
          <label className="field">Direction<select value={f.direction ?? ''} onChange={(e) => set('direction', e.target.value)}>
            <option value="">Both</option><option value="OUTFLOW">Money out</option><option value="INFLOW">Money in</option></select></label>
          <label className="checkbox"><input type="checkbox" checked={f.uncategorized === 'true'} onChange={(e) => set('uncategorized', e.target.checked ? 'true' : '')} /> Uncategorised only</label>
          {params.toString() && <button className="btn ghost" onClick={() => setParams(new URLSearchParams())}>Clear</button>}
        </div>
        <ErrorBox error={list.error} />
        {list.loading && !list.data ? <Loading /> : list.data?.content.length === 0 ? <Empty>No transactions match these filters.</Empty> : (
          <div className="table-wrap">
            <table>
              <thead><tr><th>Date</th><th>Source</th><th>Counterparty</th><th>Description</th><th>Category</th><th>Status</th><th className="r">Amount</th></tr></thead>
              <tbody>
                {list.data?.content.map((t) => (
                  <tr key={t.id} onClick={() => setOpen(t.id)} style={{ cursor: 'pointer' }}>
                    <td>{date(t.txnDate)}</td><td className="small">{srcName(t.sourceId)}</td>
                    <td>{t.normCounterparty ?? '—'}</td><td className="desc" title={t.description ?? ''}>{t.description}</td>
                    <td>{t.category ?? <span className="muted">—</span>}{t.categorySource === 'LEARNED' && <span className="small muted"> ✦</span>}</td>
                    <td><Badge value={t.status} /></td>
                    <td className="r"><Amount value={t.amount} direction={t.direction} currency={t.currency} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {list.data && (
          <div className="actions" style={{ justifyContent: 'space-between', marginTop: 8 }}>
            <span className="small muted">{num(list.data.page.totalElements)} transactions · ✦ = category learned from your past choices</span>
            <Pager page={page} totalPages={list.data.page.totalPages} onPage={setPage} />
          </div>
        )}
      </Card>
      {open !== null && <TxnModal id={open} onClose={() => setOpen(null)} onChanged={list.reload} />}
    </>
  )
}
