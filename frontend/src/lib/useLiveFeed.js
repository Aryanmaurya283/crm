import { useState } from 'react'
import { api, qs } from './api'
import { useLiveTopic } from './live'
import { useData } from './useData'

/**
 * Recent events from the API, with new ones from the admin live topic prepended as they happen.
 * loadOlder() fetches the next page using the last loaded event as a keyset cursor.
 * filter(event) decides which live events belong in this feed.
 */
export function useLiveFeed({ userId, limit = 50, filter = () => true, onEvent } = {}) {
  const feed = useData(() => api.get(`/events${qs({ userId, limit })}`), [userId, limit])
  const [freshIds, setFreshIds] = useState(() => new Set())
  const [loadingOlder, setLoadingOlder] = useState(false)
  // Which feed (by userId) has been paged to the end; switching person makes "load older" available again
  const [exhaustedFor, setExhaustedFor] = useState(null)
  const exhausted = exhaustedFor === String(userId ?? '')

  useLiveTopic('/topic/admin/events', (event) => {
    onEvent?.(event)
    if (!filter(event)) return
    feed.setData((list) => (list?.some((e) => e.id === event.id) ? list : [event, ...(list || [])]))
    setFreshIds((ids) => new Set(ids).add(event.id))
  })

  async function loadOlder() {
    const last = feed.data?.at(-1)
    if (!last) return
    setLoadingOlder(true)
    try {
      const older = await api.get(`/events${qs({ userId, limit, beforeTime: last.createdAt, beforeId: last.id })}`)
      feed.setData((list) => [...list, ...older.filter((e) => !list.some((x) => x.id === e.id))])
      if (older.length < limit) setExhaustedFor(String(userId ?? ''))
    } finally {
      setLoadingOlder(false)
    }
  }

  const hasMore = !exhausted && (feed.data?.length ?? 0) >= limit
  return { ...feed, freshIds, loadOlder, loadingOlder, hasMore }
}
