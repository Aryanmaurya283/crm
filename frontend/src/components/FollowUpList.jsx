import { AlertTriangle, Check, Clock } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../lib/api'
import { formatDateTime } from '../lib/format'
import { Button, Empty, StageBadge } from './ui'

/** Open follow-ups with a "Done" action. */
export function FollowUpList({ items, onChange, showClient = true, showOwner = false, empty = 'No follow-ups' }) {
  const [busyId, setBusyId] = useState(null)
  if (!items?.length) return <Empty>{empty}</Empty>

  async function done(id) {
    setBusyId(id)
    try {
      await api.patch(`/follow-ups/${id}/done`)
      onChange?.()
    } finally {
      setBusyId(null)
    }
  }

  return (
    <ul className="divide-y divide-zinc-100">
      {items.map((f) => (
        <li key={f.id} className="flex items-center gap-3 py-2.5">
          <div className="min-w-0 flex-1">
            <div className={`text-sm font-medium ${f.done ? 'text-zinc-400 line-through' : ''}`}>{f.title}</div>
            <div className="mt-0.5 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-zinc-500">
              <span className={`inline-flex items-center gap-1 ${f.overdue ? 'font-medium text-red-600' : ''}`}>
                {f.overdue ? <AlertTriangle size={12} /> : <Clock size={12} />}
                {f.overdue ? 'Overdue · ' : ''}
                {formatDateTime(f.dueAt)}
              </span>
              {showClient && (
                <>
                  ·
                  <Link to={`/clients/${f.clientId}`} className="link">{f.clientName}</Link>
                  <StageBadge stage={f.clientStage} />
                </>
              )}
              {showOwner && <span>· {f.userName}</span>}
            </div>
          </div>
          {!f.done && (
            <Button size="sm" variant="secondary" disabled={busyId === f.id} onClick={() => done(f.id)}>
              <Check size={13} /> Done
            </Button>
          )}
        </li>
      ))}
    </ul>
  )
}
