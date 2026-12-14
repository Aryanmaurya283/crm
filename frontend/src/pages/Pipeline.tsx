import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query'
import { Plus } from 'lucide-react'
import { useState, type DragEvent } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale, useSettings, useUserNames } from '../api/queries'
import type { Deal, Page, Stage, StageTotal } from '../api/types'
import { DealForm } from '../components/Forms'
import { LostDialog } from '../components/LostDialog'
import { Avatar, Button, ErrorBox, PageHeader, Spinner } from '../components/ui'
import { moneyShort } from '../lib/format'
import { useAuth } from '../stores/auth'

/**
 * The board: one column per active stage. Drag a card to move the deal; moving into a lost stage
 * asks for the reason first. Won and lost columns show this month's closes only.
 */
export default function Pipeline() {
  const l = useLocale()
  const client = useQueryClient()
  const settings = useSettings()
  const seesOthers = useAuth((s) => s.can('VIEW_TEAM_RECORDS') || s.can('VIEW_ALL_RECORDS'))
  const [ownerId, setOwnerId] = useState<number | ''>('')
  const [creating, setCreating] = useState(false)
  const [losing, setLosing] = useState<{ deal: Deal; stage: Stage } | null>(null)
  const names = useUserNames()
  const stages = (settings.data?.stages ?? []).filter((s) => s.active)

  const board = useQuery({
    queryKey: ['board', ownerId],
    queryFn: () => api.get<StageTotal[]>('/deals/board', { ownerId }),
  })
  const columns = useQueries({
    queries: stages.map((s) => ({
      queryKey: ['deals', 'column', s.id, ownerId],
      queryFn: () => api.get<Page<Deal>>('/deals', { stageId: s.id, ownerId, limit: 50 }),
    })),
  })

  const move = useMutation({
    mutationFn: ({ deal, stage, lostReasonId, lostNote }: { deal: Deal; stage: Stage; lostReasonId?: number; lostNote?: string }) =>
      api.post<Deal>(`/deals/${deal.id}/stage`, { version: deal.version, stageId: stage.id, lostReasonId, lostNote }),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: ['deals'] })
      void client.invalidateQueries({ queryKey: ['board'] })
      void client.invalidateQueries({ queryKey: ['dashboard'] })
    },
  })

  const drop = (stage: Stage) => (e: DragEvent) => {
    e.preventDefault()
    const deal = JSON.parse(e.dataTransfer.getData('application/json')) as Deal
    if (deal.stageId === stage.id) return
    if (stage.kind === 'LOST') setLosing({ deal, stage })
    else move.mutate({ deal, stage })
  }

  return (
    <div>
      <PageHeader
        title="Pipeline"
        subtitle="Drag a deal to move it. Won and lost show this month."
        actions={
          <>
            {seesOthers && (
              <select className="input w-44" value={ownerId} onChange={(e) => setOwnerId(e.target.value ? Number(e.target.value) : '')}>
                <option value="">Everyone I can see</option>
                {[...names].map(([id, name]) => <option key={id} value={id}>{name}</option>)}
              </select>
            )}
            <Button onClick={() => setCreating(true)}><Plus size={15} /> New deal</Button>
          </>
        }
      />
      <ErrorBox error={move.error} />
      {settings.isLoading ? <Spinner /> : (
        <div className="mt-2 flex gap-4 overflow-x-auto pb-4">
          {stages.map((stage, i) => {
            const total = board.data?.find((t) => t.stageId === stage.id)
            const deals = columns[i]?.data?.items ?? []
            return (
              <section key={stage.id} onDragOver={(e) => e.preventDefault()} onDrop={drop(stage)}
                className="flex w-72 shrink-0 flex-col rounded-xl bg-zinc-100/80 p-2">
                <header className="flex items-baseline justify-between px-2 pb-2 pt-1">
                  <h2 className="text-sm font-semibold">
                    <span className={`mr-1.5 inline-block h-2 w-2 rounded-full ${stage.kind === 'WON' ? 'bg-client' : stage.kind === 'LOST' ? 'bg-zinc-400' : 'bg-lead'}`} />
                    {stage.name} <span className="font-normal text-zinc-500">{total?.count ?? 0}</span>
                  </h2>
                  <span className="text-xs tabular-nums text-zinc-500">{moneyShort(total?.amountMinor ?? 0, l)}</span>
                </header>
                <div className="flex min-h-24 flex-col gap-2">
                  {columns[i]?.isLoading && <Spinner label="" />}
                  {deals.map((deal) => (
                    <Link key={deal.id} to={`/deals/${deal.id}`} draggable
                      onDragStart={(e) => e.dataTransfer.setData('application/json', JSON.stringify(deal))}
                      className="block rounded-lg border border-zinc-200/80 bg-white p-3 shadow-xs transition hover:border-zinc-300">
                      <div className="text-sm font-medium leading-snug">{deal.title}</div>
                      <div className="mt-0.5 truncate text-xs text-zinc-500">{deal.accountName ?? deal.contactName}</div>
                      <div className="mt-2 flex items-center justify-between">
                        <span className="text-sm font-semibold tabular-nums">{moneyShort(deal.amountMinor, l)}</span>
                        <Avatar name={names.get(deal.ownerId)} size="h-6 w-6 text-[10px]" />
                      </div>
                    </Link>
                  ))}
                </div>
              </section>
            )
          })}
        </div>
      )}
      {creating && <DealForm onClose={() => setCreating(false)} />}
      {losing && (
        <LostDialog onClose={() => setLosing(null)} onConfirm={(lostReasonId, lostNote) => {
          move.mutate({ ...losing, lostReasonId, lostNote })
          setLosing(null)
        }} />
      )}
    </div>
  )
}
