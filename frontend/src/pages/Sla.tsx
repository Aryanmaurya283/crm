import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle, CheckCircle2, Clock, Hourglass, Plus, Timer, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale, useSettings } from '../api/queries'
import type { SlaKind, SlaPolicy, SlaReport, SlaStatus, SlaTimer } from '../api/types'
import { SlaBadge } from '../components/SlaBadge'
import { Button, Card, Empty, ErrorBox, HowItWorks, PageHeader, Spinner, StatTile } from '../components/ui'
import { useAuth } from '../stores/auth'
import { dateTime, untilDue } from '../lib/format'

/** Time limits for acting on deals: the rules, what is waiting or late now, and how the team did. */
export default function Sla() {
  const isAdmin = useAuth((s) => s.can('MANAGE_SETTINGS'))
  const [days, setDays] = useState(30)
  return (
    <div>
      <PageHeader title="SLA" subtitle="Time limits for acting on deals. Only working hours count."
        actions={
          <select className="input w-auto" value={days} onChange={(e) => setDays(Number(e.target.value))} aria-label="Period">
            <option value={7}>Last 7 days</option>
            <option value={30}>Last 30 days</option>
            <option value={90}>Last 90 days</option>
          </select>
        } />
      <HowItWorks id="sla" steps={[
        <>An admin sets a <b>time limit</b> for a stage, such as “a new Lead must get a first response within 2 working hours”.</>,
        <>When a deal enters that stage, its time starts. <b>Logging a call, meeting, email or note</b> (or moving the deal on, for a stage limit) stops it.</>,
        <>At 80% of the time the owner gets a <b>warning email</b>. If the limit passes, the owner and their manager are told, and it shows as <b>late</b> here.</>,
      ]} example="A lead is added at 10:00. Its owner must log a first call by 12:00. At 11:36 they are warned; at 12:00 it turns late and the manager is emailed." />
      <div className="space-y-6">
        {isAdmin ? <PolicyEditor /> : <PolicyList />}
        <Summary days={days} />
        <div className="grid gap-6 lg:grid-cols-[1.4fr_1fr]">
          <Waiting />
          <People days={days} />
        </div>
      </div>
    </div>
  )
}

function useReport(days: number) {
  return useQuery({ queryKey: ['sla', 'report', days], queryFn: () => api.get<SlaReport>('/sla/report', { days }), refetchInterval: 60_000 })
}

function Summary({ days }: { days: number }) {
  const report = useReport(days)
  const r = report.data
  if (!r) return report.isLoading ? <Spinner /> : <ErrorBox error={report.error} />
  return (
    <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
      <StatTile label="Late now" icon={AlertTriangle}
        value={<span className={r.breachedNow > 0 ? 'text-red-600' : ''}>{r.breachedNow}</span>}
        hint="past the time limit, nobody has acted yet" />
      <StatTile label="Waiting, still in time" value={r.running - r.breachedNow} hint="time limit not reached yet" icon={Hourglass} />
      <StatTile label="Done on time" value={r.met} hint={`in the last ${r.days} days`} icon={CheckCircle2} />
      <StatTile label="Done late" value={r.missed}
        hint={r.metPercent == null ? `in the last ${r.days} days` : `${r.metPercent}% were on time`} icon={Clock} />
    </div>
  )
}

const ACTION: Record<SlaKind, string> = {
  RESPONSE: 'log a first response',
  STAGE_TIME: 'move it to the next stage',
}

