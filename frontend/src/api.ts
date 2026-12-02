// Thin fetch wrapper: adds the JWT, turns RFC-7807 problem bodies into readable errors.
const BASE = import.meta.env.VITE_API_BASE ?? ''

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message)
  }
}

export function getToken(): string | null {
  return localStorage.getItem('finrecon.token')
}

export function setToken(token: string | null) {
  if (token) localStorage.setItem('finrecon.token', token)
  else localStorage.removeItem('finrecon.token')
}

async function request<T>(method: string, path: string, body?: unknown, headers: Record<string, string> = {}): Promise<T> {
  const h: Record<string, string> = { ...headers }
  const token = getToken()
  if (token) h['Authorization'] = `Bearer ${token}`
  let payload: BodyInit | undefined
  if (body instanceof FormData) payload = body
  else if (body !== undefined) {
    h['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }
  const res = await fetch(BASE + path, { method, headers: h, body: payload })
  if (res.status === 401 && !path.startsWith('/api/auth/')) {
    setToken(null)
    window.location.assign('/login')
  }
  if (!res.ok) {
    let msg = res.statusText
    try {
      const p = await res.json()
      msg = p.detail || p.title || msg
    } catch {
      /* not JSON */
    }
    throw new ApiError(res.status, msg)
  }
  if (res.status === 204) return undefined as T
  const text = await res.text()
  return (text ? JSON.parse(text) : undefined) as T
}

export const api = {
  get: <T>(p: string) => request<T>('GET', p),
  post: <T>(p: string, b?: unknown, h?: Record<string, string>) => request<T>('POST', p, b, h),
  put: <T>(p: string, b?: unknown) => request<T>('PUT', p, b),
  patch: <T>(p: string, b?: unknown) => request<T>('PATCH', p, b),
  del: <T>(p: string) => request<T>('DELETE', p),
  async download(path: string, fallbackName: string) {
    const res = await fetch(BASE + path, { headers: { Authorization: `Bearer ${getToken()}` } })
    if (!res.ok) throw new ApiError(res.status, 'Download failed')
    const cd = res.headers.get('Content-Disposition') ?? ''
    const name = /filename="?([^";]+)"?/.exec(cd)?.[1] ?? fallbackName
    const url = URL.createObjectURL(await res.blob())
    const a = document.createElement('a')
    a.href = url
    a.download = name
    a.click()
    URL.revokeObjectURL(url)
  },
}

export function qs(params: Record<string, string | number | boolean | undefined | null>) {
  const s = new URLSearchParams()
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') s.set(k, String(v))
  })
  const str = s.toString()
  return str ? `?${str}` : ''
}

// ---- types (mirror the backend JSON) ---------------------------------------------------------
export type Role = 'ADMIN' | 'ANALYST' | 'VIEWER'
export interface User { id: number; email: string; fullName: string; role: Role; active: boolean; organizationId: number; organizationName: string }
export interface AuthResponse { token: string; expiresInMinutes: number; user: User }
export interface Page<T> { content: T[]; page: { size: number; number: number; totalElements: number; totalPages: number } }

export type SourceType = 'BANK' | 'LEDGER' | 'PAYMENT_GATEWAY' | 'CARD' | 'INVOICE_PAYABLE' | 'INVOICE_RECEIVABLE' | 'OTHER'
export interface Source { id: number; name: string; sourceType: SourceType; currency: string; signConvention: string; invertDirection: boolean; analyticsPrimary: boolean }

export interface Batch {
  id: number; sourceId: number; fileName: string; fileFormat: string; detectedType: SourceType; detectionConfidence: number
  detectionReason: string; status: 'RECEIVED' | 'NEEDS_MAPPING' | 'PROCESSING' | 'COMPLETED' | 'FAILED'
  mappingConfidence: number; mappingOrigin: string; totalRows: number; importedRows: number; duplicateRows: number
  suspectRows: number; errorRows: number; totalInflow: number | null; totalOutflow: number | null
  periodFrom: string | null; periodTo: string | null; message: string | null; createdAt: string; completedAt: string | null
}
export interface PreviewRow { line: number; date: string | null; amount: number | null; direction: string | null; currency: string | null; counterparty: string | null; description: string | null; reference: string | null; invoiceNumber: string | null; error: string | null }
export interface BatchView {
  batch: Batch; sourceName: string; headers: string[]; mapping: Record<string, string>; confidence: Record<string, number>
  missingFields: string[]; sampleRows: Record<string, string>[]; preview: PreviewRow[]; warnings: string[]; duplicateFile: boolean
}
export interface RowIssue { id: number; lineNo: number; kind: 'ERROR' | 'DUPLICATE'; reason: string; rawData: string }

export type TxnStatus = 'UNRECONCILED' | 'IN_REVIEW' | 'MATCHED' | 'DUPLICATE_SUSPECT' | 'EXCLUDED'
export interface Txn {
  id: number; sourceId: number; batchId: number; txnDate: string; periodKey: string; amount: number; direction: 'INFLOW' | 'OUTFLOW'
  currency: string; description: string | null; counterparty: string | null; normCounterparty: string | null; reference: string | null
  invoiceNumber: string | null; category: string | null; categorySource: string | null; categoryConfidence: number | null
  status: TxnStatus; duplicateOfId: number | null; duplicateScore: number | null; lineNo: number | null; rawData: string | null
}

export interface Run {
  id: number; periodKey: string; sourceAId: number; sourceBId: number; status: string; countA: number; countB: number
  autoMatched: number; suggested: number; unmatchedA: number; unmatchedB: number; inflowA: number; outflowA: number
  inflowB: number; outflowB: number; tallyStatus: 'TALLIED' | 'NOT_TALLIED' | null; message: string | null; startedAt: string; finishedAt: string | null
}
export interface Match {
  id: number; runId: number; matchType: string; status: 'AUTO' | 'SUGGESTED' | 'CONFIRMED' | 'REJECTED'; score: number
  amountDifference: number; dateDifferenceDays: number; explanationJson: string; note: string | null
}
export interface MatchView { match: Match; sideA: Txn[]; sideB: Txn[] }
export interface RunDetail { run: Run; sourceA: Source; sourceB: Source; matches: MatchView[]; unmatchedA: Txn[]; unmatchedB: Txn[]; exceptions: Exc[] }

export interface Exc {
  id: number; runId: number | null; type: string; severity: 'LOW' | 'MEDIUM' | 'HIGH'; status: string; transactionId: number | null
  matchId: number | null; amount: number | null; periodKey: string | null; details: string; assignedTo: number | null
  resolution: string | null; resolutionNote: string | null; createdAt: string; resolvedAt: string | null
}

export interface TallyReport {
  run: Run; period: string; status: 'TALLIED' | 'NOT_TALLIED'; reasons: string[]; notes: string[]; netDifference: number
  adjustedDifference: number; matchRatePct: number
  sideA: SideTotals; sideB: SideTotals; unmatchedA: Txn[]; unmatchedB: Txn[]; explained: Txn[]; openExceptions: Exc[]
  superseded: boolean; generatedAt: string
}
export interface SideTotals { source: Source; count: number; inflow: number; outflow: number; net: number; matched: number; crossPeriod: number; explained: number; pending: number; unmatched: number }
