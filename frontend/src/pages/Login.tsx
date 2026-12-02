import { useState, type FormEvent } from 'react'
import { useAuth } from '../auth'
import { ErrorBox } from '../components/ui'

export default function Login() {
  const { login, register } = useAuth()
  const [mode, setMode] = useState<'login' | 'register'>('login')
  const [form, setForm] = useState({ org: '', name: '', email: '', password: '' })
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const set = (k: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [k]: e.target.value })

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      if (mode === 'login') await login(form.email, form.password)
      else await register(form.org, form.name, form.email, form.password)
    } catch (err) {
      setError((err as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="logo" style={{ color: 'var(--brand)', padding: 0 }}><span className="logo-mark" style={{ background: 'var(--brand)', color: 'white' }}>✓</span> FinRecon</div>
        <p className="muted">Ingest statements, ledgers and invoices. Match them. Explain every difference.</p>
        <form onSubmit={submit}>
          {mode === 'register' && (
            <>
              <label className="field">Company name<input required value={form.org} onChange={set('org')} /></label>
              <label className="field">Your name<input required value={form.name} onChange={set('name')} /></label>
            </>
          )}
          <label className="field">Email<input type="email" required autoComplete="email" value={form.email} onChange={set('email')} /></label>
          <label className="field">Password<input type="password" required minLength={mode === 'register' ? 8 : 1} autoComplete={mode === 'login' ? 'current-password' : 'new-password'} value={form.password} onChange={set('password')} /></label>
          <ErrorBox error={error} />
          <button className="btn primary" disabled={busy} type="submit">{busy ? 'Please wait…' : mode === 'login' ? 'Sign in' : 'Create organisation'}</button>
        </form>
        <p className="small muted" style={{ marginTop: 16 }}>
          {mode === 'login' ? 'New here? ' : 'Already have an account? '}
          <a href="#" onClick={(e) => { e.preventDefault(); setMode(mode === 'login' ? 'register' : 'login') }}>
            {mode === 'login' ? 'Create an organisation' : 'Sign in'}
          </a>
        </p>
      </div>
    </div>
  )
}
