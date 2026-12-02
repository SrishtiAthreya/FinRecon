import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, type BatchView, type PreviewRow, type RowIssue } from '../api'
import { useAuth } from '../auth'
import { Badge, Card, Empty, ErrorBox, Info, Loading, PageHeader, Stat, useAction, useLoad } from '../components/ui'
import { date, dateTime, money, num, title } from '../format'

const FIELD_HELP: Record<string, string> = {
  TXN_DATE: 'Transaction / posting date (required)',
  VALUE_DATE: 'Value date, if different',
  AMOUNT: 'One signed amount column — or use Debit + Credit',
  DEBIT: 'Money going out',
  CREDIT: 'Money coming in',
  DR_CR_INDICATOR: 'Column saying Dr/Cr, Debit/Credit, In/Out',
  CURRENCY: 'Currency code (defaults to the source currency)',
  DESCRIPTION: 'Narration / description',
  COUNTERPARTY: 'Payee / vendor / customer',
  REFERENCE: 'UTR, cheque no, transaction id',
  INVOICE_NUMBER: 'Invoice or bill number',
  ACCOUNT: 'Account / GL code',
  CATEGORY: 'Category from the source (used to train auto-categorisation)',
  BALANCE: 'Running balance',
}

function PreviewTable({ rows }: { rows: PreviewRow[] }) {
  if (!rows.length) return <Empty>No rows to preview</Empty>
  return (
    <div className="table-wrap">
      <table>
        <thead><tr><th>Line</th><th>Date</th><th>Counterparty</th><th>Description</th><th>Reference</th><th className="r">Amount</th></tr></thead>
        <tbody>
          {rows.map((r) => r.error ? (
            <tr key={r.line}><td>{r.line}</td><td colSpan={5}><span className="badge bad">✕ {r.error}</span></td></tr>
          ) : (
            <tr key={r.line}>
              <td>{r.line}</td><td>{date(r.date)}</td><td>{r.counterparty ?? '—'}</td><td className="desc" title={r.description ?? ''}>{r.description ?? '—'}</td>
              <td className="small">{[r.reference, r.invoiceNumber].filter(Boolean).join(' · ') || '—'}</td>
              <td className={`r amount ${r.direction === 'INFLOW' ? 'in' : ''}`}>{r.direction === 'INFLOW' ? '+' : '−'}{money(r.amount, r.currency ?? 'INR')}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

export default function BatchDetail() {
  const { id } = useParams()
  const { can } = useAuth()
  const view = useLoad(() => api.get<BatchView>(`/api/ingestion/batches/${id}`), [id])
  const fields = useLoad(() => api.get<{ name: string; required: boolean }[]>('/api/ingestion/fields'))
  const issues = useLoad(() => api.get<RowIssue[]>(`/api/ingestion/batches/${id}/issues`), [id])
  const [mapping, setMapping] = useState<Record<string, string>>({})
  const [preview, setPreview] = useState<PreviewRow[] | null>(null)
  const [remember, setRemember] = useState(true)
  const act = useAction()
  const pending = view.data && (view.data.batch.status === 'NEEDS_MAPPING' || view.data.batch.status === 'RECEIVED')

  useEffect(() => {
    if (view.data) setMapping(view.data.mapping)
  }, [view.data])

  // live preview as the user edits the mapping
  useEffect(() => {
    if (!pending || !Object.keys(mapping).length) return
    const t = setTimeout(() => {
      api.post<PreviewRow[]>(`/api/ingestion/batches/${id}/preview`, { mapping }).then(setPreview).catch(() => setPreview(null))
    }, 300)
    return () => clearTimeout(t)
  }, [mapping, pending, id])

  if (view.loading && !view.data) return <Loading />
  if (!view.data) return <ErrorBox error={view.error} />
  const v = view.data
  const b = v.batch
  const hasDate = !!mapping.TXN_DATE
  const hasAmount = !!(mapping.AMOUNT || mapping.DEBIT || mapping.CREDIT)

  const process = () => act.run(async () => {
    const res = await api.post<BatchView>(`/api/ingestion/batches/${id}/process`, { mapping, saveTemplate: remember })
    view.setData(res)
    issues.reload()
  })

  return (
    <>
      <PageHeader title={b.fileName}
                  subtitle={<>Batch #{b.id} · {v.sourceName} · detected as {title(b.detectedType)} ({b.detectionReason}) · uploaded {dateTime(b.createdAt)}</>}
                  actions={<><Badge value={b.status} />{b.status === 'COMPLETED' && <Link className="btn" to={`/transactions?batchId=${b.id}`}>View transactions</Link>}</>} />
      {v.warnings.map((w) => <Info key={w} tone="warn">{w}</Info>)}
      {b.status === 'FAILED' && <Info tone="bad">{b.message}</Info>}

      {pending && (
        <>
          <Info>
            {v.missingFields.length
              ? <>FinRecon couldn&apos;t confidently identify: <strong>{v.missingFields.join(', ')}</strong>. Map the columns below and check the preview.</>
              : <>Mapping confidence is {Math.round(b.mappingConfidence * 100)}%. Please confirm the columns below before importing.</>}
            {' '}Once confirmed, files with this layout will import automatically next time.
          </Info>
          <div className="grid cols-2">
            <Card title="Column mapping">
              <table>
                <thead><tr><th>Standard field</th><th>Column in your file</th><th className="r">Confidence</th></tr></thead>
                <tbody>
                  {fields.data?.map((f) => (
                    <tr key={f.name}>
                      <td><strong>{title(f.name)}</strong><div className="small muted">{FIELD_HELP[f.name]}</div></td>
                      <td>
                        <select value={mapping[f.name] ?? ''} disabled={!can('write')}
                                onChange={(e) => { const m = { ...mapping }; if (e.target.value) m[f.name] = e.target.value; else delete m[f.name]; setMapping(m) }}>
                          <option value="">— not in this file —</option>
                          {v.headers.map((h) => <option key={h} value={h}>{h}</option>)}
                        </select>
                      </td>
                      <td className="r small">{v.confidence[f.name] ? `${Math.round(v.confidence[f.name] * 100)}%` : ''}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </Card>
            <Card title="Preview of the normalized result" extra={<span className="small muted">first {preview?.length ?? v.preview.length} rows</span>}>
              <PreviewTable rows={preview ?? v.preview} />
              <h3>Raw rows</h3>
              <div className="table-wrap">
                <table>
                  <thead><tr>{v.headers.map((h) => <th key={h}>{h}</th>)}</tr></thead>
                  <tbody>{v.sampleRows.map((r, i) => <tr key={i}>{v.headers.map((h) => <td key={h} className="small">{r[h]}</td>)}</tr>)}</tbody>
                </table>
              </div>
            </Card>
          </div>
          {can('write') && (
            <div className="actions" style={{ marginTop: 16, justifyContent: 'flex-end' }}>
              <ErrorBox error={act.error} />
              <label className="checkbox"><input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} /> Remember this layout</label>
              <button className="btn primary" disabled={!hasDate || !hasAmount || act.busy} onClick={process}>
                {act.busy ? 'Importing…' : `Import ${num(b.totalRows)} rows`}
              </button>
            </div>
          )}
        </>
      )}

      {b.status === 'COMPLETED' && (
        <>
          <div className="grid cols-4">
            <Stat label="Imported" value={num(b.importedRows)} hint={`of ${num(b.totalRows)} rows read`} />
            <Stat label="Exact duplicates skipped" value={num(b.duplicateRows)} hint="already imported earlier" />
            <Stat label="Suspected duplicates" value={num(b.suspectRows)} hint="kept, flagged for review" />
            <Stat label="Rejected" value={num(b.errorRows)} hint="see reasons below" />
          </div>
          <div className="grid cols-3" style={{ marginTop: 16 }}>
            <Stat label="Money out" value={money(b.totalOutflow)} />
            <Stat label="Money in" value={money(b.totalInflow)} />
            <Stat label="Covers" value={b.periodFrom ? `${date(b.periodFrom)} – ${date(b.periodTo)}` : '—'} />
          </div>
        </>
      )}

      {issues.data && issues.data.length > 0 && (
        <div style={{ marginTop: 16 }}>
          <Card title={`Row issues (${issues.data.length})`}>
            <div className="table-wrap">
              <table>
                <thead><tr><th>Line</th><th>Kind</th><th>Reason</th><th>Raw data</th></tr></thead>
                <tbody>{issues.data.map((i) => (
                  <tr key={i.id}><td>{i.lineNo}</td><td><Badge value={i.kind === 'ERROR' ? 'FAILED' : 'SUPERSEDED'} label={i.kind === 'ERROR' ? 'Rejected' : 'Duplicate'} /></td>
                    <td>{i.reason}</td><td className="mono desc" title={i.rawData}>{i.rawData}</td></tr>))}</tbody>
              </table>
            </div>
          </Card>
        </div>
      )}
    </>
  )
}
