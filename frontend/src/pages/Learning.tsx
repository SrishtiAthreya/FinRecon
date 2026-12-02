import { api } from '../api'
import { useAuth } from '../auth'
import { Card, Empty, ErrorBox, Loading, PageHeader, useAction, useLoad } from '../components/ui'
import { dateTime, title } from '../format'
import { useState } from 'react'

interface LearningData {
  templates: { id: number; headersJson: string; mappingJson: string; usageCount: number; updatedAt: string }[]
  synonyms: { id: number; headerNorm: string; fieldName: string; hits: number }[]
  categoryRules: { id: number; normCounterparty: string; category: string; hits: number; ruleOrigin: string }[]
  aliases: { id: number; nameA: string; nameB: string; confirmations: number }[]
  categoryModel: { category: string; docs: number }[]
}

export default function Learning() {
  const { can } = useAuth()
  const d = useLoad(() => api.get<LearningData>('/api/learning'))
  const act = useAction()
  const [rule, setRule] = useState({ counterparty: '', category: '' })
  const forget = (kind: string, id: number) => act.run(async () => { await api.del(`/api/learning/${kind}/${id}`); await d.reload() })
  const addRule = () => act.run(async () => { await api.post('/api/learning/category-rules', rule); setRule({ counterparty: '', category: '' }); await d.reload() })
  const del = (kind: string, id: number) => can('admin') && <button className="btn small ghost" onClick={() => forget(kind, id)} title="Forget">✕</button>

  return (
    <>
      <PageHeader title="Learning" subtitle="What FinRecon has learned from your corrections. Everything here is explainable and can be removed." />
      <ErrorBox error={d.error ?? act.error} />
      {!d.data ? <Loading /> : (
        <div className="grid cols-2">
          <Card title={`File layouts remembered (${d.data.templates.length})`}>
            {d.data.templates.length === 0 ? <Empty>Confirm a column mapping on import and the layout is remembered here.</Empty> : d.data.templates.map((t) => {
              const m = JSON.parse(t.mappingJson) as Record<string, string>
              return (
                <div key={t.id} className="match-row">
                  <div className="actions" style={{ justifyContent: 'space-between' }}><span className="small muted">used {t.usageCount}× · {dateTime(t.updatedAt)}</span>{del('templates', t.id)}</div>
                  <div className="pill-list">{Object.entries(m).map(([f, h]) => <span className="pill" key={f}>{h} → {title(f)}</span>)}</div>
                </div>
              )
            })}
          </Card>
          <Card title={`Column names learned (${d.data.synonyms.length})`}>
            {d.data.synonyms.length === 0 ? <Empty>Header names you map by hand become synonyms for future files with different layouts.</Empty> : (
              <table><tbody>{d.data.synonyms.map((s) => (
                <tr key={s.id}><td className="mono">&quot;{s.headerNorm}&quot;</td><td>means {title(s.fieldName)}</td><td className="r small muted">{s.hits}×</td><td>{del('synonyms', s.id)}</td></tr>))}</tbody></table>
            )}
          </Card>
          <Card title={`Name aliases (${d.data.aliases.length})`}>
            {d.data.aliases.length === 0 ? <Empty>When you confirm a match between differently named parties, the pair is remembered and auto-matches next time.</Empty> : (
              <table><tbody>{d.data.aliases.map((a) => (
                <tr key={a.id}><td>{a.nameA}</td><td>=</td><td>{a.nameB}</td><td className="r small muted">{a.confirmations}×</td><td>{del('aliases', a.id)}</td></tr>))}</tbody></table>
            )}
          </Card>
          <Card title={`Category rules (${d.data.categoryRules.length})`}>
            {can('write') && (
              <div className="filters">
                <input placeholder="Counterparty" value={rule.counterparty} onChange={(e) => setRule({ ...rule, counterparty: e.target.value })} />
                <input placeholder="Category" value={rule.category} onChange={(e) => setRule({ ...rule, category: e.target.value })} />
                <button className="btn" disabled={!rule.counterparty || !rule.category} onClick={addRule}>Add rule</button>
              </div>
            )}
            {d.data.categoryRules.length === 0 ? <Empty>Categorise a transaction and the counterparty → category rule appears here.</Empty> : (
              <table><tbody>{d.data.categoryRules.map((r) => (
                <tr key={r.id}><td>{r.normCounterparty}</td><td>→ {r.category}</td><td className="small muted">{r.ruleOrigin === 'MANUAL' ? 'set by admin' : `learned ${r.hits}×`}</td><td>{del('category-rules', r.id)}</td></tr>))}</tbody></table>
            )}
            <h3>Category model</h3>
            <p className="small muted">A Naive Bayes model over narration words, trained on {d.data.categoryModel.reduce((s, c) => s + c.docs, 0)} weighted examples. It only applies a category when ≥60% confident.</p>
            <div className="pill-list">{d.data.categoryModel.map((c) => <span key={c.category} className="pill">{c.category} · {c.docs}</span>)}</div>
          </Card>
        </div>
      )}
    </>
  )
}
