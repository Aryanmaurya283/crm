import { ArrowLeft } from 'lucide-react'
import { Link, useParams } from 'react-router-dom'
import { ActivityChart, RevenueChart, TypeBreakdown } from '../../components/charts'
import { DateRangePicker } from '../../components/DateRangePicker'
import { EventFeed } from '../../components/EventFeed'
import { FollowUpList } from '../../components/FollowUpList'
import { PeriodTiles } from '../../components/PeriodTiles'
import { TargetCard } from '../../components/Progress'
import { SourceReport } from '../../components/SourceReport'
import { Avatar, Card, Empty, ErrorBox, LiveIndicator, PageHeader, Spinner, StageBadge } from '../../components/ui'
import { api, qs } from '../../lib/api'
import { ACTIVITY_LABEL, money, timeAgo } from '../../lib/format'
import { useData, useDebounced } from '../../lib/useData'
import { useLiveFeed } from '../../lib/useLiveFeed'
import { useRange } from '../../lib/useRange'

/** Everything about one marketing person: numbers, charts, clients, follow-ups and a live log. */
export default function Member() {
  const { id } = useParams()
  const [range, setRange] = useRange()
  const stats = useData(() => api.get(`/admin/users/${id}/stats${qs(range)}`), [id, range.from, range.to])
  const clients = useData(() => api.get(`/clients?ownerId=${id}`), [id])
  const followUps = useData(() => api.get(`/follow-ups?userId=${id}`), [id])

  const refresh = useDebounced(() => {
    stats.reload()
    clients.reload()
    followUps.reload()
  }, 800)
  const feed = useLiveFeed({
    userId: id,
    limit: 50,
    filter: (e) => String(e.actorId) === id,
    onEvent: (e) => String(e.actorId) === id && refresh(),
  })

  if (stats.loading && !stats.data) return <Spinner />
  if (stats.error) return <ErrorBox error={stats.error} />
  const s = stats.data

  return (
    <>
      <Link to="/admin/team" className="mb-3 inline-flex items-center gap-1 text-sm text-zinc-500 hover:text-zinc-900"><ArrowLeft size={14} /> Team</Link>
      <PageHeader
        title={
          <span className="flex items-center gap-3">
            <Avatar name={s.name} size="h-10 w-10 text-sm" />
            {s.name}
            {!s.active && <span className="rounded-full bg-zinc-100 px-2 py-0.5 text-xs font-medium text-zinc-500">Deactivated</span>}
          </span>
        }
        subtitle={`${s.email} · last active ${timeAgo(s.lastActiveAt)}`}
        actions={<><DateRangePicker value={range} onChange={setRange} /><LiveIndicator /></>}
      />

      <PeriodTiles stats={s} />

      <div className="mt-6 grid gap-6 xl:grid-cols-3">
        <div className="space-y-6 xl:col-span-2">
          <div className="grid gap-6 md:grid-cols-2">
            <Card title="Monthly target">
              <TargetCard target={s.target} />
            </Card>
            <Card title="Lead sources" bodyClassName="overflow-x-auto p-5">
              <SourceReport rows={s.sources} />
            </Card>
            <Card title="Activities in this period" className="md:col-span-2">
              <ActivityChart data={s.periodActivity} height={200} />
            </Card>
            <Card title="Revenue won per month">
              <RevenueChart data={s.monthlyRevenue} height={200} />
            </Card>
            <Card title="Activity mix (30 days)">
              <TypeBreakdown byType={s.activity.byType30Days} labels={ACTIVITY_LABEL} />
            </Card>
          </div>

          <Card title={`Clients (${clients.data?.length ?? 0})`} bodyClassName="overflow-x-auto">
            {!clients.data?.length ? (
              <Empty>No clients assigned</Empty>
            ) : (
              <table className="w-full text-left text-sm">
                <tbody className="divide-y divide-zinc-100">
                  {clients.data.map((c) => (
                    <tr key={c.id} className="hover:bg-zinc-50">
                      <td className="px-4 py-2">
                        <Link to={`/clients/${c.id}`} className="font-medium hover:text-zinc-600">{c.name}</Link>
                        {c.company && <span className="ml-2 text-xs text-zinc-500">{c.company}</span>}
                      </td>
                      <td className="px-4 py-2"><StageBadge stage={c.stage} /></td>
                      <td className="px-4 py-2 text-right tabular-nums">{money(c.stage === 'CLIENT' ? c.closedValue : c.expectedValue)}</td>
                      <td className="whitespace-nowrap px-4 py-2 text-right text-zinc-500">{timeAgo(c.updatedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </Card>

          <Card title={`Open follow-ups (${s.openFollowUps}) · ${s.overdueFollowUps} overdue`} bodyClassName="px-5 py-1">
            <FollowUpList items={followUps.data} onChange={refresh} empty="No open follow-ups" />
          </Card>
        </div>

        <Card title="Activity log" className="xl:sticky xl:top-20 xl:self-start" bodyClassName="max-h-[80vh] overflow-y-auto px-4">
          <EventFeed events={feed.data} freshIds={feed.freshIds} showActor={false} />
        </Card>
      </div>
    </>
  )
}
