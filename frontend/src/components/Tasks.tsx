import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Check, Plus, RotateCcw } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale, useUserNames, useUsers } from '../api/queries'
import type { Page, Task } from '../api/types'
import { dateTime, fromLocalInput } from '../lib/format'
import { useAuth } from '../stores/auth'
import type { RecordRef } from './Timeline'
import { Button, Card, Empty, ErrorBox, Field, Modal, Spinner } from './ui'

/** Open follow-ups for a record, with a button to plan one. */
export function RecordTasks({ record }: { record: RecordRef }) {
  const [adding, setAdding] = useState(false)
  const { data, isLoading } = useQuery({
    queryKey: ['tasks', 'OPEN', record],
    queryFn: () => api.get<Page<Task>>('/tasks', { ...record, view: 'OPEN', limit: 50 }),
  })
  return (
    <Card title="Follow-ups" actions={<Button size="sm" variant="secondary" onClick={() => setAdding(true)}><Plus size={13} /> Add</Button>}>
      {isLoading ? <Spinner /> : !data?.items.length ? <Empty>No open follow-ups.</Empty> : <TaskRows tasks={data.items} showRecord={false} />}
      {adding && <TaskForm record={record} onClose={() => setAdding(false)} />}
    </Card>
  )
}

export function TaskRows({ tasks, showRecord = true }: { tasks: Task[]; showRecord?: boolean }) {
  const l = useLocale()
  const names = useUserNames()
  const me = useAuth((s) => s.me?.user.id)
  const client = useQueryClient()
  const toggle = useMutation({
    mutationFn: (t: Task) => api.post(`/tasks/${t.id}/${t.status === 'DONE' ? 'reopen' : 'complete'}`),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['tasks'] })
      void client.invalidateQueries({ queryKey: ['dashboard'] })
    },
  })
  return (
    <ul className="divide-y divide-zinc-100">
      {tasks.map((t) => (
        <li key={t.id} className="flex items-start gap-3 py-2.5">
          <button type="button" onClick={() => toggle.mutate(t)} disabled={toggle.isPending}
            title={t.status === 'DONE' ? 'Reopen' : 'Mark done'}
            className={`mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-full border transition ${
              t.status === 'DONE' ? 'border-emerald-500 bg-emerald-500 text-white' : 'border-zinc-300 hover:border-zinc-900'}`}>
            {t.status === 'DONE' ? <Check size={12} /> : null}
          </button>
          <div className="min-w-0 flex-1">
            <div className={`text-sm ${t.status === 'DONE' ? 'text-zinc-400 line-through' : 'font-medium text-zinc-900'}`}>{t.title}</div>
            <div className="mt-0.5 flex flex-wrap gap-x-2 text-xs text-zinc-500">
              <span className={t.status === 'OVERDUE' ? 'font-medium text-red-600' : ''}>
                {t.status === 'OVERDUE' ? 'Overdue · ' : 'Due '}{dateTime(t.dueAt, l)}
              </span>
              {t.assigneeId !== me && <span>· {names.get(t.assigneeId) ?? 'Someone'}</span>}
              {showRecord && t.dealId && <Link className="link" to={`/deals/${t.dealId}`}>{t.dealTitle}</Link>}
              {showRecord && !t.dealId && t.accountId && <Link className="link" to={`/accounts/${t.accountId}`}>{t.accountName}</Link>}
              {showRecord && !t.dealId && !t.accountId && t.contactId && <Link className="link" to={`/contacts/${t.contactId}`}>{t.contactName}</Link>}
            </div>
          </div>
          {t.status === 'DONE' && <RotateCcw size={13} className="mt-1 text-zinc-300" />}
        </li>
      ))}
    </ul>
  )
}

export function TaskForm({ record = {}, onClose }: { record?: RecordRef; onClose: () => void }) {
  const l = useLocale()
  const client = useQueryClient()
  const me = useAuth((s) => s.me!)
  const canAssign = useAuth((s) => s.can('REASSIGN_RECORDS'))
  const { data: users } = useUsers()
  const [title, setTitle] = useState('')
  const [due, setDue] = useState('')
  const [notes, setNotes] = useState('')
  const [assigneeId, setAssigneeId] = useState(me.user.id)
  const save = useMutation({
    mutationFn: () => api.post('/tasks', { ...record, title, notes, dueAt: fromLocalInput(due, l.timezone), assigneeId }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['tasks'] })
      onClose()
    },
  })
  const submit = (e: FormEvent) => {
    e.preventDefault()
    save.mutate()
  }
  return (
    <Modal title="Plan a follow-up" onClose={onClose} width="max-w-md">
      <form onSubmit={submit} className="space-y-3">
        <ErrorBox error={save.error} />
        <Field label="What needs doing">
          <input className="input" value={title} onChange={(e) => setTitle(e.target.value)} required maxLength={255} autoFocus placeholder="Call back about the quote" />
        </Field>
        <Field label={`Due (${l.timezone})`}>
          <input className="input" type="datetime-local" value={due} onChange={(e) => setDue(e.target.value)} required />
        </Field>
        {canAssign && (
          <Field label="Assigned to">
            <select className="input" value={assigneeId} onChange={(e) => setAssigneeId(Number(e.target.value))}>
              {(users ?? []).filter((u) => u.active).map((u) => <option key={u.id} value={u.id}>{u.name}</option>)}
            </select>
          </Field>
        )}
        <Field label="Notes">
          <textarea className="input" value={notes} onChange={(e) => setNotes(e.target.value)} rows={2} />
        </Field>
        <div className="flex justify-end gap-2 pt-1">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" disabled={save.isPending}>{save.isPending ? 'Saving…' : 'Add follow-up'}</Button>
        </div>
      </form>
    </Modal>
  )
}
