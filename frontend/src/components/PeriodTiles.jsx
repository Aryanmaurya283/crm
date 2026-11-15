import { Activity, IndianRupee, Trophy, UserPlus, Wallet } from 'lucide-react'
import { money, moneyShort } from '../lib/format'
import { StatTile } from './ui'

/** The headline numbers for one person in the chosen period, plus their open pipeline right now. */
export function PeriodTiles({ stats }) {
  const p = stats.period
  const pipe = stats.pipeline
  return (
    <div className="grid grid-cols-2 gap-3 lg:grid-cols-5">
      <StatTile label="Revenue won" icon={IndianRupee} value={moneyShort(p.revenue)} hint={money(p.revenue)} />
      <StatTile label="Deals won" icon={Trophy} value={p.conversions} hint={`${pipe.conversionRate}% conversion overall`} />
      <StatTile label="New leads" icon={UserPlus} value={p.newClients} hint="added in this period" />
      <StatTile label="Activities" icon={Activity} value={p.activities} hint={`${stats.activity.today} today`} />
      <StatTile label="Open pipeline" icon={Wallet} value={moneyShort(pipe.pipelineValue)} hint={`${pipe.leads} leads · ${pipe.prospects} prospects now`} />
    </div>
  )
}
