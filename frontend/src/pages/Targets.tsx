import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/http'
import { useLocale } from '../api/queries'
import type { Target } from '../api/types'
import { Button, Card, ErrorBox, PageHeader, Spinner } from '../components/ui'
import { parseMoney } from '../lib/format'
import { useAuth } from '../stores/auth'

function currentMonth(timezone: string): string {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: timezone, year: 'numeric', month: '2-digit' }).formatToParts(new Date())
  return `${parts.find((p) => p.type === 'year')!.value}-${parts.find((p) => p.type === 'month')!.value}`
}

/** Monthly targets: managers for their team, admins for anyone. Only an admin sets their own. */
export default function Targets() {
  const l = useLocale()
  const meId = useAuth((s) => s.me!.user.id)
  const isAdmin = useAuth((s) => s.can('VIEW_ALL_RECORDS'))
  const [month, setMonth] = useState(() => currentMonth(l.timezone))
  const targets = useQuery({ queryKey: ['targets', month], queryFn: () => api.get<Target[]>('/targets', { month }) })

  return (
    <div>
      <PageHeader title="Targets" subtitle="What each person aims to win this month."
        actions={<input type="month" className="input w-auto" value={month} onChange={(e) => setMonth(e.target.value)} />} />
      <Card bodyClassName="overflow-x-auto">
        {targets.isLoading ? <Spinner /> : (
          <table className="w-full text-sm">
            <thead className="text-left text-xs text-zinc-500">
              <tr>
                <th className="pb-2 font-medium">Person</th>
                <th className="pb-2 font-medium">Revenue target ({l.currency.trim()})</th>
                <th className="pb-2 font-medium">Deals to win</th>
                <th />
              </tr>
            </thead>
            <tbody className="divide-y divide-zinc-100">
              {(targets.data ?? []).map((t) => (
                <TargetRow key={`${t.userId}-${month}`} target={t} month={month} locked={t.userId === meId && !isAdmin} />
              ))}
            </tbody>
          </table>
        )}
      </Card>
    </div>
  )
}

function TargetRow({ target, month, locked }: { target: Target; month: string; locked: boolean }) {
  const client = useQueryClient()
  const [revenue, setRevenue] = useState(target.revenueMinor === null ? '' : String(target.revenueMinor / 100))
  const [deals, setDeals] = useState(target.dealsWon === null ? '' : String(target.dealsWon))
  const save = useMutation({
    mutationFn: () => api.put(`/targets/${target.userId}?month=${month}`, { revenueMinor: parseMoney(revenue) ?? 0, dealsWon: Number(deals || 0) }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['targets'] })
      void client.invalidateQueries({ queryKey: ['dashboard'] })
    },
  })
  const changed = revenue !== (target.revenueMinor === null ? '' : String(target.revenueMinor / 100))
    || deals !== (target.dealsWon === null ? '' : String(target.dealsWon))
  return (
    <tr>
      <td className="py-2.5 font-medium">{target.name}</td>
      <td className="py-2.5 pr-3"><input className="input w-40" inputMode="decimal" value={revenue} disabled={locked} onChange={(e) => setRevenue(e.target.value)} placeholder="25,00,000" /></td>
      <td className="py-2.5 pr-3"><input className="input w-24" type="number" min={0} value={deals} disabled={locked} onChange={(e) => setDeals(e.target.value)} /></td>
      <td className="py-2.5 text-right">
        {locked ? <span className="text-xs text-zinc-400">Set by an admin</span>
          : <Button size="sm" disabled={!changed || save.isPending || parseMoney(revenue || '0') === null} onClick={() => save.mutate()}>{save.isPending ? 'Saving…' : 'Save'}</Button>}
        <ErrorBox error={save.error} />
      </td>
    </tr>
  )
}
