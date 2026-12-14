import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle, CheckCircle2, RotateCcw, Send } from 'lucide-react'
import { useState } from 'react'
import { api } from '../api/http'
import { useLocale } from '../api/queries'
import type { EmailStatus, NotificationSettings, OutboxEmail } from '../api/types'
import { Button, Card, Empty, ErrorBox, Field, PageHeader, Spinner } from '../components/ui'
import { ago, dateTime } from '../lib/format'

const DAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']

/** Admins: is email being delivered, what was sent, and when follow-up emails may go out. */
export default function EmailSettings() {
  return (
    <div>
      <PageHeader title="Email" subtitle="Notification emails: delivery, history and working hours." />
      <div className="grid gap-6 lg:grid-cols-[1.4fr_1fr]">
        <div className="space-y-6">
          <Delivery />
          <History />
        </div>
        <div className="space-y-6">
          <WorkingHoursCard />
          <Rules />
        </div>
      </div>
    </div>
  )
}

function Delivery() {
  const client = useQueryClient()
  const [testSent, setTestSent] = useState(false)
  const status = useQuery({ queryKey: ['email', 'status'], queryFn: () => api.get<EmailStatus>('/admin/email/status'), refetchInterval: 15_000 })
  const refresh = () => void client.invalidateQueries({ queryKey: ['email'] })
  const test = useMutation({ mutationFn: () => api.post('/admin/email/test'), onSuccess: () => { setTestSent(true); refresh() } })
  const retry = useMutation({ mutationFn: () => api.post<number>('/admin/email/retry-failed'), onSuccess: refresh })

  if (status.isLoading) return <Card title="Delivery"><Spinner /></Card>
  const s = status.data
  if (!s) return <Card title="Delivery"><ErrorBox error={status.error} /></Card>
  return (
    <Card title="Delivery" actions={<Button size="sm" variant="secondary" onClick={() => test.mutate()} disabled={test.isPending}><Send size={13} /> Send me a test email</Button>}>
      <div className="flex items-start gap-3">
        {s.healthy
          ? <CheckCircle2 className="mt-0.5 shrink-0 text-client" size={20} />
          : <AlertTriangle className="mt-0.5 shrink-0 text-red-600" size={20} />}
        <div className="min-w-0 text-sm">
          <p className="font-medium">{s.healthy ? 'Emails are being delivered.' : 'Emails are not being delivered.'}</p>
          <p className="text-zinc-600">
            {s.server ? <>Sending through <span className="font-mono text-xs">{s.server}</span>.</>
              : 'No mail server is set up: emails are only written to the server log. Set MAIL_HOST on the server.'}
          </p>
          {s.pending > 0 && <p className="text-zinc-600">{s.pending} waiting to be sent{s.oldestPendingAt && <>, oldest queued {ago(s.oldestPendingAt)}</>}.</p>}
          {s.failedRecently > 0 && <p className="text-red-700">{s.failedRecently} failed in the last 7 days.</p>}
          {s.lastError && !s.healthy && <p className="mt-1 break-words rounded bg-red-50 px-2 py-1 font-mono text-xs text-red-800">{s.lastError}</p>}
        </div>
      </div>
      {s.failedRecently > 0 && (
        <div className="mt-4 flex items-center gap-3 border-t border-zinc-100 pt-3">
          <Button size="sm" onClick={() => retry.mutate()} disabled={retry.isPending}><RotateCcw size={13} /> Retry failed emails</Button>
          <span className="text-xs text-zinc-500">Fix the cause first (usually the mail password), then retry.</span>
        </div>
      )}
      {testSent && <p className="mt-3 text-sm text-zinc-600">Test email queued to your address. It should arrive within a minute; check Spam too.</p>}
      <ErrorBox error={test.error ?? retry.error} />
    </Card>
  )
}

