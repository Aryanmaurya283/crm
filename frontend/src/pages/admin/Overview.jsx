import { Activity, Download, IndianRupee, Trophy, UserPlus, Wallet } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ActivityChart, RevenueChart, TypeBreakdown } from '../../components/charts'
import { DateRangePicker } from '../../components/DateRangePicker'
import { EventFeed } from '../../components/EventFeed'
import { TargetCard } from '../../components/Progress'
import { SourceReport } from '../../components/SourceReport'
import { Button, Card, ErrorBox, LiveIndicator, PageHeader, Spinner, StatTile } from '../../components/ui'
import { api, qs } from '../../lib/api'
import { downloadFile } from '../../lib/files'
import { ACTIVITY_LABEL, money, moneyShort } from '../../lib/format'
import { useData, useDebounced } from '../../lib/useData'
import { useLiveFeed } from '../../lib/useLiveFeed'
import { useRange } from '../../lib/useRange'
import { Leaderboard } from './Leaderboard'

export default function Overview() {
  const [range, setRange] = useRange()
  const team = useData(() => api.get(`/admin/team${qs(range)}`), [range.from, range.to])
  const refreshStats = useDebounced(team.reload, 800)
  const feed = useLiveFeed({ limit: 25, onEvent: refreshStats })
  const [exportError, setExportError] = useState(null)

  const header = (
    <PageHeader
      title="Team overview"
      subtitle={team.data ? `${team.data.marketingPersons} active marketing persons` : ' '}
      actions={
        <>
          <DateRangePicker value={range} onChange={setRange} />
          <Button
            variant="secondary"
            onClick={() => downloadFile(`/admin/reports/activities.csv${qs(range)}`, 'activities.csv').catch(setExportError)}
            title="Every logged call, meeting, email and note in this period"
          >
            <Download size={15} /> Activity report
          </Button>
          <LiveIndicator />
        </>
      }
    />
  )

  if (team.loading && !team.data) return <>{header}<Spinner /></>
  if (team.error) return <>{header}<ErrorBox error={team.error} /></>
  const t = team.data
  const p = t.period

  return (
    <>
      {header}
      <ErrorBox error={exportError} />

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-5">
        <StatTile label="Revenue won" icon={IndianRupee} value={moneyShort(p.revenue)} hint={money(p.revenue)} />
        <StatTile label="Deals won" icon={Trophy} value={p.conversions} hint="in this period" />
        <StatTile label="New leads" icon={UserPlus} value={p.newClients} hint="added in this period" />
        <StatTile label="Activities" icon={Activity} value={p.activities} hint="calls, meetings, emails, notes" />
        <StatTile label="Open pipeline" icon={Wallet} value={moneyShort(t.pipeline.pipelineValue)} hint={`${t.pipeline.leads} leads · ${t.pipeline.prospects} prospects now`} />
      </div>

      <div className="mt-6 grid gap-6 xl:grid-cols-3">
        <div className="space-y-6 xl:col-span-2">
          <Card title="Leaderboard" bodyClassName="overflow-x-auto" actions={<Link to="/admin/team" className="text-xs link">Team &amp; targets</Link>}>
            <Leaderboard rows={t.leaderboard} />
          </Card>
          <div className="grid gap-6 md:grid-cols-2">
            <Card title="Team target">
              <TargetCard target={t.target} />
            </Card>
            <Card title="Lead sources" bodyClassName="overflow-x-auto p-5">
              <SourceReport rows={t.sources} />
            </Card>
          </div>
          <Card title="Activities in this period">
            <ActivityChart data={t.periodActivity} />
          </Card>
          <div className="grid gap-6 md:grid-cols-2">
            <Card title="Revenue won per month (12 months)">
              <RevenueChart data={t.monthlyRevenue} height={200} />
            </Card>
            <Card title="Activity mix (30 days)">
              <TypeBreakdown byType={t.activity.byType30Days} labels={ACTIVITY_LABEL} />
              <div className="mt-5 grid grid-cols-2 gap-3 border-t border-zinc-100 pt-4 text-sm">
                <div>
                  <div className="text-xs text-zinc-500">Open follow-ups</div>
                  <div className="text-lg font-semibold tabular-nums">{t.openFollowUps}</div>
                </div>
                <div>
                  <div className="text-xs text-zinc-500">Overdue</div>
                  <div className={`text-lg font-semibold tabular-nums ${t.overdueFollowUps ? 'text-red-600' : ''}`}>{t.overdueFollowUps}</div>
                </div>
              </div>
            </Card>
          </div>
        </div>

        <Card
          title="Live activity"
          className="xl:sticky xl:top-20 xl:self-start"
          actions={<Link to="/admin/live" className="text-xs link">Full feed</Link>}
          bodyClassName="max-h-[75vh] overflow-y-auto px-4"
        >
          <ErrorBox error={feed.error} />
          <EventFeed events={feed.data} freshIds={feed.freshIds} linkUsers />
        </Card>
      </div>
    </>
  )
}
