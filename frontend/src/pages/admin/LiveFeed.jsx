import { useState } from 'react'
import { EventFeed } from '../../components/EventFeed'
import { Button, Card, ErrorBox, LiveIndicator, PageHeader, Spinner } from '../../components/ui'
import { api } from '../../lib/api'
import { useData } from '../../lib/useData'
import { useLiveFeed } from '../../lib/useLiveFeed'

const TYPE_FILTERS = {
  '': 'All activity',
  ACTIVITY_LOGGED: 'Calls, meetings, emails & notes',
  STAGE_CHANGED: 'Stage changes',
  CLIENT_CREATED: 'New clients',
  DEAL_UPDATED: 'Deal value changes',
  FOLLOW_UP: 'Follow-ups',
  USER_LOGIN: 'Logins',
}

function matchesType(event, type) {
  if (!type) return true
  if (type === 'FOLLOW_UP') return event.type.startsWith('FOLLOW_UP')
  return event.type === type
}

export default function LiveFeed() {
  const [userId, setUserId] = useState('')
  const [type, setType] = useState('')
  const team = useData(() => api.get('/users'), [])
  const feed = useLiveFeed({
    userId,
    limit: 50,
    filter: (e) => !userId || String(e.actorId) === userId,
  })
  const shown = (feed.data || []).filter((e) => matchesType(e, type))

  return (
    <>
      <PageHeader
        title="Live activity"
        subtitle="Everything your team does, as it happens"
        actions={
          <>
            <LiveIndicator />
            <select className="input w-48" value={userId} onChange={(e) => setUserId(e.target.value)}>
              <option value="">Everyone</option>
              {(team.data || []).map((u) => (
                <option key={u.id} value={u.id}>{u.name}</option>
              ))}
            </select>
            <select className="input w-60" value={type} onChange={(e) => setType(e.target.value)}>
              {Object.entries(TYPE_FILTERS).map(([value, label]) => (
                <option key={value} value={value}>{label}</option>
              ))}
            </select>
          </>
        }
      />
      <ErrorBox error={feed.error} />
      <Card bodyClassName="px-4">
        {feed.loading ? (
          <Spinner />
        ) : (
          <>
            <EventFeed events={shown} freshIds={feed.freshIds} linkUsers empty="No matching activity" />
            <LoadOlder feed={feed} />
          </>
        )}
      </Card>
    </>
  )
}

function LoadOlder({ feed }) {
  if (!feed.hasMore) return null
  return (
    <div className="border-t border-zinc-100 py-3 text-center">
      <Button variant="secondary" size="sm" onClick={feed.loadOlder} disabled={feed.loadingOlder}>
        {feed.loadingOlder ? 'Loading…' : 'Load older activity'}
      </Button>
    </div>
  )
}
