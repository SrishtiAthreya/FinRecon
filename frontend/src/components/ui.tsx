import { useCallback, useEffect, useState, type ReactNode } from 'react'
import { money, title } from '../format'

/** Loads data and exposes {data, error, loading, reload}. */
export function useLoad<T>(fn: () => Promise<T>, deps: unknown[] = []) {
  const [data, setData] = useState<T | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const load = useCallback(fn, deps)
  const reload = useCallback(() => {
    setLoading(true)
    setError(null)
    return load().then(setData).catch((e) => setError(e.message)).finally(() => setLoading(false))
  }, [load])
  useEffect(() => {
    reload()
  }, [reload])
  return { data, error, loading, reload, setData }
}

export function PageHeader({ title, subtitle, actions }: { title: string; subtitle?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="page-header">
      <div>
        <h1>{title}</h1>
        {subtitle && <p className="muted">{subtitle}</p>}
      </div>
      {actions && <div className="actions">{actions}</div>}
    </div>
  )
}

export function Card({ title, children, extra, className = '' }: { title?: ReactNode; children: ReactNode; extra?: ReactNode; className?: string }) {
  return (
    <section className={`card ${className}`}>
      {(title || extra) && (
        <header className="card-head">
          <h2>{title}</h2>
          {extra}
        </header>
      )}
      {children}
    </section>
  )
}

export function Stat({ label, value, hint, tone }: { label: string; value: ReactNode; hint?: ReactNode; tone?: 'good' | 'bad' }) {
  return (
    <div className="stat">
      <div className="stat-label">{label}</div>
      <div className={`stat-value ${tone ?? ''}`}>{value}</div>
      {hint && <div className="stat-hint">{hint}</div>}
    </div>
  )
}

const TONE: Record<string, string> = {
  COMPLETED: 'good', MATCHED: 'good', AUTO: 'good', CONFIRMED: 'good', TALLIED: 'good', RESOLVED: 'good', OPEN_PERIOD: 'good',
  NEEDS_MAPPING: 'warn', SUGGESTED: 'warn', IN_REVIEW: 'warn', IN_PROGRESS: 'warn', DUPLICATE_SUSPECT: 'warn', MEDIUM: 'warn',
  FAILED: 'bad', NOT_TALLIED: 'bad', REJECTED: 'bad', HIGH: 'bad', OPEN: 'bad', UNRECONCILED: 'neutral',
  EXCLUDED: 'neutral', SUPERSEDED: 'neutral', LOW: 'neutral', CLOSED: 'neutral', PROCESSING: 'info', RECEIVED: 'info', RUNNING: 'info',
}
const ICON: Record<string, string> = { good: '✓', warn: '!', bad: '✕', neutral: '•', info: '…' }

/** Status chip: colour always comes with an icon and a text label, never colour alone. */
export function Badge({ value, label }: { value: string | null | undefined; label?: string }) {
  if (!value) return <span className="muted">—</span>
  const tone = TONE[value] ?? 'neutral'
  return (
    <span className={`badge ${tone}`}>
      <span aria-hidden>{ICON[tone]}</span> {label ?? title(value)}
    </span>
  )
}

export function Amount({ value, direction, currency = 'INR' }: { value: number; direction?: 'INFLOW' | 'OUTFLOW'; currency?: string }) {
  return (
    <span className={`amount ${direction === 'INFLOW' ? 'in' : ''}`}>
      {direction === 'INFLOW' ? '+' : direction === 'OUTFLOW' ? '−' : ''}
      {money(value, currency)}
    </span>
  )
}

export function ErrorBox({ error }: { error: string | null }) {
  if (!error) return null
  return <div className="alert bad" role="alert">{error}</div>
}

export function Info({ children, tone = 'info' }: { children: ReactNode; tone?: 'info' | 'warn' | 'good' | 'bad' }) {
  return <div className={`alert ${tone}`}>{children}</div>
}

export function Loading() {
  return <div className="loading">Loading…</div>
}

export function Empty({ children }: { children: ReactNode }) {
  return <div className="empty">{children}</div>
}

export function Pager({ page, totalPages, onPage }: { page: number; totalPages: number; onPage: (p: number) => void }) {
  if (totalPages <= 1) return null
  return (
    <div className="pager">
      <button className="btn ghost" disabled={page === 0} onClick={() => onPage(page - 1)}>← Prev</button>
      <span className="muted">Page {page + 1} of {totalPages}</span>
      <button className="btn ghost" disabled={page + 1 >= totalPages} onClick={() => onPage(page + 1)}>Next →</button>
    </div>
  )
}

export function Modal({ title, onClose, children, footer }: { title: string; onClose: () => void; children: ReactNode; footer?: ReactNode }) {
  useEffect(() => {
    const k = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', k)
    return () => window.removeEventListener('keydown', k)
  }, [onClose])
  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal" role="dialog" aria-modal="true" aria-label={title} onClick={(e) => e.stopPropagation()}>
        <header className="card-head">
          <h2>{title}</h2>
          <button className="btn ghost" onClick={onClose} aria-label="Close">✕</button>
        </header>
        <div className="modal-body">{children}</div>
        {footer && <footer className="modal-foot">{footer}</footer>}
      </div>
    </div>
  )
}

/** Runs an async action with busy + error state. */
export function useAction() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const run = useCallback(async <T,>(fn: () => Promise<T>): Promise<T | undefined> => {
    setBusy(true)
    setError(null)
    try {
      return await fn()
    } catch (e) {
      setError((e as Error).message)
      return undefined
    } finally {
      setBusy(false)
    }
  }, [])
  return { busy, error, run, setError }
}