function History() {
  const l = useLocale()
  const [filter, setFilter] = useState<'' | OutboxEmail['status']>('')
  const recent = useQuery({
    queryKey: ['email', 'recent', filter],
    queryFn: () => api.get<OutboxEmail[]>('/admin/email/recent', { status: filter || undefined }),
    refetchInterval: 15_000,
  })
  return (
    <Card title="Recent emails" bodyClassName="p-0" actions={
      <select className="input w-auto py-1 text-xs" value={filter} onChange={(e) => setFilter(e.target.value as typeof filter)}>
        <option value="">All</option>
        <option value="PENDING">Waiting</option>
        <option value="SENT">Sent</option>
        <option value="FAILED">Failed</option>
      </select>
    }>
      {recent.isLoading ? <Spinner /> : !recent.data?.length ? <Empty>No emails yet.</Empty> : (
        <ul className="divide-y divide-zinc-100">
          {recent.data.map((e) => (
            <li key={e.id} className="flex items-start gap-3 px-5 py-2.5 text-sm">
              <StatusDot status={e.status} />
              <div className="min-w-0 flex-1">
                <p className="truncate font-medium">{e.subject}</p>
                <p className="truncate text-xs text-zinc-500">
                  To {e.to} · <span title={dateTime(e.createdAt, l)}>{ago(e.sentAt ?? e.createdAt)}</span>
                  {e.status !== 'SENT' && e.attempts > 0 && <> · {e.attempts} attempt{e.attempts === 1 ? '' : 's'}</>}
                </p>
                {e.lastError && e.status !== 'SENT' && <p className="truncate font-mono text-xs text-red-700" title={e.lastError}>{e.lastError}</p>}
              </div>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

function StatusDot({ status }: { status: OutboxEmail['status'] }) {
  const style = { SENT: 'bg-client', PENDING: 'bg-amber-400', FAILED: 'bg-red-500' }[status]
  const label = { SENT: 'Sent', PENDING: 'Waiting', FAILED: 'Failed' }[status]
  return <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${style}`} title={label} aria-label={label} />
}

function WorkingHoursCard() {
  const settings = useQuery({ queryKey: ['notification-settings'], queryFn: () => api.get<NotificationSettings>('/settings/notifications') })
  if (!settings.data) return <Card title="Working hours">{settings.isLoading ? <Spinner /> : <ErrorBox error={settings.error} />}</Card>
  return <WorkingHoursForm key={JSON.stringify(settings.data)} settings={settings.data} />
}

function WorkingHoursForm({ settings }: { settings: NotificationSettings }) {
  const client = useQueryClient()
  const [start, setStart] = useState(settings.workdayStart)
  const [end, setEnd] = useState(settings.workdayEnd === '24:00' ? '23:59' : settings.workdayEnd)
  const [days, setDays] = useState(new Set(settings.workDays))
  const [newLeadAlerts, setNewLeadAlerts] = useState(settings.newLeadAlerts)
  const save = useMutation({
    mutationFn: () => api.put<NotificationSettings>('/settings/notifications', {
      workdayStart: start, workdayEnd: end === '23:59' ? '24:00' : end, workDays: [...days].sort(), newLeadAlerts,
    }),
    onSuccess: (data) => client.setQueryData(['notification-settings'], data),
  })
  const toggle = (d: number) => setDays((prev) => {
    const next = new Set(prev)
    if (next.has(d)) next.delete(d)
    else next.add(d)
    return next
  })
  return (
    <Card title="Working hours">
      <p className="mb-4 text-sm text-zinc-600">
        Emails go out only in these hours ({settings.timezone}), and SLA clocks only run in them. Emails due outside them wait and arrive together at the start of the next working day.
      </p>
      <div className="grid grid-cols-2 gap-3">
        <Field label="From"><input type="time" className="input" value={start} onChange={(e) => setStart(e.target.value)} /></Field>
        <Field label="Until"><input type="time" className="input" value={end} onChange={(e) => setEnd(e.target.value)} /></Field>
      </div>
      <div className="mt-3">
        <span className="label">Days</span>
        <div className="flex flex-wrap gap-1.5">
          {DAYS.map((name, i) => (
            <button key={name} type="button" onClick={() => toggle(i + 1)} aria-pressed={days.has(i + 1)}
              className={`rounded-md px-2.5 py-1 text-xs font-medium ring-1 transition ${days.has(i + 1) ? 'bg-zinc-900 text-white ring-zinc-900' : 'bg-white text-zinc-600 ring-zinc-200 hover:ring-zinc-300'}`}>
              {name}
            </button>
          ))}
        </div>
      </div>
      <label className="mt-4 flex cursor-pointer gap-2.5 text-sm">
        <input type="checkbox" className="mt-0.5 h-4 w-4 accent-zinc-900" checked={newLeadAlerts} onChange={(e) => setNewLeadAlerts(e.target.checked)} />
        <span><span className="font-medium">New-lead emails</span><span className="block text-zinc-500">Admins hear about every new lead, team managers about their team's.</span></span>
      </label>
      <div className="mt-4 flex items-center gap-3">
        <Button onClick={() => save.mutate()} disabled={save.isPending || days.size === 0 || !start || !end}>{save.isPending ? 'Saving…' : 'Save'}</Button>
        {save.isSuccess && <span className="text-sm text-zinc-500">Saved.</span>}
      </div>
      <ErrorBox error={save.error} />
    </Card>
  )
}

/** 5 -> "5 minutes", 60 -> "1 hour", 120 -> "2 hours" */
function minutes(m: number) {
  if (m % 60 === 0) return m === 60 ? '1 hour' : `${m / 60} hours`
  return m === 1 ? '1 minute' : `${m} minutes`
}

function Rules() {
  const settings = useQuery({ queryKey: ['notification-settings'], queryFn: () => api.get<NotificationSettings>('/settings/notifications') })
  const s = settings.data
  if (!s) return null
  const every = minutes(s.reminderIntervalMinutes)
  return (
    <Card title="What gets sent">
      <ol className="list-decimal space-y-1.5 pl-5 text-sm text-zinc-700">
        {s.dueSoonMinutes > 0 && <li><b>Due soon</b>: {minutes(s.dueSoonMinutes)} before a follow-up is due.</li>}
        <li><b>Overdue</b>: {s.overdueGraceMinutes > 0 ? `${minutes(s.overdueGraceMinutes)} after the due time` : 'as soon as the due time passes'}.</li>
        {s.maxReminders > 0 && (
          <li>
            <b>Reminder</b>: {s.maxReminders === 1 ? `once, ${every} later` : `every ${every}, up to ${s.maxReminders} times`}, while
            it stays undone. If that person gets an email about another follow-up sooner, the reminder comes in that email instead.
          </li>
        )}
        {s.escalateToManager && (
          <li>
            <b>Manager</b>: if it is still not done {minutes(s.escalateAfterMinutes)} after the overdue email, the team's manager is
            told once (the admins, when the person has no manager).
          </li>
        )}
      </ol>
      <p className="mt-3 text-sm text-zinc-700">
        Also: <b>new leads</b> {s.newLeadAlerts ? 'go to admins and the team manager' : 'are not announced (turned off)'};
        {' '}<b>SLA</b> warnings go to the owner, and a missed SLA to the owner and their manager.
      </p>
      <p className="mt-3 text-xs text-zinc-500">
        Everything due for one person goes in one email. Marking a follow-up done or changing its due time stops its emails.
        Each person can turn off "due soon" and reminder emails under their name. Timing is set on the server.
      </p>
    </Card>
  )
}
