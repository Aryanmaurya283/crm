import { lazy, Suspense } from 'react'
import { Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { ErrorBoundary } from './components/ErrorBoundary'
import { Layout } from './components/Layout'
import { Spinner } from './components/ui'
import { useAuth } from './lib/auth'
import Login from './pages/Login'

// Each page is its own chunk, so the first load only downloads what the login screen needs and
// marketing users never download admin-only code (or the chart library until a chart is shown).
const Dashboard = lazy(() => import('./pages/Dashboard'))
const Pipeline = lazy(() => import('./pages/Pipeline'))
const Clients = lazy(() => import('./pages/Clients'))
const ClientDetail = lazy(() => import('./pages/ClientDetail'))
const FollowUps = lazy(() => import('./pages/FollowUps'))
const Overview = lazy(() => import('./pages/admin/Overview'))
const LiveFeed = lazy(() => import('./pages/admin/LiveFeed'))
const Team = lazy(() => import('./pages/admin/Team'))
const Member = lazy(() => import('./pages/admin/Member'))

export default function App() {
  const { user, loading, isAdmin } = useAuth()
  if (loading) return <Spinner />

  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      {user ? (
        <Route element={<Layout />}>
          <Route index element={isAdmin ? <Navigate to="/admin" replace /> : <Page component={Dashboard} />} />
          <Route path="pipeline" element={<Page component={Pipeline} />} />
          <Route path="clients" element={<Page component={Clients} />} />
          <Route path="clients/:id" element={<Page component={ClientDetail} />} />
          <Route path="follow-ups" element={<Page component={FollowUps} />} />
          {isAdmin && (
            <>
              <Route path="admin" element={<Page component={Overview} />} />
              <Route path="admin/live" element={<Page component={LiveFeed} />} />
              <Route path="admin/team" element={<Page component={Team} />} />
              <Route path="admin/team/:id" element={<Page component={Member} />} />
            </>
          )}
          <Route path="*" element={<Navigate to="/" replace />} />
        </Route>
      ) : (
        <Route path="*" element={<Navigate to="/login" replace />} />
      )}
    </Routes>
  )
}

/** A lazily loaded page; a crash inside it shows an error card instead of a blank screen, and resets on navigation. */
function Page({ component: Component }) {
  const location = useLocation()
  return (
    <ErrorBoundary key={location.pathname}>
      <Suspense fallback={<Spinner />}>
        <Component />
      </Suspense>
    </ErrorBoundary>
  )
}
