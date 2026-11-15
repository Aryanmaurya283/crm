import { monthName } from '../lib/ranges'
import { money, moneyShort } from '../lib/format'

/** A labelled progress bar; turns green once the target is met. */
export function ProgressBar({ value, target, format = (v) => v, compact }) {
  if (!Number(target)) {
    return <span className="text-xs text-zinc-400">No target</span>
  }
  const pct = Math.round((Number(value) / Number(target)) * 100)
  const done = pct >= 100
  return (
    <div className={compact ? 'min-w-28' : ''}>
      <div className="flex items-baseline justify-between gap-2 text-xs">
        <span className="font-medium tabular-nums text-zinc-900">{format(value)}</span>
        <span className="tabular-nums text-zinc-500">
          {pct}% of {format(target)}
        </span>
      </div>
      <div className="mt-1 h-1.5 overflow-hidden rounded-full bg-zinc-100" role="progressbar" aria-valuenow={pct} aria-valuemin={0} aria-valuemax={100}>
        <div className={`h-full rounded-full ${done ? 'bg-emerald-500' : 'bg-zinc-900'}`} style={{ width: `${Math.min(pct, 100)}%` }} />
      </div>
    </div>
  )
}

/** Revenue and won-deal targets for a month. */
export function TargetCard({ target, title }) {
  if (!target) return null
  const none = !Number(target.revenueTarget) && !Number(target.conversionsTarget)
  return (
    <div className="space-y-4">
      <div className="text-sm font-medium text-zinc-900">{title ?? `${monthName(target.month)} target`}</div>
      {none ? (
        <p className="text-sm text-zinc-500">No target set for this month yet.</p>
      ) : (
        <>
          <div>
            <div className="mb-1 text-xs text-zinc-500">Revenue</div>
            <ProgressBar value={target.revenueAchieved} target={target.revenueTarget} format={moneyShort} />
          </div>
          <div>
            <div className="mb-1 text-xs text-zinc-500">Deals won</div>
            <ProgressBar value={target.conversionsAchieved} target={target.conversionsTarget} />
          </div>
          {Number(target.revenueTarget) > Number(target.revenueAchieved) && (
            <p className="text-xs text-zinc-500">{money(Number(target.revenueTarget) - Number(target.revenueAchieved))} to go</p>
          )}
        </>
      )}
    </div>
  )
}
