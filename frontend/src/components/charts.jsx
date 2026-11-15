import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { money, moneyShort } from '../lib/format'

const AXIS = { fontSize: 11, fill: '#71717a' }
const SERIES = 'var(--color-series)'

function ChartTooltip({ active, payload, label, format }) {
  if (!active || !payload?.length) return null
  return (
    <div className="rounded-lg border border-zinc-200 bg-white px-3 py-2 text-xs shadow-md">
      <div className="font-medium text-zinc-700">{label}</div>
      {payload.map((p) => (
        <div key={p.dataKey} className="mt-0.5 flex items-center gap-1.5 text-zinc-600">
          <span className="h-2 w-2 rounded-sm" style={{ background: SERIES }} />
          {p.name}: <span className="font-semibold tabular-nums text-zinc-900">{format(p.value, p.payload)}</span>
        </div>
      ))}
    </div>
  )
}

/** Single-series bar chart over time. One series, so the card title names it and no legend is drawn. */
function TimeBars({ data, dataKey, name, format, tickFormat, height = 220 }) {
  return (
    <ResponsiveContainer width="100%" height={height}>
      <BarChart data={data} margin={{ top: 8, right: 4, bottom: 0, left: -12 }} barCategoryGap="28%">
        <CartesianGrid vertical={false} stroke="#e4e4e7" />
        <XAxis dataKey="label" tick={AXIS} tickLine={false} axisLine={{ stroke: '#d4d4d8' }} interval="preserveStartEnd" minTickGap={8} />
        <YAxis tick={AXIS} tickLine={false} axisLine={false} allowDecimals={false} tickFormatter={tickFormat} width={56} />
        <Tooltip cursor={{ fill: '#f4f4f5' }} content={<ChartTooltip format={format} />} />
        <Bar dataKey={dataKey} name={name} fill={SERIES} radius={[4, 4, 0, 0]} maxBarSize={28} />
      </BarChart>
    </ResponsiveContainer>
  )
}

export function ActivityChart({ data, height }) {
  return <TimeBars data={data} dataKey="count" name="Activities" format={(v) => v} height={height} />
}

export function RevenueChart({ data, height }) {
  return (
    <TimeBars
      data={data}
      dataKey="revenue"
      name="Revenue won"
      height={height}
      tickFormat={moneyShort}
      format={(v, row) => `${money(v)} · ${row.conversions} won`}
    />
  )
}

/** Horizontal share bars for activity types; each row is text-labelled, so one hue suffices. */
export function TypeBreakdown({ byType, labels }) {
  const entries = Object.entries(byType || {})
  const max = Math.max(1, ...entries.map(([, v]) => v))
  return (
    <ul className="space-y-2.5">
      {entries.map(([type, count]) => (
        <li key={type} className="grid grid-cols-[72px_1fr_32px] items-center gap-2 text-sm">
          <span className="text-zinc-600">{labels[type]}</span>
          <span className="h-2 rounded-full bg-zinc-100">
            <span className="block h-2 rounded-full" style={{ width: `${(count / max) * 100}%`, background: SERIES }} />
          </span>
          <span className="text-right font-medium tabular-nums">{count}</span>
        </li>
      ))}
    </ul>
  )
}
