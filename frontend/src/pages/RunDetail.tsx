import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, type MatchView, type RunDetail as Detail, type TallyReport, type Txn } from '../api'
import { useAuth } from '../auth'
import { Amount, Badge, Card, Empty, ErrorBox, Info, Loading, PageHeader, Stat, useAction, useLoad } from '../components/ui'
import { date, money, num, period, title } from '../format'

function Factors({ json }: { json: string }) {
  let parsed: { factors?: Record<string, number>; reasons?: string[] } = {}
  try {
    parsed = JSON.parse(json)
  } catch {
    /* ignore */
  }
  return (
    <div className="small" style={{ marginTop: 6 }}>
      {Object.entries(parsed.factors ?? {}).filter(([k]) => k !== 'groupSize').map(([k, v]) => (
        <span className="factor" key={k} title={`${k}: ${Math.round(v * 100)}%`}>
          {k}<span className="bar-track"><span className="bar-fill" style={{ width: `${Math.round(v * 100)}%`, display: 'block' }} /></span>
        </span>
      ))}
      <div className="muted">{parsed.reasons?.join(' · ')}</div>
    </div>
  )
}

function MiniTxn({ t }: { t: Txn }) {
  return (
    <div className="mini-txn">
      <span>{date(t.txnDate)} · {t.normCounterparty ?? t.description}{t.reference && <span className="muted"> · {t.reference}</span>}</span>
      <Amount value={t.amount} direction={t.direction} currency={t.currency} />
    </div>
  )
}

function MatchCard({ m, editable, onDecide }: { m: MatchView; editable: boolean; onDecide: (id: number, d: 'confirm' | 'reject') => void }) {
  return (
    <div className="match-row">
      <div className="actions" style={{ justifyContent: 'space-between' }}>
        <span><Badge value={m.match.status} /> <strong>{m.match.score}</strong> <span className="muted small">/ 100 · {title(m.match.matchType)}
          {Number(m.match.amountDifference) !== 0 && <> · difference {money(m.match.amountDifference)}</>}</span></span>
        {editable && (m.match.status === 'SUGGESTED' || m.match.status === 'AUTO') && (
          <span className="actions">
            <button className="btn small primary" onClick={() => onDecide(m.match.id, 'confirm')}>✓ Confirm</button>
            <button className="btn small danger" onClick={() => onDecide(m.match.id, 'reject')}>✕ Reject</button>
          </span>
        )}
        {editable && m.match.status === 'CONFIRMED' && <button className="btn small ghost" onClick={() => onDecide(m.match.id, 'reject')}>Unmatch</button>}
      </div>
      <div className="match-sides">
        <div>{m.sideA.map((t) => <MiniTxn key={t.id} t={t} />)}</div>
        <div className="arrow">⇄</div>
        <div>{m.sideB.map((t) => <MiniTxn key={t.id} t={t} />)}</div>
      </div>
      <Factors json={m.match.explanationJson} />
      {m.match.note && <div className="small muted">Note: {m.match.note}</div>}
    </div>
  )
}

function Unmatched({ title: label, list, selected, toggle, selectable }: { title: string; list: Txn[]; selected: Set<number>; toggle: (id: number) => void; selectable: boolean }) {
  return (
    <Card title={`${label} (${list.length})`}>
      {list.length === 0 ? <Empty>✓ Nothing unmatched</Empty> : (
        <table>
          <tbody>{list.map((t) => (
            <tr key={t.id} className={selected.has(t.id) ? 'selected' : ''} onClick={() => selectable && toggle(t.id)} style={{ cursor: selectable ? 'pointer' : 'default' }}>
              {selectable && <td><input type="checkbox" checked={selected.has(t.id)} readOnly aria-label={`Select #${t.id}`} /></td>}
              <td>{date(t.txnDate)}</td><td>{t.normCounterparty ?? '—'}<div className="small muted desc">{t.description}</div></td>
              <td className="r"><Amount value={t.amount} direction={t.direction} currency={t.currency} /></td>
            </tr>))}</tbody>
        </table>
      )}
    </Card>
  )
}

