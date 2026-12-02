const cache = new Map<string, Intl.NumberFormat>()

/** Money in the currency's own style; INR uses lakh/crore grouping. */
export function money(v: number | string | null | undefined, currency = 'INR', compact = false): string {
  if (v === null || v === undefined || v === '') return '—'
  const n = typeof v === 'string' ? Number(v) : v
  const key = currency + compact
  let f = cache.get(key)
  if (!f) {
    f = new Intl.NumberFormat(currency === 'INR' ? 'en-IN' : 'en-US', {
      style: 'currency', currency, maximumFractionDigits: compact ? 1 : 2, minimumFractionDigits: compact ? 0 : 2,
      notation: compact ? 'compact' : 'standard',
    })
    cache.set(key, f)
  }
  return f.format(n)
}

export function num(v: number | null | undefined): string {
  return v === null || v === undefined ? '—' : new Intl.NumberFormat('en-IN').format(v)
}

export function date(v: string | null | undefined): string {
  if (!v) return '—'
  const d = new Date(v.length === 10 ? v + 'T00:00:00' : v)
  return d.toLocaleDateString('en-GB', { day: '2-digit', month: 'short', year: 'numeric' })
}

export function dateTime(v: string | null | undefined): string {
  if (!v) return '—'
  return new Date(v).toLocaleString('en-GB', { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' })
}

export function period(p: string): string {
  const [y, m] = p.split('-').map(Number)
  return new Date(y, m - 1, 1).toLocaleDateString('en-GB', { month: 'short', year: 'numeric' })
}

export function title(s: string | null | undefined): string {
  if (!s) return ''
  return s.toLowerCase().split('_').map((w) => w[0].toUpperCase() + w.slice(1)).join(' ')
}

export function currentPeriod(): string {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
}
