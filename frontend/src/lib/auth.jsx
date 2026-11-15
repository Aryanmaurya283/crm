import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import { api, setUnauthorizedHandler, tokenStore } from './api'
import { connectLive, disconnectLive } from './live'

const AuthContext = createContext(null)

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null)
  const [loading, setLoading] = useState(Boolean(tokenStore.get()))

  const logout = useCallback(() => {
    tokenStore.clear()
    disconnectLive()
    setUser(null)
  }, [])

  useEffect(() => {
    setUnauthorizedHandler(logout)
    const token = tokenStore.get()
    if (!token) return
    api
      .get('/auth/me')
      .then((me) => {
        setUser(me)
        connectLive(token)
      })
      .catch(logout)
      .finally(() => setLoading(false))
  }, [logout])

  const login = useCallback(async (email, password) => {
    const { token, user: me } = await api.post('/auth/login', { email, password })
    tokenStore.set(token)
    connectLive(token)
    setUser(me)
    return me
  }, [])

  /** After a password change the server invalidates old tokens and returns a fresh one. */
  const changePassword = useCallback(async (currentPassword, newPassword) => {
    const { token, user: me } = await api.post('/auth/password', { currentPassword, newPassword })
    tokenStore.set(token)
    connectLive(token)
    setUser(me)
  }, [])

  const value = useMemo(
    () => ({ user, loading, login, logout, changePassword, isAdmin: user?.role === 'ADMIN' }),
    [user, loading, login, logout, changePassword],
  )
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  return useContext(AuthContext)
}
