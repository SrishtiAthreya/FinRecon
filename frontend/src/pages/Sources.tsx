import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api, type Source, type SourceType } from '../api'
import { useAuth } from '../auth'
import { Badge, Card, ErrorBox, Loading, Modal, PageHeader, useAction, useLoad } from '../components/ui'
import { title } from '../format'

const TYPES: SourceType[] = ['BANK', 'LEDGER', 'PAYMENT_GATEWAY', 'CARD', 'INVOICE_PAYABLE', 'INVOICE_RECEIVABLE', 'OTHER']
const blank = { name: '', sourceType: 'BANK' as SourceType, currency: 'INR', signConvention: 'POSITIVE_IS_INFLOW', invertDirection: false, analyticsPrimary: true }

export default function Sources() {
  const { can } = useAuth()
  const list = useLoad(() => api.get<Source[]>('/api/sources'))
  const [edit, setEdit] = useState<(typeof blank & { id?: number }) | null>(null)
  const act = useAction()
  const save = () => act.run(async () => {
    const body = { ...edit }
    delete (body as { id?: number }).id
    if (edit!.id) await api.put(`/api/sources/${edit!.id}`, body)
    else await api.post('/api/sources', body)
    setEdit(null)
    await list.reload()
  })

  return (
    <>
      <PageHeader title="Sources" subtitle="Where transactions come from. How a source reads signs and whether it counts in spend analytics are business rules you control."
                  actions={can('write') && <button className="btn primary" onClick={() => setEdit({ ...blank })}>+ New source</button>} />
      <Card>
        {list.loading && !list.data ? <Loading /> : (
          <table>
            <thead><tr><th>Name</th><th>Type</th><th>Currency</th><th>Single amount column means</th><th>Flip direction</th><th>Counts in spend</th><th /></tr></thead>
            <tbody>{list.data?.map((s) => (
              <tr key={s.id}>
                <td><Link to={`/transactions?sourceId=${s.id}`}>{s.name}</Link></td><td>{title(s.sourceType)}</td><td>{s.currency}</td>
                <td>{s.signConvention === 'POSITIVE_IS_INFLOW' ? '+ = money in' : '+ = money out'}</td>
                <td>{s.invertDirection ? <Badge value="IN_REVIEW" label="Yes" /> : 'No'}</td>
                <td>{s.analyticsPrimary ? <Badge value="COMPLETED" label="Yes" /> : 'No'}</td>
                <td>{can('write') && <button className="btn small" onClick={() => setEdit({ ...s })}>Edit</button>}</td>
              </tr>))}</tbody>
          </table>
        )}
      </Card>
      {edit && (
        <Modal title={edit.id ? 'Edit source' : 'New source'} onClose={() => setEdit(null)}
               footer={<><button className="btn" onClick={() => setEdit(null)}>Cancel</button><button className="btn primary" disabled={!edit.name || act.busy} onClick={save}>Save</button></>}>
          <div className="grid cols-2">
            <label className="field">Name<input value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} /></label>
            <label className="field">Type<select value={edit.sourceType} onChange={(e) => {
              const t = e.target.value as SourceType
              setEdit({ ...edit, sourceType: t, signConvention: t === 'CARD' || t === 'INVOICE_PAYABLE' ? 'POSITIVE_IS_OUTFLOW' : 'POSITIVE_IS_INFLOW', analyticsPrimary: t === 'BANK' || t === 'CARD' })
            }}>{TYPES.map((t) => <option key={t} value={t}>{title(t)}</option>)}</select></label>
            <label className="field">Currency<input maxLength={3} value={edit.currency} onChange={(e) => setEdit({ ...edit, currency: e.target.value.toUpperCase() })} /></label>
            <label className="field">A single positive amount means
              <select value={edit.signConvention} onChange={(e) => setEdit({ ...edit, signConvention: e.target.value })}>
                <option value="POSITIVE_IS_INFLOW">Money in (bank exports)</option><option value="POSITIVE_IS_OUTFLOW">Money out (expenses, cards, bills)</option>
              </select></label>
          </div>
          <p><label className="checkbox"><input type="checkbox" checked={edit.invertDirection} onChange={(e) => setEdit({ ...edit, invertDirection: e.target.checked })} />
            Flip every direction on import — for ledgers exported from the books&apos; Dr/Cr perspective</label></p>
          <p><label className="checkbox"><input type="checkbox" checked={edit.analyticsPrimary} onChange={(e) => setEdit({ ...edit, analyticsPrimary: e.target.checked })} />
            Count in dashboard spend (leave off for sources that mirror another, e.g. books vs bank, to avoid double counting)</label></p>
          <ErrorBox error={act.error} />
        </Modal>
      )}
    </>
  )
}
