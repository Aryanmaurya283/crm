import { Activity, BellRing, Building2, CalendarClock, Columns3, Contact, LayoutDashboard, LogOut, Mail, Search, Target, Timer, Webhook, Workflow, type LucideIcon } from 'lucide-react'
import { useEffect, useState } from 'react'
import { NavLink, Outlet } from 'react-router-dom'
import type { Permission } from '../api/types'
import { Logo, LogoMark } from '../brand'
import { useAuth } from '../stores/auth'
import { EmailPreferencesDialog, EmailProblemBanner } from './EmailNotices'
import { SearchPalette } from './SearchPalette'
import { Avatar, LiveIndicator } from './ui'

interface NavEntry {
  to: string
  label: string
  icon: LucideIcon
  end?: boolean
  needs?: Permission
  /** Starts a new group in the menu, under this heading */
  section?: string
}

const NAV: NavEntry[] = [
  { to: '/', label: 'Dashboard', icon: LayoutDashboard, end: true },
  { to: '/pipeline', label: 'Pipeline', icon: Columns3 },
  { to: '/accounts', label: 'Accounts', icon: Building2 },
  { to: '/contacts', label: 'Contacts', icon: Contact },
  { to: '/follow-ups', label: 'Follow-ups', icon: CalendarClock },
  { to: '/live', label: 'Live activity', icon: Activity, needs: 'VIEW_TEAM_REPORTS' },
  { to: '/targets', label: 'Targets', icon: Target, needs: 'MANAGE_TARGETS' },
  { to: '/sla', label: 'SLA (time limits)', icon: Timer, section: 'Automation' },
  { to: '/workflows', label: 'Workflows', icon: Workflow, needs: 'MANAGE_SETTINGS', section: 'Automation' },
  { to: '/integrations', label: 'Webhooks', icon: Webhook, needs: 'MANAGE_SETTINGS', section: 'Automation' },
  { to: '/email', label: 'Email settings', icon: Mail, needs: 'MANAGE_SETTINGS', section: 'Settings' },
]

const ROLE_LABEL = { ADMIN: 'Admin', MANAGER: 'Manager', REP: 'Sales' }

export function Layout() {
  const me = useAuth((s) => s.me)!
  const can = useAuth((s) => s.can)
  const logout = useAuth((s) => s.logout)
  const [searching, setSearching] = useState(false)
  const [emailPrefs, setEmailPrefs] = useState(false)
  const nav = NAV.filter((n) => !n.needs || can(n.needs))

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        setSearching(true)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  return (
    <div className="flex min-h-screen">
      <aside className="sticky top-0 hidden h-screen w-60 shrink-0 flex-col bg-zinc-950 text-zinc-300 md:flex">
        <div className="px-5 pb-6 pt-5">
          <Logo tone="light" subtitle={me.tenant.name} />
        </div>
        <nav className="flex-1 space-y-0.5 px-3">
          {nav.map((item, i) => (
            <div key={item.to}>
              {item.section && item.section !== nav[i - 1]?.section && (
                <p className="px-3 pb-1 pt-4 text-[11px] font-medium uppercase tracking-wider text-zinc-500">{item.section}</p>
              )}
              <NavItem {...item} />
            </div>
          ))}
        </nav>
        <div className="m-3 rounded-xl bg-white/[0.04] p-3 ring-1 ring-white/[0.06]">
          <div className="flex items-center gap-2.5">
            <Avatar name={me.user.name} />
            <div className="min-w-0 flex-1">
              <div className="truncate text-sm font-medium text-white">{me.user.name}</div>
              <div className="truncate text-xs text-zinc-500">{ROLE_LABEL[me.user.role]} · {me.user.email}</div>
            </div>
          </div>
          <div className="mt-3 flex items-center justify-between">
            <LiveIndicator tone="dark" />
            <div className="flex">
              <button type="button" onClick={() => setEmailPrefs(true)} title="Email preferences" aria-label="Email preferences"
                className="rounded-md p-1.5 text-zinc-400 transition hover:bg-white/10 hover:text-white">
                <BellRing size={15} />
              </button>
              <button type="button" onClick={() => void logout()} title="Log out" aria-label="Log out"
                className="rounded-md p-1.5 text-zinc-400 transition hover:bg-white/10 hover:text-white">
                <LogOut size={15} />
              </button>
            </div>
          </div>
        </div>
      </aside>

      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex items-center gap-1 overflow-x-auto bg-zinc-950 px-3 py-2 md:hidden">
          <LogoMark size={26} className="mr-2 shrink-0" />
          {nav.map((item) => <NavItem key={item.to} {...item} compact />)}
          <button type="button" onClick={() => setEmailPrefs(true)} className="ml-auto shrink-0 p-2 text-zinc-400" aria-label="Email preferences">
            <BellRing size={16} />
          </button>
          <button type="button" onClick={() => void logout()} className="shrink-0 p-2 text-zinc-400" aria-label="Log out">
            <LogOut size={16} />
          </button>
        </header>
        <EmailProblemBanner />
        <div className="sticky top-0 z-30 flex items-center gap-3 border-b border-zinc-200/80 bg-zinc-50/85 px-4 py-2.5 backdrop-blur sm:px-6 lg:px-8">
          <button type="button" onClick={() => setSearching(true)}
            className="flex w-full max-w-sm items-center gap-2 rounded-lg border border-zinc-200 bg-white px-3 py-1.5 text-sm text-zinc-400 shadow-xs transition hover:border-zinc-300">
            <Search size={15} />
            <span className="flex-1 text-left">Search accounts, people, deals…</span>
            <kbd className="hidden rounded border border-zinc-200 px-1.5 text-[10px] font-medium text-zinc-500 sm:inline">Ctrl K</kbd>
          </button>
        </div>
        <main className="mx-auto w-full max-w-7xl flex-1 p-4 sm:p-6 lg:p-8">
          <Outlet />
        </main>
      </div>
      {searching && <SearchPalette onClose={() => setSearching(false)} />}
      {emailPrefs && <EmailPreferencesDialog onClose={() => setEmailPrefs(false)} />}
    </div>
  )
}

function NavItem({ to, label, icon: Icon, end, compact }: NavEntry & { compact?: boolean }) {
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
