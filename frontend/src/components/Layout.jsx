import {
  Activity,
  CalendarClock,
  Columns3,
  KeyRound,
  LayoutDashboard,
  LogOut,
  Search,
  UsersRound,
  Contact,
} from 'lucide-react'
import { useState } from 'react'
import { NavLink, Outlet } from 'react-router-dom'
import { Logo, LogoMark } from '../brand'
import { useAuth } from '../lib/auth'
import { CommandPalette, useCommandPaletteShortcut } from './CommandPalette'
import { NotificationBell } from './NotificationBell'
import { Avatar, Button, ErrorBox, Field, LiveIndicator, Modal } from './ui'

const MARKETING_NAV = [
  { to: '/', label: 'Dashboard', icon: LayoutDashboard, end: true },
  { to: '/pipeline', label: 'Pipeline', icon: Columns3 },
  { to: '/clients', label: 'My clients', icon: Contact },
  { to: '/follow-ups', label: 'Follow-ups', icon: CalendarClock },
]

const ADMIN_NAV = [
  { section: 'Monitor' },
  { to: '/admin', label: 'Overview', icon: LayoutDashboard, end: true },
  { to: '/admin/live', label: 'Live activity', icon: Activity },
  { to: '/admin/team', label: 'Team', icon: UsersRound },
  { section: 'Sales' },
  { to: '/pipeline', label: 'Pipeline', icon: Columns3 },
  { to: '/clients', label: 'All clients', icon: Contact },
  { to: '/follow-ups', label: 'Follow-ups', icon: CalendarClock },
]

export function Layout() {
  const { user, isAdmin, logout } = useAuth()
  const nav = isAdmin ? ADMIN_NAV : MARKETING_NAV
  const [changingPassword, setChangingPassword] = useState(false)
  const [searching, setSearching] = useState(false)
  useCommandPaletteShortcut(setSearching)
  const isMac = /Mac|iPhone|iPad/.test(navigator.platform)
  return (
    <div className="flex min-h-screen">
      <aside className="sticky top-0 hidden h-screen w-60 shrink-0 flex-col bg-zinc-950 text-zinc-300 md:flex">
        <div className="px-5 pb-6 pt-5">
          <Logo tone="light" subtitle={isAdmin ? 'Admin console' : 'Sales workspace'} />
        </div>
        <nav className="flex-1 space-y-0.5 px-3">
          {nav.map((item) =>
            item.section ? (
              <div key={item.section} className="px-3 pb-1.5 pt-4 text-[11px] font-medium uppercase tracking-wider text-zinc-500 first:pt-0">
                {item.section}
              </div>
            ) : (
              <NavItem key={item.to} {...item} />
            ),
          )}
        </nav>
        <div className="m-3 rounded-xl bg-white/[0.04] p-3 ring-1 ring-white/[0.06]">
          <div className="flex items-center gap-2.5">
            <Avatar name={user.name} />
            <div className="min-w-0 flex-1">
              <div className="truncate text-sm font-medium text-white">{user.name}</div>
              <div className="truncate text-xs text-zinc-500">{user.email}</div>
            </div>
          </div>
          <div className="mt-3 flex items-center justify-between">
            <LiveIndicator tone="dark" />
            <div className="flex gap-1">
              <IconButton label="Change password" onClick={() => setChangingPassword(true)}>
                <KeyRound size={15} />
              </IconButton>
              <IconButton label="Log out" onClick={logout}>
                <LogOut size={15} />
              </IconButton>
            </div>
          </div>
        </div>
      </aside>

      <div className="flex min-w-0 flex-1 flex-col">
        {/* Compact top bar for small screens */}
        <header className="flex items-center gap-1 overflow-x-auto bg-zinc-950 px-3 py-2 md:hidden">
          <LogoMark size={26} className="mr-2 shrink-0" />
          {nav.filter((item) => !item.section).map((item) => (
            <NavItem key={item.to} {...item} compact />
          ))}
          <button type="button" onClick={() => setSearching(true)} className="ml-auto shrink-0 p-2 text-zinc-400" aria-label="Search">
            <Search size={16} />
          </button>
          <button type="button" onClick={logout} className="shrink-0 p-2 text-zinc-400" aria-label="Log out">
            <LogOut size={16} />
          </button>
        </header>
        <div className="sticky top-0 z-30 flex items-center gap-3 border-b border-zinc-200/80 bg-zinc-50/85 px-4 py-2.5 backdrop-blur sm:px-6 lg:px-8">
          <button
            type="button"
            onClick={() => setSearching(true)}
            className="flex w-full max-w-sm items-center gap-2 rounded-lg border border-zinc-200 bg-white px-3 py-1.5 text-sm text-zinc-400 shadow-xs transition hover:border-zinc-300"
          >
            <Search size={15} />
            <span className="flex-1 text-left">Search…</span>
            <kbd className="hidden rounded border border-zinc-200 px-1.5 text-[10px] font-medium text-zinc-500 sm:inline">{isMac ? '⌘' : 'Ctrl'} K</kbd>
          </button>
          <div className="ml-auto">
            <NotificationBell />
          </div>
        </div>
        <main className="mx-auto w-full max-w-7xl flex-1 p-4 sm:p-6 lg:p-8">
          <Outlet />
        </main>
      </div>
      {changingPassword && <ChangePasswordModal onClose={() => setChangingPassword(false)} />}
      {searching && <CommandPalette onClose={() => setSearching(false)} />}
    </div>
  )
}

