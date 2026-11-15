import { useState } from 'react'
import { api } from '../lib/api'
import { useAuth } from '../lib/auth'
import { SOURCES, SOURCE_LABEL, STAGES, STAGE_LABEL } from '../lib/format'
import { Button, ErrorBox, Field, Modal } from './ui'

const EMPTY = { name: '', company: '', email: '', phone: '', notes: '', stage: 'LEAD', source: 'OTHER', expectedValue: '', closedValue: '', ownerId: '' }

/** Create (client=null) or edit a client. Admins can pick the owner when creating. */
export function ClientFormModal({ client, marketingPersons = [], defaultStage = 'LEAD', onClose, onSaved }) {
  const { isAdmin } = useAuth()
  const [form, setForm] = useState(() =>
    client
      ? { ...EMPTY, ...nullsToEmpty(client) }
      : { ...EMPTY, stage: defaultStage, ownerId: marketingPersons[0]?.id ?? '' },
  )
  const [error, setError] = useState(null)
  const [saving, setSaving] = useState(false)
  const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }))

  async function submit(e) {
    e.preventDefault()
    setSaving(true)
    setError(null)
    const body = {
      name: form.name,
      company: form.company,
      email: form.email,
      phone: form.phone,
      notes: form.notes,
      stage: form.stage,
      source: form.source,
      expectedValue: form.expectedValue === '' ? 0 : Number(form.expectedValue),
      closedValue: form.closedValue === '' ? null : Number(form.closedValue),
      ownerId: isAdmin && !client && form.ownerId ? Number(form.ownerId) : null,
      // Lets the server reject the save if someone else changed the client since this form opened
      version: client ? client.version : null,
    }
    try {
      const saved = client ? await api.put(`/clients/${client.id}`, body) : await api.post('/clients', body)
      onSaved(saved)
    } catch (err) {
      setError(err)
      setSaving(false)
    }
  }

  return (
    <Modal title={client ? `Edit ${client.name}` : 'Add client'} onClose={onClose}>
      <form onSubmit={submit} className="space-y-4">
        <ErrorBox error={error} />
        <div className="grid grid-cols-2 gap-3">
          <Field label="Name *" className="col-span-2 sm:col-span-1">
            <input className="input" value={form.name} onChange={set('name')} required autoFocus />
          </Field>
          <Field label="Company" className="col-span-2 sm:col-span-1">
            <input className="input" value={form.company} onChange={set('company')} />
          </Field>
          <Field label="Email" className="col-span-2 sm:col-span-1">
            <input className="input" type="email" value={form.email} onChange={set('email')} />
          </Field>
          <Field label="Phone" className="col-span-2 sm:col-span-1">
            <input className="input" value={form.phone} onChange={set('phone')} />
          </Field>
          <Field label="Stage">
            <select className="input" value={form.stage} onChange={set('stage')}>
              {STAGES.map((s) => (
                <option key={s} value={s}>{STAGE_LABEL[s]}</option>
              ))}
            </select>
          </Field>
          <Field label="Lead source">
            <select className="input" value={form.source} onChange={set('source')}>
              {SOURCES.map((s) => (
                <option key={s} value={s}>{SOURCE_LABEL[s]}</option>
              ))}
            </select>
          </Field>
          <Field label="Expected deal value (₹)">
            <input className="input" type="number" min="0" step="0.01" value={form.expectedValue} onChange={set('expectedValue')} placeholder="0" />
          </Field>
          {form.stage === 'CLIENT' && (
            <Field label="Closed deal value (₹)" className="col-span-2">
              <input className="input" type="number" min="0" step="0.01" value={form.closedValue} onChange={set('closedValue')} placeholder="Defaults to the expected value" />
            </Field>
          )}
          {isAdmin && !client && (
            <Field label="Assign to *" className="col-span-2">
              <select className="input" value={form.ownerId} onChange={set('ownerId')} required>
                {marketingPersons.map((u) => (
                  <option key={u.id} value={u.id}>{u.name}</option>
                ))}
              </select>
            </Field>
          )}
          <Field label="Notes" className="col-span-2">
            <textarea className="input min-h-20" value={form.notes} onChange={set('notes')} />
          </Field>
        </div>
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" disabled={saving}>{saving ? 'Saving…' : client ? 'Save changes' : 'Add client'}</Button>
        </div>
      </form>
    </Modal>
  )
}

/** Asks for the closed deal value when a client is converted. */
export function ConvertModal({ client, onClose, onConfirm }) {
  const [value, setValue] = useState(String(client.expectedValue ?? ''))
  const [saving, setSaving] = useState(false)
  return (
    <Modal title={`Convert ${client.name} to Client`} onClose={onClose} width="max-w-sm">
      <form
        onSubmit={async (e) => {
          e.preventDefault()
          setSaving(true)
          try {
            await onConfirm(value === '' ? null : Number(value))
          } finally {
            setSaving(false)
          }
        }}
        className="space-y-4"
      >
        <Field label="Closed deal value (₹)">
          <input className="input" type="number" min="0" step="0.01" value={value} onChange={(e) => setValue(e.target.value)} autoFocus />
        </Field>
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" disabled={saving}>Mark as won</Button>
        </div>
      </form>
    </Modal>
  )
}

function nullsToEmpty(obj) {
  return Object.fromEntries(Object.entries(obj).map(([k, v]) => [k, v ?? '']))
}