export default function RunDetail() {
  const { id } = useParams()
  const { can } = useAuth()
  const d = useLoad(() => api.get<Detail>(`/api/recon/runs/${id}`), [id])
  const tally = useLoad(() => api.get<TallyReport>(`/api/reports/runs/${id}/tally`), [id])
  const [tab, setTab] = useState<'review' | 'unmatched' | 'matched' | 'exceptions'>('review')
  const [selA, setSelA] = useState<Set<number>>(new Set())
  const [selB, setSelB] = useState<Set<number>>(new Set())
  const [note, setNote] = useState('')
  const act = useAction()

  const refresh = async () => {
    await Promise.all([d.reload(), tally.reload()])
  }
  const decide = (mid: number, decision: 'confirm' | 'reject') => act.run(async () => {
    await api.post(`/api/recon/matches/${mid}/${decision}`, { note: null })
    await refresh()
  })
  const manual = () => act.run(async () => {
    await api.post(`/api/recon/runs/${id}/manual-match`, { transactionIdsA: [...selA], transactionIdsB: [...selB], note })
    setSelA(new Set())
    setSelB(new Set())
    setNote('')
    await refresh()
  })
  const toggle = (set: Set<number>, fn: (s: Set<number>) => void) => (tid: number) => {
    const n = new Set(set)
    if (n.has(tid)) n.delete(tid)
    else n.add(tid)
    fn(n)
  }

  if (d.loading && !d.data) return <Loading />
  if (!d.data) return <ErrorBox error={d.error} />
  const { run, sourceA, sourceB, matches, unmatchedA, unmatchedB, exceptions } = d.data
  const editable = can('write') && run.status === 'COMPLETED'
  const review = matches.filter((m) => m.match.status === 'SUGGESTED')
  const matched = matches.filter((m) => m.match.status === 'AUTO' || m.match.status === 'CONFIRMED')
  const t = tally.data
  const sum = (ids: Set<number>, list: Txn[]) => list.filter((x) => ids.has(x.id)).reduce((s, x) => s + (x.direction === 'INFLOW' ? 1 : -1) * Number(x.amount), 0)
  const diff = sum(selA, unmatchedA) - sum(selB, unmatchedB)

  return (
    <>
      <PageHeader title={`${period(run.periodKey)} · ${sourceA.name} ⇄ ${sourceB.name}`}
                  subtitle={<>Run #{run.id} <Badge value={run.status} /> {run.message && <span className="muted">· {run.message}</span>}</>}
                  actions={<>
                    <button className="btn" onClick={() => api.download(`/api/reports/runs/${id}/export?format=xlsx`, 'report.xlsx')}>⬇ Excel report</button>
                    <button className="btn" onClick={() => api.download(`/api/reports/runs/${id}/export?format=csv`, 'report.csv')}>⬇ CSV</button>
                  </>} />
      {run.status === 'SUPERSEDED' && <Info tone="warn">A newer run replaced this one. Decisions here are read-only; <Link to="/reconcile">open the latest run</Link>.</Info>}
      <ErrorBox error={act.error} />

      {t && (
        <div className={`tally ${t.status === 'TALLIED' ? 'good' : 'bad'}`}>
          <div className="big">{t.status === 'TALLIED' ? '✓ Tallied' : '✕ Not tallied'}</div>
          <div>
            {t.status === 'TALLIED' ? <div>Both sources agree for {period(t.period)}.</div> : <ul>{t.reasons.map((r) => <li key={r}>{r}</li>)}</ul>}
            {t.notes.length > 0 && <div className="small muted" style={{ marginTop: 4 }}>{t.notes.join(' · ')}</div>}
          </div>
        </div>
      )}

      {t && (
        <div className="grid cols-4">
          <Stat label="Match rate" value={`${t.matchRatePct}%`} hint={`${num(t.sideA.count + t.sideB.count)} transactions`} />
          <Stat label={`${sourceA.name} net`} value={money(t.sideA.net)} hint={`${money(t.sideA.inflow)} in · ${money(t.sideA.outflow)} out`} />
          <Stat label={`${sourceB.name} net`} value={money(t.sideB.net)} hint={`${money(t.sideB.inflow)} in · ${money(t.sideB.outflow)} out`} />
          <Stat label="Difference" value={money(t.netDifference)} tone={Number(t.adjustedDifference) === 0 ? 'good' : 'bad'}
                hint={`${money(t.adjustedDifference)} after reconciling items`} />
        </div>
      )}

      <div className="tabs" style={{ marginTop: 16 }} role="tablist">
        {([['review', `To review (${review.length})`], ['unmatched', `Unmatched (${unmatchedA.length + unmatchedB.length})`],
          ['matched', `Matched (${matched.length})`], ['exceptions', `Exceptions (${exceptions.filter((e) => e.status === 'OPEN' || e.status === 'IN_PROGRESS').length} open)`]] as const)
          .map(([k, label]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? 'on' : ''} onClick={() => setTab(k)}>{label}</button>)}
      </div>

      {tab === 'review' && (review.length === 0 ? <Card><Empty>✓ No suggestions waiting. Everything the engine proposed was either auto-accepted or decided.</Empty></Card>
        : <Card title="Suggested matches" extra={<span className="small muted">Confirming teaches FinRecon name aliases for next time</span>}>
          {review.map((m) => <MatchCard key={m.match.id} m={m} editable={editable} onDecide={decide} />)}</Card>)}

      {tab === 'unmatched' && (
        <>
          {editable && (selA.size > 0 || selB.size > 0) && (
            <Info>
              Manual match: {selA.size} from {sourceA.name} and {selB.size} from {sourceB.name} · difference <strong>{money(Math.abs(diff))}</strong>{' '}
              <input placeholder="Note (why these belong together)" value={note} onChange={(e) => setNote(e.target.value)} style={{ minWidth: 260 }} />{' '}
              <button className="btn small primary" disabled={!selA.size || !selB.size || act.busy} onClick={manual}>Match selected</button>{' '}
              <button className="btn small ghost" onClick={() => { setSelA(new Set()); setSelB(new Set()) }}>Clear</button>
            </Info>
          )}
          <div className="grid cols-2">
            <Unmatched title={`In ${sourceA.name}, not in ${sourceB.name}`} list={unmatchedA} selected={selA} toggle={toggle(selA, setSelA)} selectable={editable} />
            <Unmatched title={`In ${sourceB.name}, not in ${sourceA.name}`} list={unmatchedB} selected={selB} toggle={toggle(selB, setSelB)} selectable={editable} />
          </div>
          <p className="small muted">Select items on both sides to match them manually, or explain a single item (timing difference, bank charge, write-off) from the <Link to={`/exceptions?runId=${run.id}`}>exceptions queue</Link>.</p>
        </>
      )}

      {tab === 'matched' && <Card title="Matched">{matched.length === 0 ? <Empty>No matches</Empty> : matched.map((m) => <MatchCard key={m.match.id} m={m} editable={editable} onDecide={decide} />)}</Card>}

      {tab === 'exceptions' && (
        <Card title="Exceptions from this run" extra={<Link to={`/exceptions?runId=${run.id}`}>Open in work queue</Link>}>
          {exceptions.length === 0 ? <Empty>None</Empty> : (
            <table>
              <thead><tr><th>Type</th><th>Severity</th><th>Status</th><th>Details</th><th className="r">Amount</th></tr></thead>
              <tbody>{exceptions.map((e) => (
                <tr key={e.id}><td>{title(e.type)}</td><td><Badge value={e.severity} /></td><td><Badge value={e.status} /></td>
                  <td>{e.details}{e.resolution && <div className="small muted">{title(e.resolution)}: {e.resolutionNote}</div>}</td>
                  <td className="r">{money(e.amount)}</td></tr>))}</tbody>
            </table>
          )}
        </Card>
      )}
    </>
  )
}
