import { money, moneyShort, SOURCE_LABEL } from '../lib/format'
import { Empty } from './ui'

/**
 * Lead quality by source for clients added in the period: how many, how many were won, and what
 * they are worth. A table, because exact numbers matter more here than shape.
 */
export function SourceReport({ rows }) {
  if (!rows?.length) return <Empty>No leads were added in this period</Empty>
  const maxLeads = Math.max(...rows.map((r) => r.leads))
  return (
    <table className="w-full whitespace-nowrap text-left text-sm">
      <thead className="text-xs text-zinc-500">
        <tr>
          <th className="pb-2 font-medium">Source</th>
          <th className="pb-2 font-medium">Leads</th>
          <th className="pb-2 text-right font-medium">Won</th>
          <th className="pb-2 text-right font-medium">Conv.</th>
          <th className="pb-2 text-right font-medium">Revenue</th>
        </tr>
      </thead>
      <tbody className="divide-y divide-zinc-100">
        {rows.map((r) => (
          <tr key={r.source}>
            <td className="py-2 pr-3 font-medium text-zinc-800">{SOURCE_LABEL[r.source] ?? r.source}</td>
            <td className="py-2 pr-3">
              <span className="flex items-center gap-2">
                <span className="h-1.5 w-20 rounded-full bg-zinc-100">
                  <span className="block h-1.5 rounded-full bg-[var(--color-series)]" style={{ width: `${(r.leads / maxLeads) * 100}%` }} />
                </span>
                <span className="tabular-nums">{r.leads}</span>
              </span>
            </td>
            <td className="py-2 text-right tabular-nums">{r.won}</td>
            <td className="py-2 text-right tabular-nums text-zinc-600">{r.conversionRate}%</td>
            <td className="py-2 text-right font-medium tabular-nums" title={money(r.revenue)}>{moneyShort(r.revenue)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
