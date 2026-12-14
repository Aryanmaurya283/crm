import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { Plus } from 'lucide-react'
import { useState } from 'react'
import { Navigate, useParams, useSearchParams } from 'react-router-dom'
import { api } from '../api/http'
import { useUserNames } from '../api/queries'
import type { Page, Task } from '../api/types'
import { TaskForm, TaskRows } from '../components/Tasks'
import { Button, Card, Empty, ErrorBox, LoadMore, PageHeader, Spinner } from '../components/ui'
import { useAuth } from '../stores/auth'

const VIEWS = [
  { id: 'TODAY', label: 'Today' },
  { id: 'OVERDUE', label: 'Overdue' },
  { id: 'UPCOMING', label: 'Upcoming' },
  { id: 'OPEN', label: 'All open' },
  { id: 'DONE', label: 'Done' },
] as const
type View = (typeof VIEWS)[number]['id']

export default function FollowUps() {
  const me = useAuth((s) => s.me!)
  const seesOthers = useAuth((s) => s.can('VIEW_TEAM_RECORDS') || s.can('VIEW_ALL_RECORDS'))
  const names = useUserNames()
  const [params] = useSearchParams()
  const [view, setView] = useState<View>(() => VIEWS.find((v) => v.id === params.get('view'))?.id ?? 'TODAY')
  const [assigneeId, setAssigneeId] = useState<number | ''>(me.user.id)
  const [adding, setAdding] = useState(false)

  const query = useInfiniteQuery({
    queryKey: ['tasks', view, 'list', assigneeId],
    queryFn: ({ pageParam }) => api.get<Page<Task>>('/tasks', { view, assigneeId, cursor: pageParam }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  })
  const rows = query.data?.pages.flatMap((p) => p.items) ?? []

  return (
    <div>
      <PageHeader
        title="Follow-ups"
        subtitle="The assignee is emailed when a follow-up becomes overdue, then reminded every hour until it is done."
        actions={<Button onClick={() => setAdding(true)}><Plus size={15} /> New follow-up</Button>}
      />
      <div className="mb-4 flex flex-wrap items-center gap-2">
        <div className="flex rounded-lg bg-zinc-100 p-0.5">
          {VIEWS.map((v) => (
            <button key={v.id} type="button" onClick={() => setView(v.id)}
              className={`rounded-md px-3 py-1.5 text-sm font-medium transition ${view === v.id ? 'bg-white shadow-xs' : 'text-zinc-600 hover:text-zinc-900'}`}>
              {v.label}
            </button>
          ))}
        </div>
        {seesOthers && (
          <select className="input w-48" value={assigneeId} onChange={(e) => setAssigneeId(e.target.value ? Number(e.target.value) : '')}>
            <option value="">Everyone I can see</option>
            {[...names].map(([id, name]) => <option key={id} value={id}>{name}</option>)}
          </select>
        )}
      </div>
      <ErrorBox error={query.error} />
      <Card>
        {query.isLoading ? <Spinner /> : rows.length === 0 ? <Empty>Nothing here.</Empty> : <TaskRows tasks={rows} />}
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </Card>
      {adding && <TaskForm onClose={() => setAdding(false)} />}
    </div>
  )
}

/**
 * Target of the link in an overdue email (/tasks/:id): opens the record the follow-up is about, where
 * it is listed with its history; a follow-up about nothing in particular opens the Overdue list.
 */
export function OpenTask() {
  const id = Number(useParams().id)
  const task = useQuery({ queryKey: ['tasks', 'one', id], queryFn: () => api.get<Task>(`/tasks/${id}`), retry: false })
  if (task.isLoading) return <Spinner />
  const t = task.data
  const to = !t ? '/follow-ups?view=OVERDUE'
    : t.dealId ? `/deals/${t.dealId}`
    : t.contactId ? `/contacts/${t.contactId}`
    : t.accountId ? `/accounts/${t.accountId}`
    : `/follow-ups?view=${t.status === 'DONE' ? 'DONE' : t.status === 'OVERDUE' ? 'OVERDUE' : 'OPEN'}`
  return <Navigate to={to} replace />
}
