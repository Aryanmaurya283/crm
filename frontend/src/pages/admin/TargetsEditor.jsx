import { Check, Target } from 'lucide-react'
import { useState } from 'react'
import { ProgressBar } from '../../components/Progress'
import { Avatar, Button, Card, Empty, ErrorBox, Spinner } from '../../components/ui'
import { api, qs } from '../../lib/api'
import { moneyShort } from '../../lib/format'
import { monthName } from '../../lib/ranges'
import { useData } from '../../lib/useData'

const thisMonth = () => new Date().toISOString().slice(0, 7)

/** Set each marketing person's revenue and won-deals target for a month, with live progress. */
export function TargetsEditor({ onSaved }) {
  const [month, setMonth] = useState(thisMonth)
  const rows = useData(() => api.get(`/admin/targets${qs({ month })}`), [month])

  return (
    <Card
      title={<span className="inline-flex items-center gap-2"><Target size={16} /> Monthly targets: {monthName(month)}</span>}
      className="mb-6"
      actions={<input type="month" className="input w-auto py-1 text-sm" value={month} onChange={(e) => e.target.value && setMonth(e.target.value)} aria-label="Month" />}
      bodyClassName="overflow-x-auto"
    >
      <ErrorBox error={rows.error} />
      {rows.loading ? (
        <Spinner />
      ) : !rows.data?.length ? (
        <Empty>Add a marketing person first</Empty>
      ) : (
        <table className="w-full whitespace-nowrap text-left text-sm">
          <thead className="border-b border-zinc-200 text-xs text-zinc-500">
            <tr>
              <th className="px-4 py-2.5 font-medium">Marketing person</th>
              <th className="px-4 py-2.5 font-medium">Revenue target (₹)</th>
              <th className="px-4 py-2.5 font-medium">Deals target</th>
              <th className="px-4 py-2.5 font-medium">Revenue progress</th>
              <th className="px-4 py-2.5 font-medium">Deals progress</th>
              <th className="px-4 py-2.5" />
            </tr>
          </thead>
          <tbody className="divide-y divide-zinc-100">
            {rows.data.map((row) => (
              <TargetRow key={`${month}-${row.userId}`} row={row} month={month} onSaved={(saved) => {
                rows.setData((list) => list.map((r) => (r.userId === saved.userId ? saved : r)))
                onSaved?.()
              }} />
            ))}
          </tbody>
        </table>
      )}
    </Card>
  )
}

function TargetRow({ row, month, onSaved }) {
  const [revenue, setRevenue] = useState(String(Number(row.progress.revenueTarget) || ''))
  const [deals, setDeals] = useState(String(row.progress.conversionsTarget || ''))
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState(null)
  const [savedFlash, setSavedFlash] = useState(false)
  const dirty = Number(revenue || 0) !== Number(row.progress.revenueTarget) || Number(deals || 0) !== row.progress.conversionsTarget

  async function save() {
    setSaving(true)
    setError(null)
    try {
      const saved = await api.put(`/admin/targets/${row.userId}`, {
        month,
        revenueTarget: Number(revenue || 0),
        conversionsTarget: Number(deals || 0),
      })
      onSaved(saved)
      setSavedFlash(true)
      setTimeout(() => setSavedFlash(false), 1500)
    } catch (e) {
      setError(e)
    } finally {
      setSaving(false)
    }
  }

  return (
    <tr className={row.active ? '' : 'opacity-50'}>
      <td className="px-4 py-2.5">
        <span className="flex items-center gap-2 font-medium">
          <Avatar name={row.name} size="h-7 w-7 text-[10px]" /> {row.name}
        </span>
        {error && <span className="mt-1 block text-xs text-red-600">{error.message}</span>}
      </td>
      <td className="px-4 py-2.5">
        <input className="input w-36 py-1.5" type="number" min="0" step="1000" placeholder="0" value={revenue}
               onChange={(e) => setRevenue(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && dirty && save()} aria-label={`Revenue target for ${row.name}`} />
      </td>
      <td className="px-4 py-2.5">
        <input className="input w-24 py-1.5" type="number" min="0" step="1" placeholder="0" value={deals}
               onChange={(e) => setDeals(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && dirty && save()} aria-label={`Deals target for ${row.name}`} />
      </td>
      <td className="px-4 py-2.5">
        <ProgressBar value={row.progress.revenueAchieved} target={row.progress.revenueTarget} format={moneyShort} compact />
      </td>
      <td className="px-4 py-2.5">
        <ProgressBar value={row.progress.conversionsAchieved} target={row.progress.conversionsTarget} compact />
      </td>
      <td className="px-4 py-2.5 text-right">
        {savedFlash ? (
          <span className="inline-flex items-center gap-1 text-xs font-medium text-emerald-700"><Check size={14} /> Saved</span>
        ) : (
          <Button size="sm" variant={dirty ? 'primary' : 'secondary'} disabled={!dirty || saving} onClick={save}>
            {saving ? 'Saving…' : 'Save'}
          </Button>
        )}
      </td>
    </tr>
  )
}
