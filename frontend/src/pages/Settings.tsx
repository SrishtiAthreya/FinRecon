import { useEffect, useState } from 'react'
import { api, type Role, type User } from '../api'
import { useAuth } from '../auth'
import { Badge, Card, ErrorBox, Info, Loading, PageHeader, useAction, useLoad } from '../components/ui'
import { dateTime, period } from '../format'

interface Rules {
  dateToleranceDays: number; amountToleranceAbs: number; amountTolerancePct: number; autoMatchScore: number; suggestScore: number
  groupMatching: boolean; maxGroupSize: number; duplicateWindowDays: number; duplicateThreshold: number; highValueThreshold: number; updatedAt: string
}
interface Period { id: number; periodKey: string; status: 'OPEN' | 'CLOSED'; closedAt: string | null }

function RulesCard() {
  const { can } = useAuth()
  const rules = useLoad(() => api.get<Rules>('/api/rules'))
  const [r, setR] = useState<Rules | null>(null)
  const [saved, setSaved] = useState(false)
  const act = useAction()
  useEffect(() => { if (rules.data) setR(rules.data) }, [rules.data])
  if (!r) return <Card title="Matching rules"><Loading /></Card>
  const n = (k: keyof Rules) => (e: React.ChangeEvent<HTMLInputElement>) => { setSaved(false); setR({ ...r, [k]: Number(e.target.value) }) }
  const disabled = !can('admin')
  const save = () => act.run(async () => { setR(await api.put<Rules>('/api/rules', r)); setSaved(true) })

  return (
    <Card title="Matching & duplicate rules" extra={<span className="small muted">last changed {dateTime(r.updatedAt)}</span>}>
      <div className="grid cols-2">
        <label className="field">Date tolerance (days)<input type="number" min={0} max={30} value={r.dateToleranceDays} onChange={n('dateToleranceDays')} disabled={disabled} /></label>
        <label className="field">Amount tolerance (absolute)<input type="number" min={0} step="0.01" value={r.amountToleranceAbs} onChange={n('amountToleranceAbs')} disabled={disabled} /></label>
        <label className="field">Amount tolerance (%)<input type="number" min={0} max={10} step="0.1" value={r.amountTolerancePct} onChange={n('amountTolerancePct')} disabled={disabled} /></label>
        <label className="field">High-value threshold<input type="number" min={0} value={r.highValueThreshold} onChange={n('highValueThreshold')} disabled={disabled} /></label>
        <label className="field">Auto-accept at score ≥<input type="number" min={50} max={100} value={r.autoMatchScore} onChange={n('autoMatchScore')} disabled={disabled} /></label>
        <label className="field">Suggest for review at score ≥<input type="number" min={30} max={100} value={r.suggestScore} onChange={n('suggestScore')} disabled={disabled} /></label>
        <label className="field">Duplicate window (days)<input type="number" min={0} max={15} value={r.duplicateWindowDays} onChange={n('duplicateWindowDays')} disabled={disabled} /></label>
        <label className="field">Duplicate threshold (0.5–1)<input type="number" min={0.5} max={1} step="0.01" value={r.duplicateThreshold} onChange={n('duplicateThreshold')} disabled={disabled} /></label>
        <label className="field">Largest group for 1:N matches<input type="number" min={2} max={6} value={r.maxGroupSize} onChange={n('maxGroupSize')} disabled={disabled} /></label>
        <label className="checkbox" style={{ alignSelf: 'end' }}><input type="checkbox" checked={r.groupMatching} disabled={disabled} onChange={(e) => setR({ ...r, groupMatching: e.target.checked })} /> Try one-to-many matches</label>
      </div>
      <p className="small muted">Every run stores a snapshot of these rules, so past results stay explainable after you change them.</p>
      <ErrorBox error={act.error} />
      {saved && <Info tone="good">✓ Saved. New runs will use these rules.</Info>}
      {!disabled && <button className="btn primary" onClick={save} disabled={act.busy}>Save rules</button>}
    </Card>
  )
}

function PeriodsCard() {
  const { can } = useAuth()
  const list = useLoad(() => api.get<Period[]>('/api/periods'))
  const act = useAction()
  const toggle = (p: Period) => act.run(async () => {
    await api.post(`/api/periods/${p.periodKey}/${p.status === 'OPEN' ? 'close' : 'reopen'}`)
    await list.reload()
  })
  return (
    <Card title="Accounting periods">
      <p className="small muted">Closing a month freezes it: no new imports into it and no changes to its reconciliation.</p>
      <ErrorBox error={act.error} />
      <table>
        <tbody>{list.data?.map((p) => (
          <tr key={p.id}><td>{period(p.periodKey)}</td><td><Badge value={p.status === 'OPEN' ? 'OPEN_PERIOD' : 'CLOSED'} label={p.status === 'OPEN' ? 'Open' : 'Closed'} /></td>
            <td className="small muted">{p.closedAt && `closed ${dateTime(p.closedAt)}`}</td>
            <td className="r">{can('admin') && <button className="btn small" onClick={() => toggle(p)}>{p.status === 'OPEN' ? 'Close month' : 'Reopen'}</button>}</td></tr>))}</tbody>
      </table>
    </Card>
  )
}

function UsersCard() {
  const users = useLoad(() => api.get<User[]>('/api/users'))
  const [form, setForm] = useState({ email: '', fullName: '', password: '', role: 'ANALYST' as Role })
  const act = useAction()
  const add = () => act.run(async () => {
    await api.post('/api/users', form)
    setForm({ email: '', fullName: '', password: '', role: 'ANALYST' })
    await users.reload()
  })
  const update = (u: User, body: Partial<User>) => act.run(async () => { await api.patch(`/api/users/${u.id}`, body); await users.reload() })
  return (
    <Card title="Team & roles">
      <p className="small muted">Admin: rules, periods, users · Analyst: import, reconcile, resolve · Viewer: read-only.</p>
      <ErrorBox error={act.error ?? users.error} />
      <table>
        <tbody>{users.data?.map((u) => (
          <tr key={u.id}><td>{u.fullName}<div className="small muted">{u.email}</div></td>
            <td><select value={u.role} onChange={(e) => update(u, { role: e.target.value as Role })}>{['ADMIN', 'ANALYST', 'VIEWER'].map((r) => <option key={r}>{r}</option>)}</select></td>
            <td><label className="checkbox"><input type="checkbox" checked={u.active} onChange={(e) => update(u, { active: e.target.checked })} /> active</label></td></tr>))}</tbody>
      </table>
      <h3>Add a team member</h3>
      <div className="filters">
        <input placeholder="Full name" value={form.fullName} onChange={(e) => setForm({ ...form, fullName: e.target.value })} />
        <input placeholder="Email" type="email" value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} />
        <input placeholder="Temporary password (8+)" type="password" value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
        <select value={form.role} onChange={(e) => setForm({ ...form, role: e.target.value as Role })}>{['ANALYST', 'VIEWER', 'ADMIN'].map((r) => <option key={r}>{r}</option>)}</select>
        <button className="btn primary" disabled={act.busy || !form.email || form.password.length < 8 || !form.fullName} onClick={add}>Add</button>
      </div>
    </Card>
  )
}

export default function Settings() {
  const { can } = useAuth()
  return (
    <>
      <PageHeader title="Rules & periods" subtitle="The business rules behind matching and duplicate detection, the accounting calendar, and access control." />
      <div className="grid cols-2">
        <RulesCard />
        <PeriodsCard />
      </div>
      {can('admin') && <div style={{ marginTop: 16 }}><UsersCard /></div>}
    </>
  )
}
