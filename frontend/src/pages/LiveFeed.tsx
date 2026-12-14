import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale } from '../api/queries'
import type { FeedItem, Page } from '../api/types'
import { Avatar, Card, Empty, LiveIndicator, LoadMore, PageHeader, Spinner } from '../components/ui'
import { ago, dateTime } from '../lib/format'
import { onLiveItem, useLive } from '../stores/live'

export default function LiveFeed() {
  return (
    <div>
      <PageHeader title="Live activity" subtitle="What your team is doing, as it happens." actions={<LiveIndicator />} />
      <Card bodyClassName="p-0"><FeedList /></Card>
    </div>
  )
}

const LINKS: Record<string, string> = { ACCOUNT: '/accounts/', CONTACT: '/contacts/', DEAL: '/deals/' }

/**
 * History from the API, with items pushed over the WebSocket shown on top as they arrive. Data
 * screens refresh when something relevant happens, so a manager's dashboard moves on its own.
 */
export function FeedList({ compact = false }: { compact?: boolean }) {
  const l = useLocale()
  const client = useQueryClient()
  const pushed = useLive((s) => s.items)
  const history = useInfiniteQuery({
    queryKey: ['feed'],
    queryFn: ({ pageParam }) => api.get<Page<FeedItem>>('/feed', { cursor: pageParam, limit: compact ? 8 : 30 }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  })

  useEffect(() => onLiveItem((item) => {
    const kind = item.entityType
    if (kind === 'DEAL') {
      void client.invalidateQueries({ queryKey: ['deals'] })
      void client.invalidateQueries({ queryKey: ['board'] })
    }
    if (kind === 'TASK') void client.invalidateQueries({ queryKey: ['tasks'] })
    void client.invalidateQueries({ queryKey: ['dashboard'] })
  }), [client])

  const older = history.data?.pages.flatMap((p) => p.items) ?? []
  const seen = new Set(older.map((i) => i.id))
  const items = [...pushed.filter((i) => !seen.has(i.id)), ...older].slice(0, compact ? 8 : undefined)
  const fresh = new Set(pushed.map((i) => i.id))

  if (history.isLoading) return <Spinner />
  if (items.length === 0) return <Empty>No activity yet.</Empty>
  return (
    <>
      <ul className="divide-y divide-zinc-100">
        {items.map((item) => {
          const href = item.entityType && item.entityId && LINKS[item.entityType] ? LINKS[item.entityType] + item.entityId : null
          return (
            <li key={item.id} className={`flex gap-3 px-5 py-3 ${fresh.has(item.id) ? 'flash-in' : ''}`}>
              <Avatar name={item.actorName ?? 'System'} size="h-7 w-7 text-[10px]" />
              <div className="min-w-0 flex-1">
                <p className="text-sm text-zinc-800">{href && !item.type.endsWith('DELETED') ? <Link to={href} className="hover:underline">{item.summary}</Link> : item.summary}</p>
                <p className="text-xs text-zinc-500" title={dateTime(item.at, l)}>{ago(item.at)}</p>
              </div>
            </li>
          )
        })}
      </ul>
      {!compact && <LoadMore hasMore={!!history.hasNextPage} loading={history.isFetchingNextPage} onClick={() => void history.fetchNextPage()} />}
    </>
  )
}
