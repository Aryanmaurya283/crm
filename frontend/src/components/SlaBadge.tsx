import type { SlaStatus } from '../api/types'

const STATUS: Record<SlaStatus, { label: string; style: string }> = {
  ON_TRACK: { label: 'On track', style: 'bg-emerald-50 text-emerald-700 ring-emerald-200' },
  AT_RISK: { label: 'At risk', style: 'bg-amber-50 text-amber-800 ring-amber-200' },
  BREACHED: { label: 'Late', style: 'bg-red-50 text-red-700 ring-red-200' },
  MET: { label: 'Met', style: 'bg-emerald-50 text-emerald-700 ring-emerald-200' },
  MISSED: { label: 'Missed', style: 'bg-red-50 text-red-700 ring-red-200' },
  CANCELLED: { label: 'Cancelled', style: 'bg-zinc-50 text-zinc-500 ring-zinc-200' },
}

export function SlaBadge({ status }: { status: SlaStatus }) {
  const s = STATUS[status]
  return <span className={`inline-flex shrink-0 items-center rounded-full px-2 py-0.5 text-xs font-medium ring-1 ${s.style}`}>{s.label}</span>
}
