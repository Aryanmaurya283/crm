import { ArrowRight, CornerDownLeft, Search, UserRound } from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api, qs } from '../lib/api'
import { useAuth } from '../lib/auth'
import { STAGE_LABEL } from '../lib/format'
import { STAGE_DOT } from './ui'

const PAGES = [
  { label: 'Dashboard', to: '/', role: 'MARKETING' },
  { label: 'Overview', to: '/admin', role: 'ADMIN' },
  { label: 'Live activity', to: '/admin/live', role: 'ADMIN' },
  { label: 'Team & targets', to: '/admin/team', role: 'ADMIN' },
  { label: 'Pipeline', to: '/pipeline' },
  { label: 'Clients', to: '/clients' },
  { label: 'Follow-ups', to: '/follow-ups' },
]

/** Opens the palette on Ctrl+K / ⌘K from anywhere. */
export function useCommandPaletteShortcut(setOpen) {
  useEffect(() => {
    const onKey = (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        setOpen((o) => !o)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [setOpen])
}

/** Ctrl+K: jump to any client, person or page with the keyboard. */
export function CommandPalette({ onClose }) {
  const { user } = useAuth()
  const navigate = useNavigate()
  const [query, setQuery] = useState('')
  const [results, setResults] = useState({ clients: [], people: [] })
  const [active, setActive] = useState(0)
  const input = useRef(null)

  useEffect(() => input.current?.focus(), [])

  // Debounced server search; stale responses are ignored
  useEffect(() => {
    const q = query.trim()
    if (!q) {
      setResults({ clients: [], people: [] })
      return undefined
    }
    let cancelled = false
    const timer = setTimeout(() => {
      api.get(`/search${qs({ q })}`).then((r) => !cancelled && setResults(r)).catch(() => {})
    }, 180)
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [query])

  const items = useMemo(() => {
    const q = query.trim().toLowerCase()
    const pages = PAGES.filter((p) => !p.role || p.role === user.role)
      .filter((p) => !q || p.label.toLowerCase().includes(q))
      .map((p) => ({ key: `page-${p.to}`, group: 'Go to', label: p.label, to: p.to }))
    const clients = results.clients.map((c) => ({
      key: `client-${c.id}`, group: 'Clients', label: c.name, hint: [c.company, user.role === 'ADMIN' ? c.ownerName : null].filter(Boolean).join(' · '),
      stage: c.stage, to: `/clients/${c.id}`,
    }))
    const people = results.people.map((p) => ({
      key: `person-${p.id}`, group: 'People', label: p.name, hint: p.email, person: true,
      to: p.role === 'MARKETING' ? `/admin/team/${p.id}` : '/admin/team',
    }))
    return q ? [...clients, ...people, ...pages] : pages
  }, [query, results, user.role])

  const go = (item) => {
    onClose()
    navigate(item.to)
  }

  function onKeyDown(e) {
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setActive((i) => Math.min(i + 1, items.length - 1))
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setActive((i) => Math.max(i - 1, 0))
    } else if (e.key === 'Enter' && items[active]) {
      go(items[active])
    } else if (e.key === 'Escape') {
      onClose()
    }
  }

  let lastGroup = null
  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center bg-zinc-950/40 p-4 pt-[12vh] backdrop-blur-[2px]" onMouseDown={onClose}>
      <div className="w-full max-w-xl overflow-hidden rounded-xl bg-white shadow-2xl ring-1 ring-zinc-900/5" onMouseDown={(e) => e.stopPropagation()}>
        <div className="flex items-center gap-3 border-b border-zinc-100 px-4">
          <Search size={18} className="text-zinc-400" />
          <input
            ref={input}
            value={query}
            onChange={(e) => {
              setQuery(e.target.value)
              setActive(0)
            }}
            onKeyDown={onKeyDown}
            placeholder={user.role === 'ADMIN' ? 'Search clients, people, pages…' : 'Search your clients or jump to a page…'}
            className="h-13 flex-1 bg-transparent text-[15px] outline-none placeholder:text-zinc-400"
            aria-label="Search"
          />
          <kbd className="rounded border border-zinc-200 px-1.5 py-0.5 text-[10px] font-medium text-zinc-400">ESC</kbd>
        </div>
        <ul className="max-h-[22rem] overflow-y-auto py-2" role="listbox">
          {query.trim() && !items.length && <li className="px-4 py-8 text-center text-sm text-zinc-500">No matches for “{query}”</li>}
          {items.map((item, i) => {
            const header = item.group !== lastGroup ? item.group : null
            lastGroup = item.group
            return (
              <li key={item.key}>
                {header && <div className="px-4 pb-1 pt-2 text-[11px] font-medium uppercase tracking-wider text-zinc-400">{header}</div>}
                <button
                  type="button"
                  role="option"
                  aria-selected={i === active}
                  onMouseEnter={() => setActive(i)}
                  onClick={() => go(item)}
                  className={`flex w-full items-center gap-3 px-4 py-2 text-left text-sm ${i === active ? 'bg-zinc-100' : ''}`}
                >
                  {item.stage ? (
                    <span className={`h-2 w-2 shrink-0 rounded-full ${STAGE_DOT[item.stage]}`} title={STAGE_LABEL[item.stage]} />
                  ) : item.person ? (
                    <UserRound size={15} className="shrink-0 text-zinc-400" />
                  ) : (
                    <ArrowRight size={15} className="shrink-0 text-zinc-400" />
                  )}
                  <span className="truncate font-medium text-zinc-900">{item.label}</span>
                  {item.hint && <span className="truncate text-zinc-500">{item.hint}</span>}
                  {i === active && <CornerDownLeft size={14} className="ml-auto shrink-0 text-zinc-400" />}
                </button>
              </li>
            )
          })}
        </ul>
      </div>
    </div>
  )
}
