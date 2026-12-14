import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api/http'
import type { EmailPreferences, EmailStatus } from '../api/types'
import { useAuth } from '../stores/auth'
import { Button, ErrorBox, Modal, Spinner } from './ui'

/**
 * Shown to admins on every screen while emails are failing or stuck, so a wrong mail password is
 * noticed within minutes instead of when people say the reminders stopped.
 */
export function EmailProblemBanner() {
  const isAdmin = useAuth((s) => s.can('MANAGE_SETTINGS'))
  const status = useQuery({
    queryKey: ['email', 'status'],
    queryFn: () => api.get<EmailStatus>('/admin/email/status'),
    enabled: isAdmin,
    refetchInterval: 60_000,
  })
  if (!isAdmin || !status.data || status.data.healthy) return null
  return (
    <div className="flex items-center gap-2 border-b border-red-200 bg-red-50 px-4 py-2 text-sm text-red-800 sm:px-6 lg:px-8">
      <AlertTriangle size={15} className="shrink-0" />
      <span className="min-w-0 flex-1 truncate">
        Follow-up emails are not being delivered{status.data.lastError ? `: ${status.data.lastError}` : '.'}
      </span>
      <Link to="/email" className="shrink-0 font-medium underline">Fix it</Link>
    </div>
  )
}

/** Each person chooses which optional follow-up emails they get. */
export function EmailPreferencesDialog({ onClose }: { onClose: () => void }) {
  const prefs = useQuery({ queryKey: ['email-preferences'], queryFn: () => api.get<EmailPreferences>('/me/email-preferences') })
  return (
    <Modal title="Email preferences" onClose={onClose}>
      {prefs.data ? <PreferencesForm prefs={prefs.data} onClose={onClose} /> : prefs.isLoading ? <Spinner /> : <ErrorBox error={prefs.error} />}
    </Modal>
  )
}

function PreferencesForm({ prefs, onClose }: { prefs: EmailPreferences; onClose: () => void }) {
  const client = useQueryClient()
  const [dueSoon, setDueSoon] = useState(prefs.dueSoon)
  const [reminders, setReminders] = useState(prefs.reminders)
  const [newLeads, setNewLeads] = useState(prefs.newLeads)
  const leadsMatter = useAuth((s) => s.can('VIEW_TEAM_REPORTS'))
  const save = useMutation({
    mutationFn: () => api.put<EmailPreferences>('/me/email-preferences', { dueSoon, reminders, newLeads }),
    onSuccess: (data) => {
      client.setQueryData(['email-preferences'], data)
      onClose()
    },
  })
  return (
    <div className="space-y-4 text-sm">
      <p className="text-zinc-600">Emails about your follow-ups. They are sent only during working hours, combined into one email.</p>
      <Toggle checked={dueSoon} onChange={setDueSoon} title="Due soon" detail="A heads-up shortly before a follow-up is due." />
      <Toggle checked={reminders} onChange={setReminders} title="Reminders" detail="Repeated while an overdue follow-up stays undone." />
      {leadsMatter && (
        <Toggle checked={newLeads} onChange={setNewLeads} title="New leads"
          detail="When a lead is added: every lead for admins, your team's leads for managers." />
      )}
      <div className="flex gap-3">
        <input type="checkbox" checked disabled className="mt-0.5 h-4 w-4" />
        <div>
          <p className="font-medium text-zinc-500">Overdue alert</p>
          <p className="text-zinc-500">Always sent when a follow-up becomes overdue.</p>
        </div>
      </div>
      <ErrorBox error={save.error} />
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancel</Button>
        <Button onClick={() => save.mutate()} disabled={save.isPending}>{save.isPending ? 'Saving…' : 'Save'}</Button>
      </div>
    </div>
  )
}

function Toggle({ checked, onChange, title, detail }: { checked: boolean; onChange: (v: boolean) => void; title: string; detail: string }) {
  return (
    <label className="flex cursor-pointer gap-3">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} className="mt-0.5 h-4 w-4 accent-zinc-900" />
      <div>
        <p className="font-medium">{title}</p>
        <p className="text-zinc-500">{detail}</p>
      </div>
    </label>
  )
}