function IconButton({ label, onClick, children }) {
  return (
    <button
      type="button"
      onClick={onClick}
      title={label}
      aria-label={label}
      className="rounded-md p-1.5 text-zinc-400 transition hover:bg-white/10 hover:text-white"
    >
      {children}
    </button>
  )
}

function ChangePasswordModal({ onClose }) {
  const { changePassword } = useAuth()
  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const [confirm, setConfirm] = useState('')
  const [error, setError] = useState(null)
  const [done, setDone] = useState(false)
  const [saving, setSaving] = useState(false)

  async function submit(e) {
    e.preventDefault()
    if (next !== confirm) {
      setError(new Error('The new passwords do not match'))
      return
    }
    setSaving(true)
    setError(null)
    try {
      await changePassword(current, next)
      setDone(true)
    } catch (err) {
      setError(err)
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Change password" onClose={onClose} width="max-w-sm">
      {done ? (
        <div className="space-y-4 text-sm">
          <p>Password changed. You've been signed out on your other devices.</p>
          <div className="flex justify-end"><Button onClick={onClose}>Close</Button></div>
        </div>
      ) : (
        <form onSubmit={submit} className="space-y-3">
          <ErrorBox error={error} />
          <Field label="Current password">
            <input className="input" type="password" value={current} onChange={(e) => setCurrent(e.target.value)} required autoFocus autoComplete="current-password" />
          </Field>
          <Field label="New password (min. 6 characters)">
            <input className="input" type="password" value={next} onChange={(e) => setNext(e.target.value)} required minLength={6} autoComplete="new-password" />
          </Field>
          <Field label="Repeat new password">
            <input className="input" type="password" value={confirm} onChange={(e) => setConfirm(e.target.value)} required autoComplete="new-password" />
          </Field>
          <div className="flex justify-end gap-2 pt-1">
            <Button variant="secondary" onClick={onClose}>Cancel</Button>
            <Button type="submit" disabled={saving}>{saving ? 'Saving…' : 'Change password'}</Button>
          </div>
        </form>
      )}
    </Modal>
  )
}

function NavItem({ to, label, icon: Icon, end, compact }) {
  return (
    <NavLink
      to={to}
      end={end}
      title={compact ? label : undefined}
      className={({ isActive }) =>
        `flex shrink-0 items-center gap-2.5 rounded-lg px-3 py-2 text-sm font-medium transition ${
          isActive ? 'bg-white/10 text-white' : 'text-zinc-400 hover:bg-white/5 hover:text-zinc-100'
        }`
      }
    >
      <Icon size={17} strokeWidth={1.75} />
      {!compact && label}
    </NavLink>
  )
}