function Waiting() {
  const l = useLocale()
  const open = useQuery({ queryKey: ['sla', 'open'], queryFn: () => api.get<SlaTimer[]>('/sla/open'), refetchInterval: 60_000 })
  const order: SlaStatus[] = ['BREACHED', 'AT_RISK', 'ON_TRACK']
  const rows = [...(open.data ?? [])].sort((a, b) => order.indexOf(a.status) - order.indexOf(b.status))
  return (
    <Card title="Deals waiting for action" bodyClassName="p-0">
      {open.isLoading ? <Spinner /> : !rows.length ? <Empty icon={Timer}>Nothing is waiting. Deals appear here when they enter a stage with a time limit.</Empty> : (
        <ul className="divide-y divide-zinc-100">
          {rows.map((t) => (
            <li key={t.id} className="flex items-start gap-3 px-5 py-3 text-sm">
              <div className="min-w-0 flex-1">
                <Link to={`/deals/${t.dealId}`} className="font-medium hover:underline">{t.deal}</Link>
                {t.account && <span className="text-zinc-500"> · {t.account}</span>}
                <p className="text-xs text-zinc-600"><b className="font-medium">{t.owner}</b> must {ACTION[t.kind]}</p>
                <p className="text-xs text-zinc-500" title={dateTime(t.dueAt, l)}>
                  {t.status === 'BREACHED' ? 'Time limit passed' : 'Time limit'} {dateTime(t.dueAt, l)} ({untilDue(t.dueAt)})
                </p>
              </div>
              <SlaBadge status={t.status} />
            </li>
          ))}
        </ul>
      )}
      <ErrorBox error={open.error} />
    </Card>
  )
}

