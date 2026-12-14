import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent, type ReactNode } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { ApiError, api } from '../api/http'
import { useSettings, useUsers } from '../api/queries'
import type { Account, Contact, Deal, Page } from '../api/types'
import { parseMoney } from '../lib/format'
import { useAuth } from '../stores/auth'
import { Button, ErrorBox, Field, Modal } from './ui'

/** Shows a duplicate warning with a link to the existing record when the caller may see it. */
function FormError({ error, path }: { error: unknown; path: string }) {
  if (error instanceof ApiError && typeof error.body.existingId === 'number') {
    return (
      <div className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-sm text-amber-800">
        {error.message} <Link className="link" to={`${path}/${error.body.existingId}`}>Open it</Link>
      </div>
    )
  }
  return <ErrorBox error={error} />
}

function fieldError(error: unknown, field: string): string | undefined {
  return error instanceof ApiError ? error.fieldErrors[field] : undefined
}

function OwnerSelect({ value, onChange }: { value: number | null; onChange: (id: number) => void }) {
  const canAssign = useAuth((s) => s.can('REASSIGN_RECORDS'))
  const { data: users } = useUsers()
  if (!canAssign) return null
  return (
    <Field label="Owner">
      <select className="input" value={value ?? ''} onChange={(e) => onChange(Number(e.target.value))}>
        {(users ?? []).filter((u) => u.active).map((u) => <option key={u.id} value={u.id}>{u.name}</option>)}
      </select>
    </Field>
  )
}

function SourceSelect({ value, onChange }: { value: number | null; onChange: (id: number | null) => void }) {
  const { data } = useSettings()
  return (
    <Field label="Lead source">
      <select className="input" value={value ?? ''} onChange={(e) => onChange(e.target.value ? Number(e.target.value) : null)}>
        <option value="">—</option>
        {(data?.leadSources ?? []).filter((s) => s.active || s.id === value).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
      </select>
    </Field>
  )
}

function FormShell({ title, onClose, onSubmit, saving, error, path, children, submitLabel }: {
  title: string; onClose: () => void; onSubmit: () => void; saving: boolean; error: unknown; path: string; children: ReactNode; submitLabel: string
}) {
  const submit = (e: FormEvent) => {
    e.preventDefault()
    onSubmit()
  }
  return (
    <Modal title={title} onClose={onClose}>
      <form onSubmit={submit} className="space-y-3">
        <FormError error={error} path={path} />
        {children}
        <div className="flex justify-end gap-2 pt-1">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" disabled={saving}>{saving ? 'Saving…' : submitLabel}</Button>
        </div>
      </form>
    </Modal>
  )
}

export function AccountForm({ account, onClose }: { account?: Account; onClose: () => void }) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const me = useAuth((s) => s.me!)
  const [f, setF] = useState({
    name: account?.name ?? '', website: account?.website ?? '', industry: account?.industry ?? '', phone: account?.phone ?? '',
    city: account?.city ?? '', country: account?.country ?? 'IN', notes: account?.notes ?? '',
    sourceId: account?.sourceId ?? null, ownerId: account?.ownerId ?? me.user.id,
  })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useMutation({
    mutationFn: () => {
      const body = { ...f, domain: account?.domain && !f.website ? account.domain : undefined, version: account?.version }
      return account ? api.put<Account>(`/accounts/${account.id}`, body) : api.post<Account>('/accounts', body)
    },
    onSuccess: (saved) => {
      void client.invalidateQueries({ queryKey: ['accounts'] })
      onClose()
      if (!account) navigate(`/accounts/${saved.id}`)
    },
  })
  const err = save.error
  return (
    <FormShell title={account ? 'Edit account' : 'New account'} onClose={onClose} onSubmit={() => save.mutate()}
      saving={save.isPending} error={err} path="/accounts" submitLabel={account ? 'Save' : 'Create account'}>
      <Field label="Company name" error={fieldError(err, 'name')}>
        <input className="input" value={f.name} onChange={set('name')} required maxLength={200} autoFocus />
      </Field>
      <div className="grid grid-cols-2 gap-3">
        <Field label="Website" error={fieldError(err, 'website')}>
          <input className="input" value={f.website} onChange={set('website')} placeholder="acme.co.in" />
        </Field>
        <Field label="Industry"><input className="input" value={f.industry} onChange={set('industry')} maxLength={80} /></Field>
        <Field label="Phone"><input className="input" value={f.phone} onChange={set('phone')} maxLength={32} /></Field>
        <Field label="City"><input className="input" value={f.city} onChange={set('city')} maxLength={100} /></Field>
        <SourceSelect value={f.sourceId} onChange={(sourceId) => setF({ ...f, sourceId })} />
        <OwnerSelect value={f.ownerId} onChange={(ownerId) => setF({ ...f, ownerId })} />
      </div>
      <Field label="Notes"><textarea className="input" rows={2} value={f.notes} onChange={set('notes')} /></Field>
    </FormShell>
  )
}

