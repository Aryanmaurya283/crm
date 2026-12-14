import { useEffect, type ReactNode } from 'react'
import { Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { queryClient } from './api/queries'
import type { Permission } from './api/types'
import { Layout } from './components/Layout'
import { Spinner } from './components/ui'
import AccountDetail from './pages/AccountDetail'
import Accounts from './pages/Accounts'
import ContactDetail from './pages/ContactDetail'
import Contacts from './pages/Contacts'
import Dashboard from './pages/Dashboard'
import DealDetail from './pages/DealDetail'
import EmailSettings from './pages/EmailSettings'
import Integrations from './pages/Integrations'
import Sla from './pages/Sla'
import Workflows from './pages/Workflows'
import FollowUps, { OpenTask } from './pages/FollowUps'
import LiveFeed from './pages/LiveFeed'
import Login from './pages/Login'
import Pipeline from './pages/Pipeline'
import Targets from './pages/Targets'
import { useAuth } from './stores/auth'
import { useLive } from './stores/live'

export default function App() {
  const status = useAuth((s) => s.status)
  const restore = useAuth((s) => s.restore)

  useEffect(() => {
    void restore()
  }, [restore])

  // Live connection follows the session; a new login must never see the previous user's cached data
  useEffect(() => {
    if (status === 'in') {
      useLive.getState().connect()
    } else if (status === 'out') {
      useLive.getState().disconnect()
      queryClient.clear()
    }
  }, [status])

  if (status === 'loading') return <Spinner label="Starting…" />

  return (
    <Routes>
      <Route path="/login" element={status === 'in' ? <BackToLink /> : <Login />} />
      <Route element={status === 'in' ? <Layout /> : <ToLogin />}>
        <Route index element={<Dashboard />} />
        <Route path="pipeline" element={<Pipeline />} />
        <Route path="deals/:id" element={<DealDetail />} />
        <Route path="accounts" element={<Accounts />} />
        <Route path="accounts/:id" element={<AccountDetail />} />
        <Route path="contacts" element={<Contacts />} />
        <Route path="contacts/:id" element={<ContactDetail />} />
        <Route path="follow-ups" element={<FollowUps />} />
        <Route path="tasks/:id" element={<OpenTask />} />
        <Route path="live" element={<Require permission="VIEW_TEAM_REPORTS"><LiveFeed /></Require>} />
        <Route path="email" element={<Require permission="MANAGE_SETTINGS"><EmailSettings /></Require>} />
        <Route path="sla" element={<Sla />} />
        <Route path="workflows" element={<Require permission="MANAGE_SETTINGS"><Workflows /></Require>} />
        <Route path="integrations" element={<Require permission="MANAGE_SETTINGS"><Integrations /></Require>} />
        <Route path="targets" element={<Require permission="MANAGE_TARGETS"><Targets /></Require>} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  )
}

/** Remembers where a signed-out user was going (e.g. a link in an email), so login takes them there. */
function ToLogin() {
  const { pathname, search } = useLocation()
  return <Navigate to="/login" replace state={{ from: pathname + search }} />
}

function BackToLink() {
  const from = (useLocation().state as { from?: string } | null)?.from
  return <Navigate to={from?.startsWith('/') && !from.startsWith('//') ? from : '/'} replace />
}

/** Hides screens a role cannot use; the API enforces the same rules regardless. */
function Require({ permission, children }: { permission: Permission; children: ReactNode }) {
  const can = useAuth((s) => s.can(permission))
  return can ? <>{children}</> : <Navigate to="/" replace />
}
