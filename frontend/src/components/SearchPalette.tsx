import { useQuery } from '@tanstack/react-query'
import { Building2, Contact, Handshake, Search } from 'lucide-react'
import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api } from '../api/http'
import type { SearchHit, SearchResults } from '../api/types'

/** Ctrl+K: finds accounts, contacts and deals as you type (server-side trigram search). */
export function SearchPalette({ onClose }: { onClose: () => void }) {
  const [q, setQ] = useState('')
  const [debounced, setDebounced] = useState('')
  const navigate = useNavigate()

  useEffect(() => {
    const t = setTimeout(() => setDebounced(q.trim()), 200)
    return () => clearTimeout(t)
  }, [q])
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  const { data, isFetching } = useQuery({
    queryKey: ['search', debounced],
    queryFn: () => api.get<SearchResults>('/search', { q: debounced }),
    enabled: debounced.length >= 2,
  })

  const go = (path: string) => {
    onClose()
    navigate(path)
  }
  const groups: { label: string; icon: typeof Building2; hits: SearchHit[]; path: string }[] = [
    { label: 'Accounts', icon: Building2, hits: data?.accounts ?? [], path: '/accounts/' },
    { label: 'Contacts', icon: Contact, hits: data?.contacts ?? [], path: '/contacts/' },
    { label: 'Deals', icon: Handshake, hits: data?.deals ?? [], path: '/deals/' },
  ]
  const empty = data && groups.every((g) => g.hits.length === 0)

  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center bg-zinc-950/40 p-4 pt-[12vh] backdrop-blur-[2px]" onMouseDown={onClose}>
      <div className="w-full max-w-xl overflow-hidden rounded-xl bg-white shadow-2xl ring-1 ring-zinc-900/5" onMouseDown={(e) => e.stopPropagation()}>
        <div className="flex items-center gap-2 border-b border-zinc-100 px-4">
          <Search size={16} className="text-zinc-400" />
          <input autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder="Name, email, phone or deal title…"
            className="w-full py-3.5 text-sm outline-none" />
          {isFetching && <span className="h-4 w-4 animate-spin rounded-full border-2 border-zinc-300 border-t-zinc-900" />}
        </div>
        <div className="max-h-[50vh] overflow-y-auto p-2">
          {debounced.length < 2 && <p className="px-3 py-6 text-center text-sm text-zinc-400">Type at least 2 characters.</p>}
          {empty && <p className="px-3 py-6 text-center text-sm text-zinc-400">Nothing found.</p>}
          {groups.filter((g) => g.hits.length > 0).map(({ label, icon: Icon, hits, path }) => (
            <div key={label} className="mb-1">
              <div className="px-3 pb-1 pt-2 text-[11px] font-medium uppercase tracking-wider text-zinc-400">{label}</div>
              {hits.map((h) => (
                <button key={h.id} type="button" onClick={() => go(path + h.id)}
                  className="flex w-full items-center gap-3 rounded-lg px-3 py-2 text-left text-sm hover:bg-zinc-100">
                  <Icon size={15} className="text-zinc-400" />
                  <span className="font-medium">{h.label}</span>
                  {h.detail && <span className="truncate text-zinc-500">{h.detail}</span>}
                </button>
              ))}
            </div>
          ))}
        </div>
      </div>
    </div>
  )
}
