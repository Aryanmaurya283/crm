import { Link } from 'react-router-dom'
import { ActivityChart, TypeBreakdown } from '../components/charts'
import { DateRangePicker } from '../components/DateRangePicker'
import { EventFeed } from '../components/EventFeed'
import { FollowUpList } from '../components/FollowUpList'
import { PeriodTiles } from '../components/PeriodTiles'
import { TargetCard } from '../components/Progress'
import { SourceReport } from '../components/SourceReport'
import { Card, ErrorBox, PageHeader, Spinner } from '../components/ui'
import { api, qs } from '../lib/api'
import { useAuth } from '../lib/auth'
import { ACTIVITY_LABEL } from '../lib/format'
import { useLiveTopic } from '../lib/live'
import { useData, useDebounced } from '../lib/useData'
import { useRange } from '../lib/useRange'

/** Home for a marketing person: their numbers, target, what's due, and what they've done. */
export default function Dashboard() {
  const { user } = useAuth()
  const [range, setRange] = useRange()
  const stats = useData(() => api.get(`/stats/me${qs(range)}`), [range.from, range.to])
  const followUps = useData(() => api.get('/follow-ups'), [])
  const events = useData(() => api.get('/events?limit=15'), [])

  const refresh = useDebounced(() => {
    stats.reload()
    followUps.reload()
    events.reload()
  })
  // Changes an admin makes to my clients
  useLiveTopic(`/topic/users/${user.id}/events`, refresh)

  const header = (
    <PageHeader
      title={`Hello, ${user.name.split(' ')[0]}`}
      subtitle="Here's how your pipeline is doing"
      actions={<DateRangePicker value={range} onChange={setRange} />}
    />
  )
  if (stats.loading && !stats.data) return <>{header}<Spinner /></>
  if (stats.error) return <>{header}<ErrorBox error={stats.error} /></>
  const s = stats.data
  const p = s.pipeline
  const endOfToday = new Date()
  endOfToday.setHours(23, 59, 59, 999)
  const dueNow = (followUps.data || []).filter((f) => new Date(f.dueAt) <= endOfToday)

  return (
    <>
      {header}
      <PeriodTiles stats={s} />

      <div className="mt-3 grid grid-cols-3 gap-3">
        <StageCount label="Leads" count={p.leads} />
        <StageCount label="Prospects" count={p.prospects} />
        <StageCount label="Clients" count={p.clients} />
      </div>

      <div className="mt-6 grid gap-6 lg:grid-cols-3">
        <Card
          title={`Due today & overdue (${dueNow.length})`}
          className="lg:col-span-2"
          actions={<Link to="/follow-ups" className="text-xs link">All follow-ups</Link>}
          bodyClassName="px-5 py-2"
        >
          <FollowUpList items={dueNow} onChange={refresh} empty="Nothing due. Nice work!" />
        </Card>
        <Card title="My target">
          <TargetCard target={s.target} />
        </Card>
        <Card title="Activities in this period" className="lg:col-span-2">
          <ActivityChart data={s.periodActivity} />
        </Card>
        <Card title="Activity mix (30 days)">
          <TypeBreakdown byType={s.activity.byType30Days} labels={ACTIVITY_LABEL} />
        </Card>
        <Card title="Where my leads came from" className="lg:col-span-2" bodyClassName="overflow-x-auto p-5">
          <SourceReport rows={s.sources} />
        </Card>
        <Card title="My recent activity" bodyClassName="max-h-80 overflow-y-auto px-4">
          <EventFeed events={events.data} />
        </Card>
      </div>
    </>
  )
}

function StageCount({ label, count }) {
  return (
    <Link to="/pipeline" className="rounded-xl border border-zinc-200/80 bg-white px-4 py-3 shadow-xs transition hover:border-zinc-400">
      <div className="text-xs text-zinc-500">{label}</div>
      <div className="text-xl font-semibold tabular-nums">{count}</div>
    </Link>
  )
}
