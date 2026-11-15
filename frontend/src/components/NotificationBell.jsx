import { AlarmClock, ArrowRightLeft, Bell, CheckCheck, Trophy, UserPlus, UserMinus } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api } from '../lib/api'
import { useAuth } from '../lib/auth'
import { timeAgo } from '../lib/format'
import { useLiveTopic } from '../lib/live'
import { useData } from '../lib/useData'
import { Empty } from './ui'

const TYPE = {
  CLIENT_ASSIGNED: { icon: UserPlus, tone: 'bg-sky-50 text-sky-700' },
  CLIENT_REASSIGNED_AWAY: { icon: UserMinus, tone: 'bg-zinc-100 text-zinc-600' },
  CLIENT_CHANGED: { icon: ArrowRightLeft, tone: 'bg-violet-50 text-violet-700' },
  DEAL_WON: { icon: Trophy, tone: 'bg-emerald-50 text-emerald-700' },
  FOLLOW_UP_OVERDUE: { icon: AlarmClock, tone: 'bg-red-50 text-red-600' },
}

/** The bell: unread count, live arrivals over WebSocket, and a dropdown to read and jump to items. */
export function NotificationBell() {
  const { user } = useAuth()
  const navigate = useNavigate()
  const inbox = useData(() => api.get('/notifications?limit=30'), [])
  const [open, setOpen] = useState(false)
  const panel = useRef(null)

  useLiveTopic(`/topic/users/${user.id}/notifications`, (n) => {
    inbox.setData((d) => ({
      unread: (d?.unread ?? 0) + 1,
      items: [n, ...(d?.items ?? []).filter((x) => x.id !== n.id)].slice(0, 30),
    }))
  })

  useEffect(() => {
    if (!open) return undefined
    const close = (e) => panel.current && !panel.current.contains(e.target) && setOpen(false)
    const esc = (e) => e.key === 'Escape' && setOpen(false)
    document.addEventListener('mousedown', close)
    document.addEventListener('keydown', esc)
    return () => {
      document.removeEventListener('mousedown', close)
      document.removeEventListener('keydown', esc)
    }
  }, [open])

  const unread = inbox.data?.unread ?? 0
  const items = inbox.data?.items ?? []

  async function openItem(n) {
    if (!n.read) {
      inbox.setData((d) => ({ unread: Math.max(0, d.unread - 1), items: d.items.map((x) => (x.id === n.id ? { ...x, read: true } : x)) }))
      api.post(`/notifications/${n.id}/read`).catch(() => {})
    }
    setOpen(false)
    if (n.link) navigate(n.link)
  }

  async function readAll() {
    inbox.setData((d) => ({ unread: 0, items: d.items.map((x) => ({ ...x, read: true })) }))
    await api.post('/notifications/read-all')
  }

  return (
    <div className="relative" ref={panel}>
      <button
        type="button"
        onClick={() => setOpen((o) => !o)}
        className="relative rounded-lg p-2 text-zinc-500 transition hover:bg-zinc-100 hover:text-zinc-900"
        aria-label={`Notifications${unread ? `, ${unread} unread` : ''}`}
      >
        <Bell size={18} strokeWidth={1.75} />
        {unread > 0 && (
          <span className="absolute right-1 top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-red-500 px-1 text-[10px] font-semibold leading-none text-white ring-2 ring-white">
            {unread > 9 ? '9+' : unread}
          </span>
        )}
      </button>

      {open && (
        <div className="absolute right-0 top-11 z-40 w-[22rem] overflow-hidden rounded-xl border border-zinc-200 bg-white shadow-xl">
          <div className="flex items-center justify-between border-b border-zinc-100 px-4 py-3">
            <span className="text-sm font-semibold">Notifications</span>
            {unread > 0 && (
              <button type="button" onClick={readAll} className="inline-flex items-center gap-1 text-xs font-medium text-zinc-500 hover:text-zinc-900">
                <CheckCheck size={14} /> Mark all read
              </button>
            )}
          </div>
          <div className="max-h-[26rem] overflow-y-auto">
            {!items.length ? (
              <Empty icon={Bell}>You're all caught up</Empty>
            ) : (
              <ul className="divide-y divide-zinc-100">
                {items.map((n) => {
                  const { icon: Icon, tone } = TYPE[n.type] ?? TYPE.CLIENT_CHANGED
                  return (
                    <li key={n.id}>
                      <button type="button" onClick={() => openItem(n)} className={`flex w-full gap-3 px-4 py-3 text-left transition hover:bg-zinc-50 ${n.read ? '' : 'bg-sky-50/40'}`}>
                        <span className={`mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full ${tone}`}>
                          <Icon size={14} />
                        </span>
                        <span className="min-w-0 flex-1">
                          <span className={`block text-sm ${n.read ? 'text-zinc-700' : 'font-medium text-zinc-900'}`}>{n.title}</span>
                          {n.body && <span className="block truncate text-xs text-zinc-500">{n.body}</span>}
                          <span className="mt-0.5 block text-[11px] text-zinc-400">{timeAgo(n.createdAt)}</span>
                        </span>
                        {!n.read && <span className="mt-2 h-2 w-2 shrink-0 rounded-full bg-sky-500" aria-label="Unread" />}
                      </button>
                    </li>
                  )
                })}
              </ul>
            )}
          </div>
        </div>
      )}
    </div>
  )
}
