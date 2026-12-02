import { useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api, type Batch, type BatchView, type Page, type Source } from '../api'
import { useAuth } from '../auth'
import { Badge, Card, Empty, ErrorBox, Info, Loading, PageHeader, Pager, useLoad } from '../components/ui'
import { dateTime, money, num, title } from '../format'

export default function Imports() {
  const { can } = useAuth()
  const nav = useNavigate()
  const [page, setPage] = useState(0)
  const [sourceId, setSourceId] = useState<string>('')
  const [over, setOver] = useState(false)
  const [busy, setBusy] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [results, setResults] = useState<BatchView[]>([])
  const input = useRef<HTMLInputElement>(null)
  const sources = useLoad(() => api.get<Source[]>('/api/sources'))
  const batches = useLoad(() => api.get<Page<Batch>>(`/api/ingestion/batches?page=${page}&size=20`), [page])
  const sourceName = (id: number) => sources.data?.find((s) => s.id === id)?.name ?? `#${id}`

  const upload = async (files: FileList | null) => {
    if (!files?.length) return
    setError(null)
    const done: BatchView[] = []
    for (const f of Array.from(files)) {
      setBusy(`Uploading ${f.name}…`)
      const fd = new FormData()
      fd.append('file', f)
      if (sourceId) fd.append('sourceId', sourceId)
      try {
        done.push(await api.post<BatchView>('/api/ingestion/upload', fd))
      } catch (e) {
        setError(`${f.name}: ${(e as Error).message}`)
      }
    }
    setBusy(null)
    setResults(done)
    batches.reload()
    sources.reload()
    if (done.length === 1 && done[0].batch.status === 'NEEDS_MAPPING') nav(`/imports/${done[0].batch.id}`)
  }

  return (
    <>
      <PageHeader title="Imports" subtitle="CSV, TSV, Excel, JSON, XML and text-based PDF (invoices and statements). Format, layout and document type are detected automatically." />
      {can('write') && (
        <Card>
          <div className="filters">
            <label className="field">Import into source
              <select value={sourceId} onChange={(e) => setSourceId(e.target.value)}>
                <option value="">Detect automatically</option>
                {sources.data?.map((s) => <option key={s.id} value={s.id}>{s.name} ({title(s.sourceType)})</option>)}
              </select>
            </label>
            <span className="small muted">Choosing the source makes re-imports and reconciliation predictable. <Link to="/sources">Manage sources</Link></span>
          </div>
          <div className={`dropzone ${over ? 'over' : ''}`} role="button" tabIndex={0}
               onClick={() => input.current?.click()} onKeyDown={(e) => e.key === 'Enter' && input.current?.click()}
               onDragOver={(e) => { e.preventDefault(); setOver(true) }} onDragLeave={() => setOver(false)}
               onDrop={(e) => { e.preventDefault(); setOver(false); upload(e.dataTransfer.files) }}>
            <strong>{busy ?? 'Drop files here or click to choose'}</strong>
            <span className="muted">Bank statements, ledger exports, gateway settlements, card statements, invoices — up to 25 MB each</span>
            <input ref={input} type="file" multiple hidden accept=".csv,.tsv,.txt,.xlsx,.xls,.xlsm,.json,.xml,.pdf"
                   onChange={(e) => { upload(e.target.files); e.target.value = '' }} />
          </div>
          <div style={{ marginTop: 12 }}>
            <ErrorBox error={error} />
            {results.map((r) => (
              <Info key={r.batch.id} tone={r.duplicateFile ? 'warn' : r.batch.status === 'COMPLETED' ? 'good' : 'warn'}>
                <strong>{r.batch.fileName}</strong> → {r.sourceName}:{' '}
                {r.duplicateFile ? 'already uploaded before — nothing imported twice.'
                  : r.batch.status === 'COMPLETED' ? <>imported {r.batch.importedRows} rows, skipped {r.batch.duplicateRows} duplicates, flagged {r.batch.suspectRows}, rejected {r.batch.errorRows}.</>
                    : 'needs a quick column mapping review.'}{' '}
                <Link to={`/imports/${r.batch.id}`}>Open</Link>
              </Info>
            ))}
          </div>
        </Card>
      )}

      <div style={{ marginTop: 16 }}>
        <Card title="Import history">
          {batches.loading && !batches.data ? <Loading /> : batches.data?.content.length === 0 ? <Empty>No files imported yet.</Empty> : (
            <div className="table-wrap">
              <table>
                <thead><tr><th>File</th><th>Source</th><th>Detected</th><th>Status</th><th className="r">Rows</th><th className="r">Imported</th><th className="r">Duplicates</th><th className="r">Flagged</th><th className="r">Rejected</th><th className="r">Out</th><th className="r">In</th><th>When</th></tr></thead>
                <tbody>
                  {batches.data?.content.map((b) => (
                    <tr key={b.id}>
                      <td><Link to={`/imports/${b.id}`}>{b.fileName}</Link><div className="small muted">{b.fileFormat} · mapping {title(b.mappingOrigin)}</div></td>
                      <td>{sourceName(b.sourceId)}</td>
                      <td>{title(b.detectedType)}<div className="small muted">{Math.round((b.detectionConfidence ?? 0) * 100)}% sure</div></td>
                      <td><Badge value={b.status} /></td>
                      <td className="r">{num(b.totalRows)}</td><td className="r">{num(b.importedRows)}</td><td className="r">{num(b.duplicateRows)}</td>
                      <td className="r">{num(b.suspectRows)}</td><td className="r">{num(b.errorRows)}</td>
                      <td className="r">{money(b.totalOutflow)}</td><td className="r">{money(b.totalInflow)}</td>
                      <td className="small">{dateTime(b.createdAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {batches.data && <Pager page={page} totalPages={batches.data.page.totalPages} onPage={setPage} />}
        </Card>
      </div>
    </>
  )
}