function People({ days }: { days: number }) {
  const report = useReport(days)
  const people = report.data?.people ?? []
  return (
    <Card title="By person" bodyClassName="p-0">
      {!people.length ? <Empty>Nothing in this period.</Empty> : (
        <table className="w-full text-sm">
          <thead className="text-left text-xs text-zinc-500">
            <tr>
              <th className="px-5 py-2 font-medium">Person</th>
              <th className="px-2 py-2 text-right font-medium">Late now</th>
              <th className="px-2 py-2 text-right font-medium">On time</th>
              <th className="px-2 py-2 text-right font-medium">Late</th>
              <th className="px-5 py-2 text-right font-medium" title="Average time to the first response, in working hours">Avg. reply</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-zinc-100">
            {people.map((p) => (
              <tr key={p.userId}>
                <td className="px-5 py-2">{p.name}</td>
                <td className={`px-2 py-2 text-right tabular-nums ${p.breachedNow > 0 ? 'font-medium text-red-600' : 'text-zinc-400'}`}>{p.breachedNow}</td>
                <td className="px-2 py-2 text-right tabular-nums">{p.met}</td>
                <td className="px-2 py-2 text-right tabular-nums">{p.missed}</td>
                <td className="px-5 py-2 text-right tabular-nums">{p.avgResponseMinutes == null ? '—' : workingTime(p.avgResponseMinutes)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <p className="border-t border-zinc-100 px-5 py-2 text-xs text-zinc-500">On time and Late count what was finished in the period.</p>
    </Card>
  )
}

function workingTime(minutes: number): string {
  return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${minutes % 60} min`
}

function usePolicies() {
  return useQuery({ queryKey: ['sla', 'policies'], queryFn: () => api.get<SlaPolicy[]>('/sla/policies') })
}

function PolicyList() {
  const policies = usePolicies()
  const active = policies.data?.filter((p) => p.active) ?? []
  return (
    <Card title="Time limits">
      {!active.length ? <p className="text-sm text-zinc-500">No time limits yet. An admin sets them up.</p> : (
        <ul className="space-y-1.5 text-sm">{active.map((p) => <li key={p.id}>{capitalise(p.label)}</li>)}</ul>
      )}
    </Card>
  )
}

function PolicyEditor() {
  const client = useQueryClient()
  const settings = useSettings()
  const policies = usePolicies()
  const openStages = (settings.data?.stages ?? []).filter((s) => s.kind === 'OPEN' && s.active)
  const [stageId, setStageId] = useState<number | ''>('')
  const [kind, setKind] = useState<SlaKind>('RESPONSE')
  const [hours, setHours] = useState('2')
  const [minutes, setMinutes] = useState('0')
  const target = Number(hours || 0) * 60 + Number(minutes || 0)
  const refresh = () => void client.invalidateQueries({ queryKey: ['sla'] })
  const create = useMutation({
    mutationFn: () => api.post<SlaPolicy>('/admin/sla/policies', { stageId: stageId || openStages[0]?.id, kind, targetMinutes: target }),
    onSuccess: refresh,
  })
  const toggle = useMutation({
    mutationFn: (p: SlaPolicy) => api.put<SlaPolicy>(`/admin/sla/policies/${p.id}`, { targetMinutes: p.targetMinutes, warnPercent: p.warnPercent, active: !p.active }),
    onSuccess: refresh,
  })
  const remove = useMutation({ mutationFn: (p: SlaPolicy) => api.delete(`/admin/sla/policies/${p.id}`), onSuccess: refresh })

  return (
    <Card title="Time limits">
      {policies.data?.length ? (
        <ul className="mb-4 divide-y divide-zinc-100 text-sm">
          {policies.data.map((p) => (
            <li key={p.id} className="flex items-center gap-3 py-2">
              <div className="min-w-0 flex-1">
                <p className={p.active ? 'font-medium' : 'text-zinc-400 line-through'}>{capitalise(p.label)}</p>
                <p className="text-xs text-zinc-500">{p.active ? `${p.running} ${p.running === 1 ? 'deal' : 'deals'} waiting now` : 'Switched off'}</p>
              </div>
              <label className="flex cursor-pointer items-center gap-2 text-xs text-zinc-600">
                <input type="checkbox" className="h-4 w-4 accent-zinc-900" checked={p.active} onChange={() => toggle.mutate(p)} disabled={toggle.isPending} />
                {p.active ? 'On' : 'Off'}
              </label>
              <button type="button" className="rounded p-1 text-zinc-400 hover:bg-zinc-100 hover:text-red-600" aria-label={`Delete: ${p.label}`}
                onClick={() => { if (confirm('Delete this time limit and its history? Switching it off keeps the history.')) remove.mutate(p) }}>
                <Trash2 size={14} />
              </button>
            </li>
          ))}
        </ul>
      ) : <p className="mb-4 text-sm text-zinc-500">No time limits yet. Add your first one below.</p>}

      <div className="rounded-lg bg-zinc-50 p-3">
        <p className="mb-2 text-sm font-medium">Add a time limit</p>
        <div className="flex flex-wrap items-center gap-2 text-sm">
          <span>When a deal is in</span>
          <select className="input w-auto" value={stageId || openStages[0]?.id || ''} onChange={(e) => setStageId(Number(e.target.value))} aria-label="Stage">
            {openStages.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
          </select>
          <span>, its owner must</span>
          <select className="input w-auto" value={kind} onChange={(e) => setKind(e.target.value as SlaKind)} aria-label="What must happen">
            <option value="RESPONSE">log a first response (call, meeting, email or note)</option>
            <option value="STAGE_TIME">move it to the next stage</option>
          </select>
          <span>within</span>
          <input type="number" min={0} className="input w-16" value={hours} onChange={(e) => setHours(e.target.value)} aria-label="Hours" />
          <span>hours</span>
          <input type="number" min={0} max={59} className="input w-16" value={minutes} onChange={(e) => setMinutes(e.target.value)} aria-label="Minutes" />
          <span>minutes.</span>
          <Button onClick={() => create.mutate()} disabled={create.isPending || target < 1 || !openStages.length}><Plus size={14} /> Add</Button>
        </div>
        <p className="mt-2 text-xs text-zinc-500">Working hours only (set under Email). The owner is warned at 80% of the time; if it is missed, their manager is told too.</p>
      </div>
      <ErrorBox error={create.error ?? toggle.error ?? remove.error} />
    </Card>
  )
}

function capitalise(s: string) {
  return s.charAt(0).toUpperCase() + s.slice(1)
}
