import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft, Pencil, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale, useSettings, useUserNames } from '../api/queries'
import type { Deal, SlaTimer, Stage } from '../api/types'
import { DealForm } from '../components/Forms'
import { LostDialog } from '../components/LostDialog'
import { RecordTasks } from '../components/Tasks'
import { Timeline } from '../components/Timeline'
import { Button, Card, ErrorBox, PageHeader, Spinner, StageBadge } from '../components/ui'
import { date, dateTime, money, untilDue } from '../lib/format'
import { SlaBadge } from '../components/SlaBadge'

interface StageChange {
  fromStageId: number | null
  toStageId: number
  changedBy: number
  changedAt: string
}

export default function DealDetail() {
  const id = Number(useParams().id)
  const l = useLocale()
  const names = useUserNames()
  const navigate = useNavigate()
  const client = useQueryClient()
  const settings = useSettings()
  const [editing, setEditing] = useState(false)
  const [losing, setLosing] = useState<Stage | null>(null)
  const deal = useQuery({ queryKey: ['deals', id], queryFn: () => api.get<Deal>(`/deals/${id}`) })
  const history = useQuery({ queryKey: ['deals', id, 'history'], queryFn: () => api.get<StageChange[]>(`/deals/${id}/history`) })

  const refresh = () => {
    void client.invalidateQueries({ queryKey: ['deals'] })
    void client.invalidateQueries({ queryKey: ['board'] })
    void client.invalidateQueries({ queryKey: ['dashboard'] })
  }
  const move = useMutation({
    mutationFn: ({ stage, lostReasonId, lostNote }: { stage: Stage; lostReasonId?: number; lostNote?: string }) =>
      api.post<Deal>(`/deals/${id}/stage`, { version: deal.data!.version, stageId: stage.id, lostReasonId, lostNote }),
    onSuccess: refresh,
  })
  const remove = useMutation({
    mutationFn: () => api.delete(`/deals/${id}`),
    onSuccess: () => {
      refresh()
      navigate('/pipeline')
    },
  })

  if (deal.isLoading) return <Spinner />
  if (!deal.data) return <ErrorBox error={deal.error ?? 'Deal not found'} />
  const d = deal.data
  const stages = settings.data?.stages ?? []
  const stageName = (sid: number | null) => stages.find((s) => s.id === sid)?.name ?? '—'
  const current = stages.find((s) => s.id === d.stageId)

  return (
    <div>
      <Link to="/pipeline" className="mb-3 inline-flex items-center gap-1 text-sm text-zinc-500 hover:text-zinc-900"><ArrowLeft size={14} /> Pipeline</Link>
      <PageHeader
        title={d.title}
        subtitle={<>{money(d.amountMinor, l)} · {d.accountId ? <Link className="link" to={`/accounts/${d.accountId}`}>{d.accountName}</Link> : null}
          {d.contactId ? <> · <Link className="link" to={`/contacts/${d.contactId}`}>{d.contactName}</Link></> : null}</>}
        actions={
          <>
            <Button variant="secondary" onClick={() => setEditing(true)}><Pencil size={14} /> Edit</Button>
            <Button variant="ghost" onClick={() => confirm('Delete this deal? It can be restored by an admin.') && remove.mutate()}><Trash2 size={14} /></Button>
          </>
        }
      />
      <ErrorBox error={move.error ?? remove.error} />

      <Card className="mb-6" bodyClassName="p-3">
        <div className="flex flex-wrap gap-1.5">
          {stages.filter((s) => s.active || s.id === d.stageId).map((s) => (
            <button key={s.id} type="button" disabled={move.isPending || s.id === d.stageId}
              onClick={() => (s.kind === 'LOST' ? setLosing(s) : move.mutate({ stage: s }))}
              className={`rounded-lg px-3 py-1.5 text-sm font-medium transition ${s.id === d.stageId
                ? s.kind === 'WON' ? 'bg-client text-white' : s.kind === 'LOST' ? 'bg-zinc-600 text-white' : 'bg-zinc-900 text-white'
                : 'bg-zinc-100 text-zinc-600 hover:bg-zinc-200'}`}>
              {s.name}
            </button>
          ))}
        </div>
      </Card>

      <div className="grid gap-6 lg:grid-cols-[1.6fr_1fr]">
        <Timeline record={{ dealId: id }} />
        <div className="space-y-6">
          <Card title="Details">
            <dl className="space-y-2.5 text-sm">
              <Row label="Stage">{current && <StageBadge name={current.name} kind={current.kind} />}</Row>
              <Row label="Owner">{names.get(d.ownerId)}</Row>
              <Row label="Expected close">{d.expectedClose ? date(d.expectedClose, l) : '—'}</Row>
              {d.closedAt && <Row label={d.status === 'WON' ? 'Won' : 'Lost'}>{dateTime(d.closedAt, l)}</Row>}
              {d.closedBy && <Row label="Won by">{names.get(d.closedBy)}</Row>}
              {d.status === 'LOST' && (
                <Row label="Reason">{settings.data?.lostReasons.find((r) => r.id === d.lostReasonId)?.name}{d.lostNote ? ` — ${d.lostNote}` : ''}</Row>
              )}
            </dl>
          </Card>
          <RecordTasks record={{ dealId: id }} />
          <DealSla dealId={id} />
          <Card title="Stage history">
            <ol className="space-y-2 text-sm">
              {(history.data ?? []).map((h, i) => (
                <li key={i} className="flex justify-between gap-2">
                  <span>{h.fromStageId ? `${stageName(h.fromStageId)} → ` : 'Created in '}<b className="font-medium">{stageName(h.toStageId)}</b></span>
                  <span className="shrink-0 text-xs text-zinc-500">{dateTime(h.changedAt, l)}</span>
                </li>
              ))}
            </ol>
          </Card>
        </div>
      </div>
      {editing && <DealForm deal={d} onClose={() => setEditing(false)} />}
      {losing && (
        <LostDialog onClose={() => setLosing(null)} onConfirm={(lostReasonId, lostNote) => {
          move.mutate({ stage: losing, lostReasonId, lostNote })
          setLosing(null)
        }} />
      )}
    </div>
  )
}

export function Row({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="flex justify-between gap-3">
      <dt className="text-zinc-500">{label}</dt>
      <dd className="text-right font-medium text-zinc-900">{children}</dd>
    </div>
  )
}

/** The deal's SLA clocks: running ones with their deadline, finished ones with how they ended. */
function DealSla({ dealId }: { dealId: number }) {
  const l = useLocale()
  const timers = useQuery({ queryKey: ['sla', 'deal', dealId], queryFn: () => api.get<SlaTimer[]>(`/deals/${dealId}/sla`), refetchInterval: 60_000 })
  if (!timers.data?.length) return null
  return (
    <Card title="SLA">
      <ul className="space-y-2.5 text-sm">
        {timers.data.slice(0, 6).map((t) => (
          <li key={t.id} className="flex items-start gap-2">
            <div className="min-w-0 flex-1">
              <p>{t.label.charAt(0).toUpperCase() + t.label.slice(1)}</p>
              <p className="text-xs text-zinc-500">
                {t.endedAt ? `Ended ${dateTime(t.endedAt, l)}` : `Deadline ${dateTime(t.dueAt, l)} (${untilDue(t.dueAt)})`}
              </p>
            </div>
            <SlaBadge status={t.status} />
          </li>
        ))}
      </ul>
    </Card>
  )
}
