import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { Mail, MessageSquare, Phone, Users } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { api } from '../api/http'
import { useLocale, useUserNames } from '../api/queries'
import type { Activity, ActivityType, Page } from '../api/types'
import { dateTime, fromLocalInput } from '../lib/format'
import { Button, Card, Empty, ErrorBox, LoadMore, Spinner } from './ui'

const TYPES: { type: ActivityType; label: string; icon: typeof Phone }[] = [
  { type: 'CALL', label: 'Call', icon: Phone },
  { type: 'MEETING', label: 'Meeting', icon: Users },
  { type: 'EMAIL', label: 'Email', icon: Mail },
  { type: 'NOTE', label: 'Note', icon: MessageSquare },
]

export type RecordRef = { accountId?: number; contactId?: number; dealId?: number }

/** A record's history (everything logged on it, by anyone), with a form to log something new. */
export function Timeline({ record }: { record: RecordRef }) {
  const l = useLocale()
  const names = useUserNames()
  const query = useInfiniteQuery({
    queryKey: ['activities', record],
    queryFn: ({ pageParam }) => api.get<Page<Activity>>('/activities', { ...record, cursor: pageParam, limit: 20 }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  })
  const items = query.data?.pages.flatMap((p) => p.items) ?? []

  return (
    <Card title="Activity">
      <LogActivity record={record} />
      <div className="mt-5">
        {query.isLoading ? <Spinner /> : items.length === 0 ? <Empty>Nothing logged yet.</Empty> : (
          <ol className="space-y-4">
            {items.map((a) => {
              const Icon = TYPES.find((t) => t.type === a.type)!.icon
              return (
                <li key={a.id} className="flex gap-3">
                  <span className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-zinc-100 text-zinc-500">
                    <Icon size={14} />
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="text-xs text-zinc-500">
                      <span className="font-medium text-zinc-700">{names.get(a.userId) ?? 'Someone'}</span>
                      {' · '}{dateTime(a.occurredAt, l)}
                      {a.durationMin ? ` · ${a.durationMin} min` : ''}
                      {a.dealTitle && !record.dealId ? ` · ${a.dealTitle}` : ''}
                    </div>
                    <p className="mt-0.5 whitespace-pre-wrap text-sm text-zinc-800">{a.body}</p>
                  </div>
                </li>
              )
            })}
          </ol>
        )}
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </div>
    </Card>
  )
}

function LogActivity({ record }: { record: RecordRef }) {
  const l = useLocale()
  const client = useQueryClient()
  const [type, setType] = useState<ActivityType>('CALL')
  const [body, setBody] = useState('')
  const [when, setWhen] = useState('')
  const [minutes, setMinutes] = useState('')
  const log = useMutation({
    mutationFn: () => api.post('/activities', {
      ...record,
      type,
      body,
      occurredAt: when ? fromLocalInput(when, l.timezone) : undefined,
      durationMin: minutes ? Number(minutes) : undefined,
    }),
    onSuccess: () => {
      setBody('')
      setWhen('')
      setMinutes('')
      void client.invalidateQueries({ queryKey: ['activities'] })
      void client.invalidateQueries({ queryKey: ['dashboard'] })
    },
  })

  const submit = (e: FormEvent) => {
    e.preventDefault()
    log.mutate()
  }

  return (
    <form onSubmit={submit} className="space-y-2">
      <div className="flex gap-1">
        {TYPES.map((t) => (
          <button key={t.type} type="button" onClick={() => setType(t.type)}
            className={`inline-flex items-center gap-1.5 rounded-md px-2.5 py-1 text-xs font-medium transition ${
              type === t.type ? 'bg-zinc-900 text-white' : 'text-zinc-600 hover:bg-zinc-100'}`}>
            <t.icon size={13} /> {t.label}
          </button>
        ))}
      </div>
      <textarea className="input min-h-[70px]" value={body} onChange={(e) => setBody(e.target.value)} required
        placeholder={type === 'NOTE' ? 'Write a note…' : 'What happened? What was agreed?'} />
      <div className="flex flex-wrap items-center gap-2">
        <input type="datetime-local" className="input w-auto" value={when}
          onChange={(e) => setWhen(e.target.value)} title="When it happened (default: now)" />
        {type !== 'NOTE' && (
          <input type="number" min={0} max={1440} className="input w-28" placeholder="Minutes" value={minutes} onChange={(e) => setMinutes(e.target.value)} />
        )}
        <Button type="submit" size="sm" className="ml-auto" disabled={log.isPending || !body.trim()}>
          {log.isPending ? 'Saving…' : 'Log'}
        </Button>
      </div>
      <ErrorBox error={log.error} />
    </form>
  )
}
