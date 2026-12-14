import { create } from 'zustand'
import { api, refreshSession, session } from '../api/http'
import type { Me, Permission } from '../api/types'

/**
 * Who is logged in. Zustand holds client state like this; server data (accounts, deals ...) is
 * cached by TanStack Query instead, so there is one source of truth for each.
 *
 * status: "loading" while the app checks for an existing session on page load, then "in" or "out".
 */
interface AuthState {
  status: 'loading' | 'in' | 'out'
  me: Me | null
  restore: () => Promise<void>
  login: (email: string, password: string) => Promise<void>
  logout: () => Promise<void>
  sessionLost: () => void
  can: (permission: Permission) => boolean
}

interface TokenResponse {
  accessToken: string
}

export const useAuth = create<AuthState>((set, get) => ({
  status: 'loading',
  me: null,

  /** On page load: the access token is gone (memory only), but the session cookie may still be valid. */
  async restore() {
    const token = await refreshSession()
    if (!token) {
      set({ status: 'out', me: null })
      return
    }
    try {
      set({ status: 'in', me: await api.get<Me>('/auth/me') })
    } catch {
      set({ status: 'out', me: null })
    }
  },

  async login(email, password) {
    const { accessToken } = await api.post<TokenResponse>('/auth/login', { email, password })
    session.set(accessToken)
    set({ status: 'in', me: await api.get<Me>('/auth/me') })
  },

  async logout() {
    try {
      await api.post('/auth/logout')
    } finally {
      session.set(null)
      set({ status: 'out', me: null })
    }
  },

  sessionLost() {
    session.set(null)
    set({ status: 'out', me: null })
  },

  can(permission) {
    return get().me?.permissions.includes(permission) ?? false
  },
}))

session.onLost(() => useAuth.getState().sessionLost())
