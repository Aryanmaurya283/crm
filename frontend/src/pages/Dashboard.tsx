import { useQuery } from '@tanstack/react-query'
import { AlarmClock, IndianRupee, Phone, Trophy } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale } from '../api/queries'
import type { Dashboard as DashboardData, DashboardRow, Page, Task } from '../api/types'
import { TaskRows } from '../components/Tasks'
import { Card, Empty, ErrorBox, PageHeader, Spinner, StatTile } from '../components/ui'
import { money, moneyShort } from '../lib/format'
import { useAuth } from '../stores/auth'
import { FeedList } from './LiveFeed'

function thisMonth(timezone: string): string {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: timezone, year: 'numeric', month: '2-digit' }).formatToParts(new Date())
  return `${parts.find((p) => p.type === 'year')!.value}-${parts.find((p) => p.type === 'month')!.value}`
}

export default function Dashboard() {
  const l = useLocale()
  const me = useAuth((s) => s.me!)
  const seesTeam = useAuth((s) => s.can('VIEW_TEAM_REPORTS'))
  const [month, setMonth] = useState(() => thisMonth(l.timezone))
  const dashboard = useQuery({ queryKey: ['dashboard', month], queryFn: () => api.get<DashboardData>('/dashboard', { month }) })
  const today = useQuery({
    queryKey: ['tasks', 'TODAY', 'mine'],
    queryFn: () => api.get<Page<Task>>('/tasks', { view: 'TODAY', assigneeId: me.user.id, limit: 10 }),
  })

  const d = dashboard.data
  const mine = d?.people.find((p) => p.userId === me.user.id)
  const headline = seesTeam ? d?.team : mine

  return (
    <div>
      <PageHeader
        title={`Hello, ${me.user.name.split(' ')[0]}`}
        subtitle={seesTeam ? 'How your team is doing this month.' : 'How your month is going.'}
        actions={<input type="month" className="input w-auto" value={month} onChange={(e) => setMonth(e.target.value)} />}
      />
      <ErrorBox error={dashboard.error} />
      {!d || !headline ? <Spinner /> : (
        <>
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <StatTile label="Won" icon={Trophy} value={moneyShort(headline.wonMinor, l)}
              hint={headline.targetRevenueMinor ? `${percent(headline.wonMinor, headline.targetRevenueMinor)}% of ${moneyShort(headline.targetRevenueMinor, l)} target` : `${headline.dealsWon} deals`} />
            <StatTile label="Open pipeline" icon={IndianRupee} value={moneyShort(headline.pipelineMinor, l)}
              hint={`${headline.openDeals} deals · weighted ${moneyShort(headline.weightedPipelineMinor, l)}`} />
            <StatTile label="Calls & meetings" icon={Phone} value={headline.calls + headline.meetings}
              hint={`${headline.calls} calls · ${headline.meetings} meetings · ${headline.emails} emails`} />
            <StatTile label="Overdue follow-ups" icon={AlarmClock} value={headline.followUpsOverdue}
              hint={`${headline.followUpsDone} completed this month`} />
          </div>

          <div className="mt-6 grid gap-6 lg:grid-cols-[1.4fr_1fr]">
            {seesTeam ? <TeamTable rows={d.people} /> : (
              <Card title="Due today">
                {today.isLoading ? <Spinner /> : today.data?.items.length ? <TaskRows tasks={today.data.items} /> : <Empty>Nothing due today.</Empty>}
              </Card>
            )}
            {seesTeam ? (
              <Card title="Live activity" actions={<Link className="link text-xs" to="/live">See all</Link>} bodyClassName="p-0">
                <FeedList compact />
              </Card>
            ) : (
              <Card title="This month">
                <dl className="grid grid-cols-2 gap-4 text-sm">
                  <Stat label="Deals won" value={`${headline.dealsWon}${headline.targetDealsWon ? ` / ${headline.targetDealsWon}` : ''}`} />
                  <Stat label="Deals lost" value={headline.dealsLost} />
                  <Stat label="New deals" value={headline.dealsCreated} />
                  <Stat label="Won value" value={money(headline.wonMinor, l)} />
                </dl>
              </Card>
            )}
          </div>
          {seesTeam && (
            <Card title="My follow-ups due today" className="mt-6">
              {today.data?.items.length ? <TaskRows tasks={today.data.items} /> : <Empty>Nothing due today.</Empty>}
            </Card>
          )}
        </>
      )}
    </div>
  )
}

function TeamTable({ rows }: { rows: DashboardRow[] }) {
  const l = useLocale()
  const sorted = [...rows].sort((a, b) => b.wonMinor - a.wonMinor)
  return (
    <Card title="Team" bodyClassName="overflow-x-auto">
      <table className="w-full text-sm">
        <thead className="text-left text-xs text-zinc-500">
          <tr>
            <th className="pb-2 font-medium">Person</th>
            <th className="pb-2 text-right font-medium">Won</th>
            <th className="pb-2 font-medium">vs target</th>
            <th className="pb-2 text-right font-medium">Calls</th>
            <th className="pb-2 text-right font-medium">Overdue</th>
          </tr>
        </thead>
        <tbody className="divide-y divide-zinc-100">
          {sorted.map((r) => {
            const pct = r.targetRevenueMinor ? percent(r.wonMinor, r.targetRevenueMinor) : null
            return (
              <tr key={r.userId}>
                <td className="py-2.5 font-medium">{r.name}</td>
                <td className="py-2.5 text-right tabular-nums">{moneyShort(r.wonMinor, l)}</td>
                <td className="w-40 py-2.5 pl-4">
                  {pct === null ? <span className="text-xs text-zinc-400">No target</span> : (
                    <div className="flex items-center gap-2">
                      <div className="h-1.5 flex-1 rounded-full bg-zinc-100">
                        <div className="h-1.5 rounded-full bg-client" style={{ width: `${Math.min(100, pct)}%` }} />
                      </div>
                      <span className="w-9 text-right text-xs tabular-nums text-zinc-600">{pct}%</span>
                    </div>
                  )}
                </td>
                <td className="py-2.5 text-right tabular-nums">{r.calls}</td>
                <td className={`py-2.5 text-right tabular-nums ${r.followUpsOverdue ? 'font-medium text-red-600' : ''}`}>{r.followUpsOverdue}</td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </Card>
  )
}

function Stat({ label, value }: { label: string; value: string | number }) {
  return (
    <div>
      <dt className="text-xs text-zinc-500">{label}</dt>
      <dd className="mt-0.5 text-lg font-semibold tabular-nums">{value}</dd>
    </div>
  )
}

function percent(value: number, of: number): number {
  return of > 0 ? Math.round((value / of) * 100) : 0
}
