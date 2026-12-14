import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { Download, Plus, Upload } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, download } from '../api/http'
import { useLocale, useUserNames } from '../api/queries'
import type { Account, Page } from '../api/types'
import { AccountForm } from '../components/Forms'
import { ImportDialog } from '../components/ImportDialog'
import { Button, Card, Empty, ErrorBox, LoadMore, PageHeader, Spinner } from '../components/ui'
import { ago, date } from '../lib/format'
import { useAuth } from '../stores/auth'

export default function Accounts() {
  const l = useLocale()
  const names = useUserNames()
  const can = useAuth((s) => s.can)
  const [q, setQ] = useState('')
  const [search, setSearch] = useState('')
  const [filter, setFilter] = useState<'all' | 'clients' | 'prospects' | 'deleted'>('all')
  const [creating, setCreating] = useState(false)
  const [importing, setImporting] = useState(false)
  const client = useQueryClient()

  useEffect(() => {
    const t = setTimeout(() => setSearch(q.trim()), 250)
    return () => clearTimeout(t)
  }, [q])

  const query = useInfiniteQuery({
    queryKey: ['accounts', 'list', search, filter],
    queryFn: ({ pageParam }) => api.get<Page<Account>>('/accounts', {
      q: search,
      client: filter === 'clients' ? true : filter === 'prospects' ? false : undefined,
      deleted: filter === 'deleted' || undefined,
      cursor: pageParam,
    }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  })
  const restore = useMutation({
    mutationFn: (id: number) => api.post(`/accounts/${id}/restore`),
    onSuccess: () => void client.invalidateQueries({ queryKey: ['accounts'] }),
  })
  const rows = query.data?.pages.flatMap((p) => p.items) ?? []

  return (
    <div>
      <PageHeader
        title="Accounts"
        subtitle="Companies you sell to. A company becomes a client when its first deal is won."
        actions={
          <>
            {can('IMPORT_DATA') && <Button variant="secondary" onClick={() => setImporting(true)}><Upload size={14} /> Import contacts</Button>}
            {can('EXPORT_DATA') && <Button variant="secondary" onClick={() => void download('/exports/accounts')}><Download size={14} /> Export</Button>}
            <Button onClick={() => setCreating(true)}><Plus size={15} /> New account</Button>
          </>
        }
      />
      <div className="mb-4 flex flex-wrap gap-2">
        <input className="input w-72" placeholder="Search name or domain…" value={q} onChange={(e) => setQ(e.target.value)} />
        <select className="input w-44" value={filter} onChange={(e) => setFilter(e.target.value as typeof filter)}>
          <option value="all">All accounts</option>
          <option value="clients">Clients</option>
          <option value="prospects">Not yet clients</option>
          <option value="deleted">Recycle bin</option>
        </select>
      </div>
      <ErrorBox error={query.error ?? restore.error} />
      <Card bodyClassName="overflow-x-auto">
        {query.isLoading ? <Spinner /> : rows.length === 0 ? <Empty>No accounts found.</Empty> : (
          <table className="w-full text-sm">
            <thead className="text-left text-xs text-zinc-500">
              <tr>
                <th className="pb-2 font-medium">Company</th>
                <th className="pb-2 font-medium">Industry · City</th>
                <th className="pb-2 font-medium">Owner</th>
                <th className="pb-2 font-medium">Status</th>
                <th className="pb-2 text-right font-medium">Updated</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-zinc-100">
              {rows.map((a) => (
                <tr key={a.id}>
                  <td className="py-2.5">
                    {a.deletedAt ? <span className="font-medium text-zinc-500">{a.name}</span> : <Link className="font-medium hover:underline" to={`/accounts/${a.id}`}>{a.name}</Link>}
                    {a.domain && <div className="text-xs text-zinc-500">{a.domain}</div>}
                  </td>
                  <td className="py-2.5 text-zinc-600">{[a.industry, a.city].filter(Boolean).join(' · ') || '—'}</td>
                  <td className="py-2.5 text-zinc-600">{names.get(a.ownerId)}</td>
                  <td className="py-2.5">
                    {a.deletedAt ? <Button size="sm" variant="secondary" onClick={() => restore.mutate(a.id)}>Restore</Button>
                      : a.customerSince ? <span className="rounded-full bg-client/10 px-2 py-0.5 text-xs font-medium text-[#0f7a53]">Client since {date(a.customerSince, l)}</span>
                      : <span className="text-xs text-zinc-500">Prospect</span>}
                  </td>
                  <td className="py-2.5 text-right text-xs text-zinc-500">{ago(a.updatedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </Card>
      {creating && <AccountForm onClose={() => setCreating(false)} />}
      {importing && <ImportDialog onClose={() => setImporting(false)} />}
    </div>
  )
}
