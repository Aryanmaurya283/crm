import { CalendarDays } from 'lucide-react'
import { useState } from 'react'
import { PRESETS, describeRange, matchPreset, presetRange } from '../lib/ranges'

/** Preset periods plus a custom from/to. Calls onChange({ from, to }) with yyyy-MM-dd strings. */
export function DateRangePicker({ value, onChange }) {
  const selected = matchPreset(value)
  const [custom, setCustom] = useState(selected === 'custom')

  return (
    <div className="flex flex-wrap items-center gap-2">
      <label className="relative">
        <CalendarDays size={15} className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-zinc-500" />
        <select
          className="input w-auto py-1.5 pl-8 pr-8 text-sm font-medium"
          value={custom ? 'custom' : selected}
          onChange={(e) => {
            if (e.target.value === 'custom') {
              setCustom(true)
            } else {
              setCustom(false)
              onChange(presetRange(e.target.value))
            }
          }}
          aria-label="Reporting period"
        >
          {PRESETS.map((p) => (
            <option key={p.key} value={p.key}>{p.label}</option>
          ))}
          <option value="custom">Custom range…</option>
        </select>
      </label>
      {custom ? (
        <span className="flex items-center gap-1.5 text-sm">
          <input type="date" className="input w-auto py-1.5" value={value.from} max={value.to}
                 onChange={(e) => e.target.value && onChange({ ...value, from: e.target.value })} aria-label="From" />
          <span className="text-zinc-400">to</span>
          <input type="date" className="input w-auto py-1.5" value={value.to} min={value.from}
                 onChange={(e) => e.target.value && onChange({ ...value, to: e.target.value })} aria-label="To" />
        </span>
      ) : (
        <span className="text-sm text-zinc-500">{describeRange(value)}</span>
      )}
    </div>
  )
}