export function ContactForm({ contact, accountId, onClose }: { contact?: Contact; accountId?: number; onClose: () => void }) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const me = useAuth((s) => s.me!)
  const accounts = useQuery({ queryKey: ['accounts', 'picker'], queryFn: () => api.get<Page<Account>>('/accounts', { limit: 100 }) })
  const [f, setF] = useState({
    firstName: contact?.firstName ?? '', lastName: contact?.lastName ?? '', email: contact?.email ?? '', phone: contact?.phone ?? '',
    jobTitle: contact?.jobTitle ?? '', notes: contact?.notes ?? '', accountId: contact?.accountId ?? accountId ?? null,
    sourceId: contact?.sourceId ?? null, ownerId: contact?.ownerId ?? me.user.id,
  })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useMutation({
    mutationFn: () => {
      const body = { ...f, version: contact?.version }
      return contact ? api.put<Contact>(`/contacts/${contact.id}`, body) : api.post<Contact>('/contacts', body)
    },
    onSuccess: (saved) => {
      void client.invalidateQueries({ queryKey: ['contacts'] })
      onClose()
      if (!contact && !accountId) navigate(`/contacts/${saved.id}`)
    },
  })
  const err = save.error
  return (
    <FormShell title={contact ? 'Edit contact' : 'New contact'} onClose={onClose} onSubmit={() => save.mutate()}
      saving={save.isPending} error={err} path="/contacts" submitLabel={contact ? 'Save' : 'Add contact'}>
      <div className="grid grid-cols-2 gap-3">
        <Field label="First name" error={fieldError(err, 'firstName')}>
          <input className="input" value={f.firstName} onChange={set('firstName')} required maxLength={80} autoFocus />
        </Field>
        <Field label="Last name"><input className="input" value={f.lastName} onChange={set('lastName')} maxLength={80} /></Field>
        <Field label="Email" error={fieldError(err, 'email')}><input className="input" type="email" value={f.email} onChange={set('email')} /></Field>
        <Field label="Phone"><input className="input" value={f.phone} onChange={set('phone')} maxLength={32} placeholder="98765 43210" /></Field>
        <Field label="Job title"><input className="input" value={f.jobTitle} onChange={set('jobTitle')} maxLength={120} /></Field>
        <Field label="Company">
          <select className="input" value={f.accountId ?? ''} onChange={(e) => setF({ ...f, accountId: e.target.value ? Number(e.target.value) : null })}>
            <option value="">— None (individual) —</option>
            {(accounts.data?.items ?? []).map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
          </select>
        </Field>
        <SourceSelect value={f.sourceId} onChange={(sourceId) => setF({ ...f, sourceId })} />
        <OwnerSelect value={f.ownerId} onChange={(ownerId) => setF({ ...f, ownerId })} />
      </div>
      <Field label="Notes"><textarea className="input" rows={2} value={f.notes} onChange={set('notes')} /></Field>
    </FormShell>
  )
}

