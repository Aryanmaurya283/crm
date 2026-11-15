import { Link } from 'react-router-dom'
import { ProgressBar } from '../../components/Progress'
import { Avatar, Empty } from '../../components/ui'
import { money, moneyShort, timeAgo } from '../../lib/format'

/** Marketing persons ranked by revenue won in the selected period (server order). */
export function Leaderboard({ rows }) {
  if (!rows?.length) return <Empty>No marketing persons yet. Add one from the Team page.</Empty>
  return (
    <table className="w-full whitespace-nowrap text-left text-sm">
      <thead className="border-b border-zinc-200 text-xs text-zinc-500">
        <tr>
          <th className="px-3 py-2.5 font-medium">Marketing person</th>
          <th className="px-3 py-2.5 text-right font-medium">Revenue</th>
          <th className="px-3 py-2.5 text-right font-medium">Won</th>
          <th className="px-3 py-2.5 text-right font-medium">New leads</th>
          <th className="px-3 py-2.5 text-right font-medium">Activities</th>
          <th className="px-3 py-2.5 font-medium">Monthly target</th>
        </tr>
      </thead>
      <tbody className="divide-y divide-zinc-100">
        {rows.map((r) => (
          <tr key={r.userId} className={`hover:bg-zinc-50 ${r.active ? '' : 'opacity-50'}`}>
            <td className="px-3 py-2.5">
              <Link to={`/admin/team/${r.userId}`} className="flex items-center gap-2.5 hover:text-zinc-600">
                <Avatar name={r.name} size="h-8 w-8 text-[11px]" />
                <span>
                  <span className="block font-medium">{r.name}{!r.active && <span className="ml-1 text-xs font-normal text-zinc-500">(inactive)</span>}</span>
                  <span className="block text-xs text-zinc-500">Active {timeAgo(r.lastActiveAt)}</span>
                </span>
              </Link>
            </td>
            <td className="px-3 py-2.5 text-right font-semibold tabular-nums" title={money(r.period.revenue)}>{moneyShort(r.period.revenue)}</td>
            <td className="px-3 py-2.5 text-right tabular-nums">{r.period.conversions}</td>
            <td className="px-3 py-2.5 text-right tabular-nums text-zinc-600">{r.period.newClients}</td>
            <td className="px-3 py-2.5 text-right tabular-nums">
              {r.period.activities}
              {r.activitiesToday > 0 && (
                <span className="ml-1.5 rounded bg-emerald-50 px-1 text-[11px] font-medium text-emerald-700" title="Activities today">+{r.activitiesToday}</span>
              )}
            </td>
            <td className="px-3 py-2.5">
              <ProgressBar value={r.target?.revenueAchieved} target={r.target?.revenueTarget} format={moneyShort} compact />
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
