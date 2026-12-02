import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react'
import { api, getToken, setToken, type AuthResponse, type User } from './api'

interface AuthState {
  user: User | null
  loading: boolean
  login: (email: string, password: string) => Promise<void>
  register: (org: string, name: string, email: string, password: string) => Promise<void>
  logout: () => void
  can: (action: 'write' | 'admin') => boolean
}

const Ctx = createContext<AuthState | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null)
  const [loading, setLoading] = useState(!!getToken())

  useEffect(() => {
    if (!getToken()) return
    api.get<User>('/api/auth/me').then(setUser).catch(() => setToken(null)).finally(() => setLoading(false))
  }, [])

  const accept = (r: AuthResponse) => {
    setToken(r.token)
    setUser(r.user)
  }
  const login = useCallback(async (email: string, password: string) => {
    accept(await api.post<AuthResponse>('/api/auth/login', { email, password }))
  }, [])
  const register = useCallback(async (organizationName: string, fullName: string, email: string, password: string) => {
    accept(await api.post<AuthResponse>('/api/auth/register', { organizationName, fullName, email, password }))
  }, [])
  const logout = useCallback(() => {
    setToken(null)
    setUser(null)
  }, [])
  const can = useCallback((action: 'write' | 'admin') => {
    if (!user) return false
    return action === 'admin' ? user.role === 'ADMIN' : user.role !== 'VIEWER'
  }, [user])

  return <Ctx.Provider value={{ user, loading, login, register, logout, can }}>{children}</Ctx.Provider>
}

export function useAuth() {
  const c = useContext(Ctx)
  if (!c) throw new Error('useAuth outside AuthProvider')
  return c
}
