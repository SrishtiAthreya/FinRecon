import { useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { api, qs, type Exc, type Page, type User } from '../api'
import { useAuth } from '../auth'
import { Badge, Card, Empty, ErrorBox, Loading, Modal, PageHeader, Pager, useAction, useLoad } from '../components/ui'
import { dateTime, money, num, title } from '../format'

const RESOLUTIONS: Record<string, string[]> = {
  POSSIBLE_DUPLICATE: ['CONFIRMED_DUPLICATE', 'NOT_DUPLICATE'],
  MISSING_IN_A: ['TIMING_DIFFERENCE', 'WRITTEN_OFF', 'ACCEPTED_VARIANCE', 'CORRECTED_AT_SOURCE', 'OTHER'],
  MISSING_IN_B: ['TIMING_DIFFERENCE', 'WRITTEN_OFF', 'ACCEPTED_VARIANCE', 'CORRECTED_AT_SOURCE', 'OTHER'],
  AMOUNT_VARIANCE: ['ACCEPTED_VARIANCE', 'OTHER'],
}
const HELP: Record<string, string> = {
  TIMING_DIFFERENCE: 'Will appear in the other source next period (e.g. uncleared cheque). Counts as an explained reconciling item.',
  WRITTEN_OFF: 'Accepted and written off. Counts as explained.',
  ACCEPTED_VARIANCE: 'Difference accepted as-is. Counts as explained.',
  CORRECTED_AT_SOURCE: 'Will be fixed in the source data and re-imported. Stays unmatched until then.',
  OTHER: 'Explained with a note. Counts as explained.',
  CONFIRMED_DUPLICATE: 'Excludes the transaction from matching and analytics (kept for audit).',
  NOT_DUPLICATE: 'Keeps the transaction; it becomes eligible for matching.',
}
const TYPE_LABEL: Record<string, string> = {
  MISSING_IN_A: 'Missing in source A', MISSING_IN_B: 'Missing in source B', MATCH_REVIEW: 'Match to review',
  AMOUNT_MISMATCH: 'Amount mismatch', POSSIBLE_DUPLICATE: 'Possible duplicate', AMOUNT_VARIANCE: 'Amount variance',
}

export default function Exceptions() {
  const { can } = useAuth()
  const [params, setParams] = useSearchParams()
  const [page, setPage] = useState(0)
  const [resolving, setResolving] = useState<Exc | null>(null)
  const [resolution, setResolution] = useState('')
  const [note, setNote] = useState('')
  const f = Object.fromEntries(params.entries())
  const openOnly = f.status ? undefined : (f.openOnly ?? 'true')
  const list = useLoad(() => api.get<Page<Exc>>('/api/exceptions' + qs({ ...f, openOnly, page, size: 50 })), [params.toString(), page])
  const users = useLoad(() => api.get<User[]>('/api/users/assignable'))
  const act = useAction()
  const set = (k: string, v: string) => {
    const p = new URLSearchParams(params)
    if (v) p.set(k, v)
    else p.delete(k)
    setParams(p)
    setPage(0)
  }
  const assign = (e: Exc, userId: string) => act.run(async () => {
    await api.post(`/api/exceptions/${e.id}/assign`, { userId: userId ? Number(userId) : null })
    await list.reload()
  })
  const resolve = () => act.run(async () => {
    await api.post(`/api/exceptions/${resolving!.id}/resolve`, { resolution, note })
    setResolving(null)
    await list.reload()
  })

  return (
    <>
      <PageHeader title="Exceptions" subtitle="Every discrepancy that needs a human decision, with a required explanation for the audit trail." />
      <Card>
        <div className="filters">
          <label className="field">Type<select value={f.type ?? ''} onChange={(e) => set('type', e.target.value)}>
            <option value="">All</option>{Object.entries(TYPE_LABEL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
          <label className="field">Severity<select value={f.severity ?? ''} onChange={(e) => set('severity', e.target.value)}>
            <option value="">All</option>{['HIGH', 'MEDIUM', 'LOW'].map((s) => <option key={s} value={s}>{title(s)}</option>)}</select></label>
          <label className="field">Status<select value={f.status ?? (openOnly === 'true' ? 'OPEN_ONLY' : '')} onChange={(e) => {
            const p = new URLSearchParams(params)
            p.delete('status'); p.delete('openOnly')
            if (e.target.value === '') p.set('openOnly', 'false')
            else if (e.target.value !== 'OPEN_ONLY') p.set('status', e.target.value)
            setParams(p)
          }}>
            <option value="OPEN_ONLY">Open & in progress</option><option value="">All</option>
            {['OPEN', 'IN_PROGRESS', 'RESOLVED'].map((s) => <option key={s} value={s}>{title(s)}</option>)}</select></label>
          {f.runId && <span className="pill">Run #{f.runId} <a href="#" onClick={(e) => { e.preventDefault(); set('runId', '') }}>✕</a></span>}
        </div>
        <ErrorBox error={list.error ?? act.error} />
        {list.loading && !list.data ? <Loading /> : list.data?.content.length === 0 ? <Empty>✓ No exceptions here.</Empty> : (
          <div className="table-wrap">
            <table>
              <thead><tr><th>Type</th><th>Severity</th><th>Status</th><th>Details</th><th className="r">Amount</th><th>Owner</th><th>Raised</th><th /></tr></thead>
              <tbody>{list.data?.content.map((e) => {
                const isOpen = e.status === 'OPEN' || e.status === 'IN_PROGRESS'
                return (
                  <tr key={e.id}>
                    <td>{TYPE_LABEL[e.type] ?? title(e.type)}{e.periodKey && <div className="small muted">{e.periodKey}</div>}</td>
                    <td><Badge value={e.severity} /></td><td><Badge value={e.status} /></td>
                    <td>{e.details}{e.resolution && <div className="small muted">{title(e.resolution)} — {e.resolutionNote}</div>}</td>
                    <td className="r">{money(e.amount)}</td>
                    <td>{isOpen && can('write') ? (
                      <select value={e.assignedTo ?? ''} onChange={(ev) => assign(e, ev.target.value)} aria-label="Assign">
                        <option value="">Unassigned</option>{users.data?.map((u) => <option key={u.id} value={u.id}>{u.fullName}</option>)}
                      </select>) : users.data?.find((u) => u.id === e.assignedTo)?.fullName ?? '—'}</td>
                    <td className="small">{dateTime(e.createdAt)}</td>
                    <td>{isOpen && can('write') && (RESOLUTIONS[e.type]
                      ? <button className="btn small" onClick={() => { setResolving(e); setResolution(RESOLUTIONS[e.type][0]); setNote('') }}>Resolve</button>
                      : e.runId && <Link className="btn small" to={`/reconcile/${e.runId}`}>Review match</Link>)}
                      {e.transactionId && <div className="small muted">txn #{e.transactionId}</div>}
                    </td>
                  </tr>
                )
              })}</tbody>
            </table>
          </div>
        )}
        {list.data && (
          <div className="actions" style={{ justifyContent: 'space-between', marginTop: 8 }}>
            <span className="small muted">{num(list.data.page.totalElements)} exception(s)</span>
            <Pager page={page} totalPages={list.data.page.totalPages} onPage={setPage} />
          </div>
        )}
      </Card>
      {resolving && (
        <Modal title={`Resolve: ${TYPE_LABEL[resolving.type] ?? resolving.type}`} onClose={() => setResolving(null)}
               footer={<><button className="btn" onClick={() => setResolving(null)}>Cancel</button>
                 <button className="btn primary" disabled={act.busy || (resolving.type.startsWith('MISSING') && !note.trim())} onClick={resolve}>Resolve</button></>}>
          <p>{resolving.details}</p>
          <label className="field">Resolution<select value={resolution} onChange={(e) => setResolution(e.target.value)}>
            {RESOLUTIONS[resolving.type].map((r) => <option key={r} value={r}>{title(r)}</option>)}</select></label>
          <p className="small muted">{HELP[resolution]}</p>
          <label className="field">Note {resolving.type.startsWith('MISSING') && '(required)'}<textarea rows={3} value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Cheque 000457 presented on 3 Feb" /></label>
          <ErrorBox error={act.error} />
        </Modal>
      )}
    </>
  )
}
