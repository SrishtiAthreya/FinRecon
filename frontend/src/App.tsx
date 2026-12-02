import { Navigate, NavLink, Route, Routes } from 'react-router-dom'
import { useAuth } from './auth'
import { Loading } from './components/ui'
import Login from './pages/Login'
import Dashboard from './pages/Dashboard'
import Imports from './pages/Imports'
import BatchDetail from './pages/BatchDetail'
import Transactions from './pages/Transactions'
import Reconcile from './pages/Reconcile'
import RunDetail from './pages/RunDetail'
import Exceptions from './pages/Exceptions'
import Reports from './pages/Reports'
import Sources from './pages/Sources'
import Settings from './pages/Settings'
import Learning from './pages/Learning'
import Audit from './pages/Audit'

const NAV = [
  { section: 'Overview', items: [{ to: '/', label: 'Dashboard', icon: '◫' }] },
  {
    section: 'Data', items: [
      { to: '/imports', label: 'Imports', icon: '⇪' },
      { to: '/transactions', label: 'Transactions', icon: '≡' },
      { to: '/sources', label: 'Sources', icon: '⌂' },
    ],
  },
  {
    section: 'Reconciliation', items: [
      { to: '/reconcile', label: 'Runs', icon: '⇄' },
      { to: '/exceptions', label: 'Exceptions', icon: '⚑' },
      { to: '/reports', label: 'Reports', icon: '▤' },
    ],
  },
  {
    section: 'Control', items: [
      { to: '/learning', label: 'Learning', icon: '✦' },
      { to: '/settings', label: 'Rules & periods', icon: '⚙' },
      { to: '/audit', label: 'Audit trail', icon: '⛓' },
    ],
  },
]

export default function App() {
  const { user, loading, logout } = useAuth()
  if (loading) return <Loading />
  if (!user) {
    return (
      <Routes>
        <Route path="*" element={<Login />} />
      </Routes>
    )
  }
  return (
    <div className="shell">
      <nav className="sidebar" aria-label="Main">
        <div className="logo"><span className="logo-mark">✓</span> FinRecon</div>
        {NAV.map((s) => (
          <div key={s.section}>
            <div className="nav-section">{s.section}</div>
            {s.items.map((i) => (
              <NavLink key={i.to} to={i.to} end={i.to === '/'}>
                <span aria-hidden>{i.icon}</span> {i.label}
              </NavLink>
            ))}
          </div>
        ))}
        <div className="who">
          <div><strong>{user.fullName}</strong></div>
          <div>{user.organizationName} · {user.role.toLowerCase()}</div>
          <button className="btn small" onClick={logout}>Sign out</button>
        </div>
      </nav>
      <main className="main">
        <Routes>
          <Route path="/" element={<Dashboard />} />
          <Route path="/imports" element={<Imports />} />
          <Route path="/imports/:id" element={<BatchDetail />} />
          <Route path="/transactions" element={<Transactions />} />
          <Route path="/sources" element={<Sources />} />
          <Route path="/reconcile" element={<Reconcile />} />
          <Route path="/reconcile/:id" element={<RunDetail />} />
          <Route path="/exceptions" element={<Exceptions />} />
          <Route path="/reports" element={<Reports />} />
          <Route path="/learning" element={<Learning />} />
          <Route path="/settings" element={<Settings />} />
          <Route path="/audit" element={<Audit />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </main>
    </div>
  )
}
