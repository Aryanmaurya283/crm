import { ArrowRight, Plus } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ClientFormModal, ConvertModal } from '../components/ClientForm'
import { Button, ErrorBox, PageHeader, STAGE_DOT, Spinner } from '../components/ui'
import { api, qs } from '../lib/api'
import { useAuth } from '../lib/auth'
import { STAGES, STAGE_LABEL, money, moneyShort } from '../lib/format'
import { useLiveTopic } from '../lib/live'
import { useData, useDebounced } from '../lib/useData'

const NEXT = { LEAD: 'PROSPECT', PROSPECT: 'CLIENT' }

/** Lead → Prospect → Client board. Drag a card to another column, or use its "move" button. */
export default function Pipeline() {
  const { user, isAdmin } = useAuth()
  const [ownerId, setOwnerId] = useState('')
  const [query, setQuery] = useState('')
  const clients = useData(() => api.get(`/clients${qs({ ownerId, q: query })}`), [ownerId, query])
  const team = useData(() => (isAdmin ? api.get('/users') : Promise.resolve([])), [isAdmin])
  const marketing = (team.data || []).filter((u) => u.role === 'MARKETING' && u.active)

  const [adding, setAdding] = useState(null) // stage for the new client
  const [converting, setConverting] = useState(null)
  const [dragOver, setDragOver] = useState(null)
  const [error, setError] = useState(null)

  const refresh = useDebounced(clients.reload, 400)
  useLiveTopic(isAdmin ? '/topic/admin/events' : `/topic/users/${user.id}/events`, refresh)

  async function move(client, stage, closedValue) {
    if (client.stage === stage) return
    if (stage === 'CLIENT' && closedValue === undefined) {
      setConverting(client)
      return
    }
    setError(null)
    // Optimistic: move the card now, then reconcile with the server's copy
    clients.setData((list) => list.map((c) => (c.id === client.id ? { ...c, stage } : c)))
    try {
      const saved = await api.patch(`/clients/${client.id}/stage`, { stage, closedValue: closedValue ?? null })
      clients.setData((list) => list.map((c) => (c.id === saved.id ? saved : c)))
    } catch (e) {
      setError(e)
      clients.reload()
    }
  }

  const list = clients.data || []
  return (
    <>
      <PageHeader
        title="Pipeline"
        subtitle="Drag cards between columns to move a client to the next stage"
        actions={
          <>
            <input className="input w-48" placeholder="Search…" value={query} onChange={(e) => setQuery(e.target.value)} />
            {isAdmin && (
              <select className="input w-44" value={ownerId} onChange={(e) => setOwnerId(e.target.value)}>
                <option value="">Everyone</option>
                {marketing.map((u) => (
                  <option key={u.id} value={u.id}>{u.name}</option>
                ))}
              </select>
            )}
            <Button onClick={() => setAdding('LEAD')} disabled={isAdmin && !marketing.length}><Plus size={15} /> Add lead</Button>
          </>
        }
      />
      <ErrorBox error={error || clients.error} />

      {clients.loading ? (
        <Spinner />
      ) : (
        <div className="grid gap-4 md:grid-cols-3">
          {STAGES.map((stage) => {
            const cards = list.filter((c) => c.stage === stage)
            const total = cards.reduce((sum, c) => sum + Number(stage === 'CLIENT' ? c.closedValue || 0 : c.expectedValue || 0), 0)
            return (
              <section
                key={stage}
                onDragOver={(e) => {
                  e.preventDefault()
                  setDragOver(stage)
                }}
                onDragLeave={() => setDragOver(null)}
                onDrop={(e) => {
                  e.preventDefault()
                  setDragOver(null)
                  const client = list.find((c) => String(c.id) === e.dataTransfer.getData('text/plain'))
                  if (client) move(client, stage)
                }}
                className={`flex min-h-[60vh] flex-col rounded-xl border bg-zinc-100/70 transition ${dragOver === stage ? 'border-dashed border-zinc-500 bg-zinc-200/60' : 'border-zinc-200'}`}
              >
                <header className="flex items-center justify-between px-4 pb-2 pt-3">
                  <div className="flex items-center gap-2 text-sm font-semibold">
                    <span className={`h-2.5 w-2.5 rounded-full ${STAGE_DOT[stage]}`} />
                    {STAGE_LABEL[stage]}s
                    <span className="rounded-full bg-white px-2 text-xs font-medium text-zinc-500">{cards.length}</span>
                  </div>
                  <div className="text-xs text-zinc-500" title={money(total)}>
                    {stage === 'CLIENT' ? 'Won ' : ''}
                    <span className="font-semibold text-zinc-700">{moneyShort(total)}</span>
                  </div>
                </header>
                <div className="flex-1 space-y-2 px-3 pb-3">
                  {cards.map((c) => (
                    <ClientCard key={c.id} client={c} showOwner={isAdmin} onMove={move} />
                  ))}
                  {!cards.length && <div className="rounded-lg border border-dashed border-zinc-300 py-6 text-center text-xs text-zinc-400">Drop here</div>}
                  <button type="button" onClick={() => setAdding(stage)} disabled={isAdmin && !marketing.length} className="w-full rounded-lg py-1.5 text-xs font-medium text-zinc-500 hover:bg-white hover:text-zinc-700">
                    <Plus size={13} className="inline" /> Add {STAGE_LABEL[stage].toLowerCase()}
                  </button>
                </div>
              </section>
            )
          })}
        </div>
      )}

      {adding && (
        <ClientFormModal
          defaultStage={adding}
          marketingPersons={marketing}
          onClose={() => setAdding(null)}
          onSaved={() => {
            setAdding(null)
            clients.reload()
          }}
        />
      )}
      {converting && (
        <ConvertModal
          client={converting}
          onClose={() => setConverting(null)}
          onConfirm={async (value) => {
            const client = converting
            setConverting(null)
            await move(client, 'CLIENT', value)
          }}
        />
      )}
    </>
  )
}

function ClientCard({ client, showOwner, onMove }) {
  const next = NEXT[client.stage]
  const value = client.stage === 'CLIENT' ? client.closedValue : client.expectedValue
  return (
    <article
      draggable
      onDragStart={(e) => e.dataTransfer.setData('text/plain', String(client.id))}
      className="cursor-grab rounded-lg border border-zinc-200 bg-white p-3 shadow-sm transition hover:border-zinc-400 hover:shadow active:cursor-grabbing"
    >
      <div className="flex items-start justify-between gap-2">
        <Link to={`/clients/${client.id}`} className="min-w-0 font-medium text-zinc-900 hover:text-zinc-600">
          <div className="truncate text-sm">{client.name}</div>
          {client.company && <div className="truncate text-xs font-normal text-zinc-500">{client.company}</div>}
        </Link>
        <span className="shrink-0 text-sm font-semibold tabular-nums text-zinc-700" title={money(value)}>{moneyShort(value)}</span>
      </div>
      <div className="mt-2 flex items-center justify-between text-xs text-zinc-500">
        <span className="truncate">{showOwner ? client.ownerName : client.phone || client.email || ''}</span>
        {next && (
          <button type="button" onClick={() => onMove(client, next)} className="inline-flex shrink-0 items-center gap-1 rounded-md px-1.5 py-0.5 font-medium text-zinc-700 hover:bg-zinc-100">
            {STAGE_LABEL[next]} <ArrowRight size={12} />
          </button>
        )}
      </div>
    </article>
  )
}
