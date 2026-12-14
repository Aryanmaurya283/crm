import { useInfiniteQuery } from '@tanstack/react-query'
import { Download, Plus } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, download } from '../api/http'
import { useUserNames } from '../api/queries'
import type { Contact, Page } from '../api/types'
import { ContactForm } from '../components/Forms'
import { Button, Card, Empty, ErrorBox, LoadMore, PageHeader, Spinner } from '../components/ui'
import { useAuth } from '../stores/auth'

export default function Contacts() {
  const names = useUserNames()
  const canExport = useAuth((s) => s.can('EXPORT_DATA'))
  const [q, setQ] = useState('')
  const [search, setSearch] = useState('')
  const [creating, setCreating] = useState(false)

  useEffect(() => {
    const t = setTimeout(() => setSearch(q.trim()), 250)
    return () => clearTimeout(t)
  }, [q])

  // A query that looks like a phone number searches by phone, matched however it was typed
  const isPhone = /^[+\d][\d\s\-()]{5,}$/.test(search)
  const query = useInfiniteQuery({
    queryKey: ['contacts', 'list', search],
    queryFn: ({ pageParam }) => api.get<Page<Contact>>('/contacts', { q: isPhone ? undefined : search, phone: isPhone ? search : undefined, cursor: pageParam }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  })
  const rows = query.data?.pages.flatMap((p) => p.items) ?? []

  return (
    <div>
      <PageHeader
        title="Contacts"
        subtitle="People at your accounts, and individual customers."
        actions={
          <>
            {canExport && <Button variant="secondary" onClick={() => void download('/exports/contacts')}><Download size={14} /> Export</Button>}
            <Button onClick={() => setCreating(true)}><Plus size={15} /> New contact</Button>
          </>
        }
      />
      <input className="input mb-4 w-80" placeholder="Search name, exact email, or phone…" value={q} onChange={(e) => setQ(e.target.value)} />
      <ErrorBox error={query.error} />
      <Card bodyClassName="overflow-x-auto">
        {query.isLoading ? <Spinner /> : rows.length === 0 ? <Empty>No contacts found.</Empty> : (
          <table className="w-full text-sm">
            <thead className="text-left text-xs text-zinc-500">
              <tr>
                <th className="pb-2 font-medium">Name</th>
                <th className="pb-2 font-medium">Company</th>
                <th className="pb-2 font-medium">Email · Phone</th>
                <th className="pb-2 font-medium">Owner</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-zinc-100">
              {rows.map((c) => (
                <tr key={c.id}>
                  <td className="py-2.5">
                    <Link className="font-medium hover:underline" to={`/contacts/${c.id}`}>{c.fullName}</Link>
                    {c.jobTitle && <div className="text-xs text-zinc-500">{c.jobTitle}</div>}
                  </td>
                  <td className="py-2.5">{c.accountId ? <Link className="link" to={`/accounts/${c.accountId}`}>{c.accountName}</Link> : <span className="text-zinc-400">Individual</span>}</td>
                  <td className="py-2.5 text-zinc-600">{[c.email, c.phone].filter(Boolean).join(' · ') || '—'}</td>
                  <td className="py-2.5 text-zinc-600">{names.get(c.ownerId)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </Card>
      {creating && <ContactForm onClose={() => setCreating(false)} />}
    </div>
  )
}
