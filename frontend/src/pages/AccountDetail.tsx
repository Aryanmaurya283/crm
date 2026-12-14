import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft, Pencil, Plus, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale, useSettings, useUserNames } from '../api/queries'
import type { Account, Contact, Deal, Page } from '../api/types'
import { AccountForm, ContactForm, DealForm } from '../components/Forms'
import { RecordTasks } from '../components/Tasks'
import { Timeline } from '../components/Timeline'
import { Button, Card, Empty, ErrorBox, PageHeader, Spinner, StageBadge } from '../components/ui'
import { date, moneyShort } from '../lib/format'
import { Row } from './DealDetail'

export default function AccountDetail() {
  const id = Number(useParams().id)
  const l = useLocale()
  const names = useUserNames()
  const settings = useSettings()
  const navigate = useNavigate()
  const client = useQueryClient()
  const [editing, setEditing] = useState(false)
  const [addingContact, setAddingContact] = useState(false)
  const [addingDeal, setAddingDeal] = useState(false)
  const account = useQuery({ queryKey: ['accounts', id], queryFn: () => api.get<Account>(`/accounts/${id}`) })
  const contacts = useQuery({ queryKey: ['contacts', 'of-account', id], queryFn: () => api.get<Page<Contact>>('/contacts', { accountId: id, limit: 100 }) })
  const deals = useQuery({ queryKey: ['deals', 'of-account', id], queryFn: () => api.get<Page<Deal>>('/deals', { accountId: id, limit: 100 }) })
  const remove = useMutation({
    mutationFn: () => api.delete(`/accounts/${id}`),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['accounts'] })
      navigate('/accounts')
    },
  })

  if (account.isLoading) return <Spinner />
  if (!account.data) return <ErrorBox error={account.error ?? 'Account not found'} />
  const a = account.data
  const stage = (sid: number) => settings.data?.stages.find((s) => s.id === sid)

  return (
    <div>
      <Link to="/accounts" className="mb-3 inline-flex items-center gap-1 text-sm text-zinc-500 hover:text-zinc-900"><ArrowLeft size={14} /> Accounts</Link>
      <PageHeader
        title={a.name}
        subtitle={a.customerSince ? `Client since ${date(a.customerSince, l)}` : 'Prospect: no deal won yet'}
        actions={
          <>
            <Button variant="secondary" onClick={() => setEditing(true)}><Pencil size={14} /> Edit</Button>
            <Button variant="ghost" onClick={() => confirm('Delete this account? It goes to the recycle bin.') && remove.mutate()}><Trash2 size={14} /></Button>
          </>
        }
      />
      <ErrorBox error={remove.error} />
      <div className="grid gap-6 lg:grid-cols-[1.6fr_1fr]">
        <div className="space-y-6">
          <Card title="Deals" actions={<Button size="sm" variant="secondary" onClick={() => setAddingDeal(true)}><Plus size={13} /> New deal</Button>}>
            {!deals.data?.items.length ? <Empty>No deals yet.</Empty> : (
              <ul className="divide-y divide-zinc-100">
                {deals.data.items.map((d) => {
                  const s = stage(d.stageId)
                  return (
                    <li key={d.id} className="flex items-center justify-between gap-3 py-2.5">
                      <Link to={`/deals/${d.id}`} className="font-medium hover:underline">{d.title}</Link>
                      <div className="flex items-center gap-3">
                        <span className="text-sm tabular-nums">{moneyShort(d.amountMinor, l)}</span>
                        {s && <StageBadge name={s.name} kind={s.kind} />}
                      </div>
                    </li>
                  )
                })}
              </ul>
            )}
          </Card>
          <Timeline record={{ accountId: id }} />
        </div>
        <div className="space-y-6">
          <Card title="Details">
            <dl className="space-y-2.5 text-sm">
              <Row label="Owner">{names.get(a.ownerId)}</Row>
              <Row label="Website">{a.website ? <a className="link" href={a.website.startsWith('http') ? a.website : `https://${a.website}`} target="_blank" rel="noreferrer">{a.domain ?? a.website}</a> : '—'}</Row>
              <Row label="Industry">{a.industry ?? '—'}</Row>
              <Row label="Phone">{a.phone ?? '—'}</Row>
              <Row label="City">{a.city ?? '—'}</Row>
              <Row label="Source">{settings.data?.leadSources.find((s) => s.id === a.sourceId)?.name ?? '—'}</Row>
            </dl>
            {a.notes && <p className="mt-4 whitespace-pre-wrap border-t border-zinc-100 pt-3 text-sm text-zinc-700">{a.notes}</p>}
          </Card>
          <Card title="People" actions={<Button size="sm" variant="secondary" onClick={() => setAddingContact(true)}><Plus size={13} /> Add</Button>}>
            {!contacts.data?.items.length ? <Empty>No contacts yet.</Empty> : (
              <ul className="space-y-2.5">
                {contacts.data.items.map((c) => (
                  <li key={c.id}>
                    <Link to={`/contacts/${c.id}`} className="text-sm font-medium hover:underline">{c.fullName}</Link>
                    <div className="text-xs text-zinc-500">{[c.jobTitle, c.email, c.phone].filter(Boolean).join(' · ')}</div>
                  </li>
                ))}
              </ul>
            )}
          </Card>
          <RecordTasks record={{ accountId: id }} />
        </div>
      </div>
      {editing && <AccountForm account={a} onClose={() => setEditing(false)} />}
      {addingContact && <ContactForm accountId={id} onClose={() => setAddingContact(false)} />}
      {addingDeal && <DealForm accountId={id} onClose={() => setAddingDeal(false)} />}
    </div>
  )
}