export function DealForm({ deal, accountId, contactId, onClose }: { deal?: Deal; accountId?: number; contactId?: number; onClose: () => void }) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const me = useAuth((s) => s.me!)
  const accounts = useQuery({ queryKey: ['accounts', 'picker'], queryFn: () => api.get<Page<Account>>('/accounts', { limit: 100 }) })
  const contacts = useQuery({ queryKey: ['contacts', 'picker'], queryFn: () => api.get<Page<Contact>>('/contacts', { limit: 100 }) })
  const [f, setF] = useState({
    title: deal?.title ?? '', amount: deal ? String(deal.amountMinor / 100) : '', expectedClose: deal?.expectedClose ?? '',
    accountId: deal?.accountId ?? accountId ?? null, contactId: deal?.contactId ?? contactId ?? null,
    sourceId: deal?.sourceId ?? null, ownerId: deal?.ownerId ?? me.user.id,
  })
  const [amountError, setAmountError] = useState<string>()
  const save = useMutation({
    mutationFn: (amountMinor: number) => {
      const body = { ...f, amountMinor, expectedClose: f.expectedClose || null, stageId: deal?.stageId, version: deal?.version }
      return deal ? api.put<Deal>(`/deals/${deal.id}`, body) : api.post<Deal>('/deals', body)
    },
    onSuccess: (saved) => {
      void client.invalidateQueries({ queryKey: ['deals'] })
      void client.invalidateQueries({ queryKey: ['board'] })
      onClose()
      if (!deal) navigate(`/deals/${saved.id}`)
    },
  })
  const submit = () => {
    const minor = parseMoney(f.amount)
    if (minor === null) {
      setAmountError('Enter an amount like 50000 or 50,000.50')
      return
    }
    setAmountError(undefined)
    save.mutate(minor)
  }
  const visibleContacts = (contacts.data?.items ?? []).filter((c) => !f.accountId || c.accountId === f.accountId || c.id === f.contactId)
  return (
    <FormShell title={deal ? 'Edit deal' : 'New deal'} onClose={onClose} onSubmit={submit}
      saving={save.isPending} error={save.error} path="/deals" submitLabel={deal ? 'Save' : 'Create deal'}>
      <Field label="Title" error={fieldError(save.error, 'title')}>
        <input className="input" value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} required maxLength={200} autoFocus placeholder="50 laptops for the Pune office" />
      </Field>
      <div className="grid grid-cols-2 gap-3">
        <Field label={`Amount (${me.tenant.currency.trim()})`} error={amountError ?? fieldError(save.error, 'amountMinor')}>
          <input className="input" inputMode="decimal" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} required placeholder="2,50,000" />
        </Field>
        <Field label="Expected close">
          <input className="input" type="date" value={f.expectedClose} onChange={(e) => setF({ ...f, expectedClose: e.target.value })} />
        </Field>
        <Field label="Account">
          <select className="input" value={f.accountId ?? ''} onChange={(e) => setF({ ...f, accountId: e.target.value ? Number(e.target.value) : null, contactId: null })}>
            <option value="">— None —</option>
            {(accounts.data?.items ?? []).map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
          </select>
        </Field>
        <Field label="Contact">
          <select className="input" value={f.contactId ?? ''} onChange={(e) => setF({ ...f, contactId: e.target.value ? Number(e.target.value) : null })}>
            <option value="">— None —</option>
            {visibleContacts.map((c) => <option key={c.id} value={c.id}>{c.fullName}</option>)}
          </select>
        </Field>
        <SourceSelect value={f.sourceId} onChange={(sourceId) => setF({ ...f, sourceId })} />
        <OwnerSelect value={f.ownerId} onChange={(ownerId) => setF({ ...f, ownerId })} />
      </div>
    </FormShell>
  )
}
