import { useState } from 'react'
import { api, type Page } from '../api'
import { Card, ErrorBox, Info, Loading, PageHeader, Pager, useAction, useLoad } from '../components/ui'
import { dateTime, title } from '../format'

interface Entry { id: number; actorEmail: string | null; action: string; entityType: string; entityId: string | null; details: string | null; rowHash: string; createdAt: string }
interface Verify { valid: boolean; entriesChecked: number; firstBrokenId: number | null; message: string }

export default function Audit() {
  const [page, setPage] = useState(0)
  const list = useLoad(() => api.get<Page<Entry>>(`/api/audit?page=${page}&size=50`), [page])
  const [verify, setVerify] = useState<Verify | null>(null)
  const act = useAction()
  const check = () => act.run(async () => setVerify(await api.get<Verify>('/api/audit/verify')))

  return (
    <>
      <PageHeader title="Audit trail" subtitle="Append-only and hash-chained: each entry includes the previous entry's hash, so any edit or deletion is detectable."
                  actions={<button className="btn" onClick={check} disabled={act.busy}>⛓ Verify chain</button>} />
      <ErrorBox error={act.error ?? list.error} />
      {verify && <Info tone={verify.valid ? 'good' : 'bad'}>{verify.valid ? '✓' : '✕'} {verify.message} · {verify.entriesChecked} entries checked</Info>}
      <Card>
        {list.loading && !list.data ? <Loading /> : (
          <div className="table-wrap">
            <table>
              <thead><tr><th>#</th><th>When</th><th>Who</th><th>Action</th><th>Entity</th><th>Details</th><th>Hash</th></tr></thead>
              <tbody>{list.data?.content.map((e) => (
                <tr key={e.id}><td>{e.id}</td><td className="small">{dateTime(e.createdAt)}</td><td className="small">{e.actorEmail ?? 'system'}</td>
                  <td>{title(e.action)}</td><td className="small">{e.entityType} {e.entityId}</td>
                  <td className="mono desc" title={e.details ?? ''}>{e.details}</td><td className="mono small muted">{e.rowHash.slice(0, 10)}…</td></tr>))}</tbody>
            </table>
          </div>
        )}
        {list.data && <Pager page={page} totalPages={list.data.page.totalPages} onPage={setPage} />}
      </Card>
    </>
  )
}
