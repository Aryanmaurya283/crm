import { useState, type FormEvent } from 'react'
import { useSettings } from '../api/queries'
import { Button, Field, Modal } from './ui'

/** Losing a deal needs a reason from the company's list, so "why do we lose" can be reported on. */
export function LostDialog({ onClose, onConfirm }: { onClose: () => void; onConfirm: (reasonId: number, note: string) => void }) {
  const { data } = useSettings()
  const reasons = (data?.lostReasons ?? []).filter((r) => r.active)
  const [reasonId, setReasonId] = useState<number | ''>('')
  const [note, setNote] = useState('')
  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (reasonId) onConfirm(reasonId, note)
  }
  return (
    <Modal title="Why was it lost?" onClose={onClose} width="max-w-sm">
      <form onSubmit={submit} className="space-y-3">
        <Field label="Reason">
          <select className="input" value={reasonId} onChange={(e) => setReasonId(Number(e.target.value))} required autoFocus>
            <option value="">Choose…</option>
            {reasons.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}
          </select>
        </Field>
        <Field label="Note (optional)">
          <input className="input" value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="Went with a cheaper vendor" />
        </Field>
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="danger" disabled={!reasonId}>Mark lost</Button>
        </div>
      </form>
    </Modal>
  )
}
