import { useState } from 'react'
import { FollowUpList } from '../components/FollowUpList'
import { Card, ErrorBox, PageHeader, Spinner } from '../components/ui'
import { api, qs } from '../lib/api'
import { useAuth } from '../lib/auth'
import { useLiveTopic } from '../lib/live'
import { useData, useDebounced } from '../lib/useData'

export default function FollowUps() {
  const { user, isAdmin } = useAuth()
  const [userId, setUserId] = useState('')
  const followUps = useData(() => api.get(`/follow-ups${qs({ userId })}`), [userId])
  const team = useData(() => (isAdmin ? api.get('/users') : Promise.resolve([])), [isAdmin])
  const refresh = useDebounced(followUps.reload, 400)
  useLiveTopic(isAdmin ? '/topic/admin/events' : `/topic/users/${user.id}/events`, refresh)

  const endOfToday = new Date()
  endOfToday.setHours(23, 59, 59, 999)
  const all = followUps.data || []
  const overdue = all.filter((f) => f.overdue)
  const today = all.filter((f) => !f.overdue && new Date(f.dueAt) <= endOfToday)
  const upcoming = all.filter((f) => new Date(f.dueAt) > endOfToday)

  return (
    <>
      <PageHeader
        title="Follow-ups"
        subtitle={`${all.length} open · ${overdue.length} overdue`}
        actions={
          isAdmin && (
            <select className="input w-52" value={userId} onChange={(e) => setUserId(e.target.value)}>
              <option value="">Everyone</option>
              {(team.data || []).filter((u) => u.role === 'MARKETING').map((u) => (
                <option key={u.id} value={u.id}>{u.name}</option>
              ))}
            </select>
          )
        }
      />
      <ErrorBox error={followUps.error} />
      {followUps.loading ? (
        <Spinner />
      ) : (
        <div className="grid gap-6 lg:grid-cols-3">
          <Section title={`Overdue (${overdue.length})`} items={overdue} onChange={refresh} showOwner={isAdmin} empty="Nothing overdue" />
          <Section title={`Today (${today.length})`} items={today} onChange={refresh} showOwner={isAdmin} empty="Nothing else due today" />
          <Section title={`Upcoming (${upcoming.length})`} items={upcoming} onChange={refresh} showOwner={isAdmin} empty="Nothing scheduled" />
        </div>
      )}
    </>
  )
}

function Section({ title, ...props }) {
  return (
    <Card title={title} bodyClassName="px-5 py-1">
      <FollowUpList {...props} />
    </Card>
  )
}
