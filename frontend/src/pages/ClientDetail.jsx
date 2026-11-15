import { ArrowLeft, Mail, Phone, StickyNote, Users } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ClientFormModal, ConvertModal } from '../components/ClientForm'
import { EventFeed } from '../components/EventFeed'
import { FollowUpList } from '../components/FollowUpList'
import { Button, Card, Empty, ErrorBox, Field, PageHeader, Spinner, StageBadge } from '../components/ui'
import { api } from '../lib/api'
import { useAuth } from '../lib/auth'
import { ACTIVITY_LABEL, ACTIVITY_TYPES, SOURCE_LABEL, STAGES, STAGE_LABEL, formatDate, formatDateTime, money, toLocalInput } from '../lib/format'
import { useLiveTopic } from '../lib/live'
import { useData, useDebounced } from '../lib/useData'

const ACTIVITY_ICON = { CALL: Phone, MEETING: Users, EMAIL: Mail, NOTE: StickyNote }

export default function ClientDetail() {
  const { id } = useParams()
  const navigate = useNavigate()
  const { user, isAdmin } = useAuth()
  const client = useData(() => api.get(`/clients/${id}`), [id])
  const activities = useData(() => api.get(`/clients/${id}/activities`), [id])
  const followUps = useData(() => api.get(`/clients/${id}/follow-ups`), [id])
  const timeline = useData(() => api.get(`/clients/${id}/timeline`), [id])
  const team = useData(() => (isAdmin ? api.get('/users') : Promise.resolve([])), [isAdmin])

  const [editing, setEditing] = useState(false)
  const [converting, setConverting] = useState(false)
  const [error, setError] = useState(null)

  const reloadAll = () => {
    client.reload()
    activities.reload()
    followUps.reload()
    timeline.reload()
  }
  const refresh = useDebounced(reloadAll, 400)
  useLiveTopic(isAdmin ? '/topic/admin/events' : `/topic/users/${user.id}/events`, (e) => {
    if (String(e.clientId) === id) refresh()
  })

  if (client.loading) return <Spinner />
  if (client.error) {
    return (
      <div className="space-y-3">
        <ErrorBox error={client.error} />
        <Link to="/clients" className="mb-3 inline-flex items-center gap-1 text-sm text-zinc-500 hover:text-zinc-900"><ArrowLeft size={14} /> Back to clients</Link>
      </div>
    )
  }
  const c = client.data

  async function changeStage(stage, closedValue) {
    if (stage === 'CLIENT' && closedValue === undefined) {
      setConverting(true)
      return
    }
    setError(null)
    try {
      client.setData(await api.patch(`/clients/${id}/stage`, { stage, closedValue: closedValue ?? null }))
      timeline.reload()
    } catch (e) {
      setError(e)
    }
  }

  async function reassign(ownerId) {
    setError(null)
    try {
      client.setData(await api.patch(`/clients/${id}/owner`, { ownerId: Number(ownerId) }))
      timeline.reload()
    } catch (e) {
      setError(e)
    }
  }

  async function remove() {
    if (!confirm(`Delete ${c.name}? Their activities and follow-ups will be deleted too.`)) return
    try {
      await api.del(`/clients/${id}`)
      navigate('/clients')
    } catch (e) {
      setError(e)
    }
  }

  return (
    <>
      <Link to="/clients" className="mb-3 inline-flex items-center gap-1 text-sm text-zinc-500 hover:text-zinc-900"><ArrowLeft size={14} /> Clients</Link>
      <PageHeader
        title={
          <span className="flex flex-wrap items-center gap-3">
            {c.name} <StageBadge stage={c.stage} />
          </span>
        }
        subtitle={[c.company, `Owner: ${c.ownerName}`, `Added ${formatDate(c.createdAt)}`].filter(Boolean).join(' · ')}
        actions={
          <>
            <Button variant="secondary" onClick={() => setEditing(true)}>Edit</Button>
            {isAdmin && <Button variant="danger" onClick={remove}>Delete</Button>}
          </>
        }
      />
      <ErrorBox error={error} />

      {/* Stage stepper */}
      <div className="mb-6 grid grid-cols-3 overflow-hidden rounded-xl border border-zinc-200 bg-white shadow-sm">
        {STAGES.map((s, i) => {
          const reached = STAGES.indexOf(c.stage) >= i
          return (
            <button
              key={s}
              type="button"
              onClick={() => changeStage(s)}
              className={`border-r border-zinc-200 px-4 py-3 text-sm font-medium transition last:border-r-0 ${
                c.stage === s ? 'bg-zinc-900 text-white' : reached ? 'bg-zinc-100 text-zinc-800 hover:bg-zinc-200' : 'text-zinc-500 hover:bg-zinc-50'
              }`}
            >
              {i + 1}. {STAGE_LABEL[s]}
            </button>
          )
        })}
      </div>

      <div className="grid gap-6 lg:grid-cols-3">
        <div className="space-y-6 lg:col-span-2">
          <LogActivityCard clientId={id} onLogged={() => (activities.reload(), timeline.reload())} />
          <Card title={`Activities (${activities.data?.length ?? 0})`} bodyClassName="px-5 py-2">
            {!activities.data?.length ? (
              <Empty>No calls, meetings, emails or notes logged yet</Empty>
            ) : (
              <ul className="divide-y divide-zinc-100">
                {activities.data.map((a) => (
                  <li key={a.id} className="flex gap-3 py-3">
                    <ActivityIcon type={a.type} />
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-baseline justify-between gap-x-3">
                        <span className="text-sm font-medium">{ACTIVITY_LABEL[a.type]}</span>
                        <span className="text-xs text-zinc-500">{formatDateTime(a.occurredAt)} · {a.userName}</span>
                      </div>
                      <p className="mt-0.5 whitespace-pre-wrap text-sm text-zinc-700">{a.description}</p>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </Card>
          <Card title="History" bodyClassName="px-4">
            <EventFeed events={timeline.data} showActor={false} />
          </Card>
        </div>

        <div className="space-y-6">
          <Card title="Deal">
            <dl className="space-y-3 text-sm">
              <div className="flex justify-between">
                <dt className="text-zinc-500">Expected value</dt>
                <dd className="font-medium tabular-nums">{money(c.expectedValue)}</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-zinc-500">Closed value</dt>
                <dd className="font-semibold tabular-nums text-emerald-700">{c.stage === 'CLIENT' ? money(c.closedValue) : '—'}</dd>
              </div>
              {c.convertedAt && (
                <div className="flex justify-between">
                  <dt className="text-zinc-500">Won on</dt>
                  <dd>{formatDate(c.convertedAt)}</dd>
                </div>
              )}
            </dl>
          </Card>

          <Card title="Contact">
            <dl className="space-y-2 text-sm">
              <Row label="Phone" value={c.phone && <a href={`tel:${c.phone}`} className="link">{c.phone}</a>} />
              <Row label="Email" value={c.email && <a href={`mailto:${c.email}`} className="link">{c.email}</a>} />
              <Row label="Company" value={c.company} />
              <Row label="Lead source" value={SOURCE_LABEL[c.source]} />
            </dl>
            {c.notes && <p className="mt-3 whitespace-pre-wrap rounded-lg bg-zinc-50 p-3 text-sm text-zinc-700">{c.notes}</p>}
          </Card>

          {isAdmin && (
            <Card title="Assigned to">
              <select className="input" value={c.ownerId} onChange={(e) => reassign(e.target.value)}>
                {(team.data || [])
                  .filter((u) => u.role === 'MARKETING' && (u.active || u.id === c.ownerId))
                  .map((u) => (
                    <option key={u.id} value={u.id}>{u.name}{u.active ? '' : ' (inactive)'}</option>
                  ))}
              </select>
            </Card>
          )}

          <FollowUpsCard clientId={id} followUps={followUps} onChange={() => (followUps.reload(), timeline.reload())} />
        </div>
      </div>

      {editing && (
        <ClientFormModal
          client={c}
          onClose={() => setEditing(false)}
          onSaved={(saved) => {
            setEditing(false)
            client.setData(saved)
            timeline.reload()
          }}
        />
      )}
      {converting && (
        <ConvertModal
          client={c}
          onClose={() => setConverting(false)}
          onConfirm={async (value) => {
            setConverting(false)
            await changeStage('CLIENT', value)
          }}
        />
      )}
    </>
  )
}

function ActivityIcon({ type, bare }) {
  const Icon = ACTIVITY_ICON[type]
  if (bare) return <Icon size={15} strokeWidth={1.75} />
  return (
    <span className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-zinc-100 text-zinc-600">
      <Icon size={16} strokeWidth={1.75} />
    </span>
  )
}

function Row({ label, value }) {
  return (
    <div className="flex justify-between gap-3">
      <dt className="text-zinc-500">{label}</dt>
      <dd className="truncate text-right">{value || '—'}</dd>
    </div>
  )
}

function LogActivityCard({ clientId, onLogged }) {
  const [type, setType] = useState('CALL')
  const [description, setDescription] = useState('')
  const [occurredAt, setOccurredAt] = useState(() => toLocalInput(new Date()))
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)

  async function submit(e) {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      await api.post(`/clients/${clientId}/activities`, { type, description, occurredAt: new Date(occurredAt).toISOString() })
      setDescription('')
      setOccurredAt(toLocalInput(new Date()))
      onLogged()
    } catch (err) {
      setError(err)
    } finally {
      setBusy(false)
    }
  }

  return (
    <Card title="Log activity">
      <form onSubmit={submit} className="space-y-3">
        <ErrorBox error={error} />
        <div className="flex flex-wrap gap-2">
          {ACTIVITY_TYPES.map((t) => (
            <button
              key={t}
              type="button"
              onClick={() => setType(t)}
              className={`inline-flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-sm font-medium transition ${type === t ? 'border-zinc-900 bg-zinc-900 text-white' : 'border-zinc-200 text-zinc-600 hover:bg-zinc-50'}`}
            >
              <ActivityIcon type={t} bare /> {ACTIVITY_LABEL[t]}
            </button>
          ))}
        </div>
        <textarea className="input min-h-20" placeholder="What happened? Outcome, next steps…" value={description} onChange={(e) => setDescription(e.target.value)} required />
        <div className="flex flex-wrap items-end justify-between gap-3">
          <Field label="When">
            <input className="input" type="datetime-local" value={occurredAt} onChange={(e) => setOccurredAt(e.target.value)} required />
          </Field>
          <Button type="submit" disabled={busy || !description.trim()}>{busy ? 'Saving…' : 'Log activity'}</Button>
        </div>
      </form>
    </Card>
  )
}

function FollowUpsCard({ clientId, followUps, onChange }) {
  const [title, setTitle] = useState('')
  const [dueAt, setDueAt] = useState(() => {
    const d = new Date()
    d.setDate(d.getDate() + 1)
    d.setHours(10, 0, 0, 0)
    return toLocalInput(d)
  })
  const [error, setError] = useState(null)
  const [showDone, setShowDone] = useState(false)

  async function add(e) {
    e.preventDefault()
    setError(null)
    try {
      await api.post(`/clients/${clientId}/follow-ups`, { title, dueAt: new Date(dueAt).toISOString() })
      setTitle('')
      onChange()
    } catch (err) {
      setError(err)
    }
  }

  const all = followUps.data || []
  const shown = showDone ? all : all.filter((f) => !f.done)
  const doneCount = all.length - all.filter((f) => !f.done).length
  return (
    <Card
      title="Follow-ups"
      actions={doneCount > 0 && (
        <button type="button" onClick={() => setShowDone((v) => !v)} className="text-xs text-zinc-500 hover:text-zinc-800">
          {showDone ? 'Hide' : 'Show'} done ({doneCount})
        </button>
      )}
    >
      <form onSubmit={add} className="space-y-2">
        <ErrorBox error={error} />
        <input className="input" placeholder="e.g. Send revised quote" value={title} onChange={(e) => setTitle(e.target.value)} required />
        <div className="flex gap-2">
          <input className="input" type="datetime-local" value={dueAt} onChange={(e) => setDueAt(e.target.value)} required />
          <Button type="submit" disabled={!title.trim()}>Add</Button>
        </div>
      </form>
      <div className="mt-2">
        <FollowUpList items={shown} onChange={onChange} showClient={false} empty="No open follow-ups" />
      </div>
    </Card>
  )
}
