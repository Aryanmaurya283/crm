import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft, Pencil, Plus, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale, useSettings, useUserNames } from '../api/queries'
import type { Contact, Deal, Page } from '../api/types'
import { ContactForm, DealForm } from '../components/Forms'
import { RecordTasks } from '../components/Tasks'
import { Timeline } from '../components/Timeline'
import { Button, Card, Empty, ErrorBox, PageHeader, Spinner, StageBadge } from '../components/ui'
import { moneyShort } from '../lib/format'
import { Row } from './DealDetail'

export default function ContactDetail() {
  const id = Number(useParams().id)
  const l = useLocale()
  const names = useUserNames()
  const settings = useSettings()
  const navigate = useNavigate()
  const client = useQueryClient()
  const [editing, setEditing] = useState(false)
  const [addingDeal, setAddingDeal] = useState(false)
  const contact = useQuery({ queryKey: ['contacts', id], queryFn: () => api.get<Contact>(`/contacts/${id}`) })
  const deals = useQuery({ queryKey: ['deals', 'of-contact', id], queryFn: () => api.get<Page<Deal>>('/deals', { contactId: id, limit: 100 }) })
  const remove = useMutation({
    mutationFn: () => api.delete(`/contacts/${id}`),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['contacts'] })
      navigate('/contacts')
    },
  })

  if (contact.isLoading) return <Spinner />
  if (!contact.data) return <ErrorBox error={contact.error ?? 'Contact not found'} />
  const c = contact.data

  return (
    <div>
      <Link to="/contacts" className="mb-3 inline-flex items-center gap-1 text-sm text-zinc-500 hover:text-zinc-900"><ArrowLeft size={14} /> Contacts</Link>
      <PageHeader
        title={c.fullName}
        subtitle={<>{c.jobTitle}{c.jobTitle && c.accountId ? ' at ' : ''}{c.accountId && <Link className="link" to={`/accounts/${c.accountId}`}>{c.accountName}</Link>}</>}
        actions={
          <>
            <Button variant="secondary" onClick={() => setEditing(true)}><Pencil size={14} /> Edit</Button>
            <Button variant="ghost" onClick={() => confirm('Delete this contact? It goes to the recycle bin.') && remove.mutate()}><Trash2 size={14} /></Button>
          </>
        }
      />
      <ErrorBox error={remove.error} />
      <div className="grid gap-6 lg:grid-cols-[1.6fr_1fr]">
        <Timeline record={{ contactId: id }} />
        <div className="space-y-6">
          <Card title="Details">
            <dl className="space-y-2.5 text-sm">
              <Row label="Email">{c.email ? <a className="link" href={`mailto:${c.email}`}>{c.email}</a> : '—'}</Row>
              <Row label="Phone">{c.phone ? <a className="link" href={`tel:${c.phone}`}>{c.phone}</a> : '—'}</Row>
              <Row label="Owner">{names.get(c.ownerId)}</Row>
              <Row label="Source">{settings.data?.leadSources.find((s) => s.id === c.sourceId)?.name ?? '—'}</Row>
            </dl>
            {c.notes && <p className="mt-4 whitespace-pre-wrap border-t border-zinc-100 pt-3 text-sm text-zinc-700">{c.notes}</p>}
          </Card>
          <Card title="Deals" actions={<Button size="sm" variant="secondary" onClick={() => setAddingDeal(true)}><Plus size={13} /> New deal</Button>}>
            {!deals.data?.items.length ? <Empty>No deals yet.</Empty> : (
              <ul className="space-y-2">
                {deals.data.items.map((d) => {
                  const s = settings.data?.stages.find((st) => st.id === d.stageId)
                  return (
                    <li key={d.id} className="flex items-center justify-between gap-2">
                      <Link to={`/deals/${d.id}`} className="text-sm font-medium hover:underline">{d.title}</Link>
                      <span className="flex items-center gap-2 text-sm tabular-nums">{moneyShort(d.amountMinor, l)} {s && <StageBadge name={s.name} kind={s.kind} />}</span>
                    </li>
                  )
                })}
              </ul>
            )}
          </Card>
          <RecordTasks record={{ contactId: id }} />
        </div>
      </div>
      {editing && <ContactForm contact={c} onClose={() => setEditing(false)} />}
      {addingDeal && <DealForm contactId={id} accountId={c.accountId ?? undefined} onClose={() => setAddingDeal(false)} />}
    </div>
  )
}
