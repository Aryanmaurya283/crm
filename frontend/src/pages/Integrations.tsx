import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle, Copy, KeyRound, Plus, RotateCcw, Send, Trash2, Webhook } from 'lucide-react'
import { useState } from 'react'
import { api } from '../api/http'
import { useLocale } from '../api/queries'
import type { WebhookDelivery, WebhookEndpoint, WebhookEndpointWithSecret, WebhookEventInfo } from '../api/types'
import { Button, Card, Empty, ErrorBox, Field, HowItWorks, Modal, PageHeader, Spinner } from '../components/ui'
import { ago, dateTime } from '../lib/format'

/** Plain names for the event codes the receiving system sees. */
const EVENT_LABEL: Record<string, string> = {
  'deal.created': 'Deal added',
  'deal.stage_changed': 'Stage changed',
  'deal.won': 'Deal won',
  'deal.lost': 'Deal lost',
  'deal.reopened': 'Deal reopened',
  'deal.updated': 'Deal edited',
  'deal.reassigned': 'New owner',
  'deal.deleted': 'Deal deleted',
  'deal.restored': 'Deal restored',
  'sla.breached': 'SLA missed',
  'workflow.triggered': 'Sent by a workflow',
  ping: 'Test message',
}

const label = (type: string) => EVENT_LABEL[type] ?? type

/** Admins connect other systems (e.g. the revenue system) with webhooks: Pipewise calls them when deals change. */
export default function Integrations() {
  const [adding, setAdding] = useState(false)
  const [secret, setSecret] = useState<WebhookEndpointWithSecret | null>(null)
  const [selected, setSelected] = useState<number | null>(null)
  const endpoints = useQuery({ queryKey: ['webhooks'], queryFn: () => api.get<WebhookEndpoint[]>('/admin/webhooks'), refetchInterval: 10_000 })
  const current = endpoints.data?.find((e) => e.id === selected) ?? endpoints.data?.[0]

  return (
    <div>
      <PageHeader title="Webhooks" subtitle="Send deal changes to your other software automatically, such as your revenue or accounts system."
        actions={<Button onClick={() => setAdding(true)}><Plus size={14} /> Connect a system</Button>} />
      <HowItWorks id="webhooks" steps={[
        <>The other system (for example your revenue software) gives you a <b>web address</b> to receive updates.</>,
        <>Add it here and tick <b>which changes</b> to send: a deal added, moved to another stage, won, lost…</>,
        <>From then on, every such change is <b>sent there within seconds</b>, with the deal's details. If that system is down, Pipewise tries again 7 times over about a day, then marks it “Failed” so you can send it again. After 10 failures in a row the connection is switched off and admins are emailed.</>,
      ]} example="Priya marks “Dealer CRM” as won. Seconds later the revenue system receives it and books ₹12,00,000; nobody types it in twice." />
      {endpoints.isLoading ? <Spinner /> : !endpoints.data?.length ? (
        <Card><Empty icon={Webhook}>No systems connected yet. Click “Connect a system” and paste the address the other system gave you.</Empty></Card>
      ) : (
        <div className="grid gap-6 lg:grid-cols-[1fr_1.3fr]">
          <div className="space-y-3">
            {endpoints.data.map((e) => (
              <EndpointCard key={e.id} endpoint={e} selected={current?.id === e.id} onSelect={() => setSelected(e.id)} onSecret={setSecret} />
            ))}
            <DeveloperNotes />
          </div>
          {current && <Deliveries endpoint={current} />}
        </div>
      )}
      <ErrorBox error={endpoints.error} />
      {adding && <EndpointDialog onClose={() => setAdding(false)} onCreated={(s) => { setAdding(false); setSecret(s); setSelected(s.endpoint.id) }} />}
      {secret && <SecretDialog value={secret} onClose={() => setSecret(null)} />}
    </div>
  )
}

function useEventTypes() {
  return useQuery({ queryKey: ['webhooks', 'events'], queryFn: () => api.get<WebhookEventInfo[]>('/admin/webhooks/events'), staleTime: Infinity })
}

function EndpointCard({ endpoint: e, selected, onSelect, onSecret }: {
  endpoint: WebhookEndpoint; selected: boolean; onSelect: () => void; onSecret: (s: WebhookEndpointWithSecret) => void
}) {
  const client = useQueryClient()
  const [editing, setEditing] = useState(false)
  const refresh = () => void client.invalidateQueries({ queryKey: ['webhooks'] })
  const test = useMutation({ mutationFn: () => api.post(`/admin/webhooks/${e.id}/test`), onSuccess: () => { onSelect(); refresh() } })
  const toggle = useMutation({ mutationFn: () => api.put(`/admin/webhooks/${e.id}`, { url: e.url, description: e.description, events: e.events, active: !e.active }), onSuccess: refresh })
  const rotate = useMutation({ mutationFn: () => api.post<WebhookEndpointWithSecret>(`/admin/webhooks/${e.id}/rotate-secret`), onSuccess: (s) => { refresh(); onSecret(s) } })
  const remove = useMutation({ mutationFn: () => api.delete(`/admin/webhooks/${e.id}`), onSuccess: refresh })
  const healthy = e.active && e.failed === 0 && e.consecutiveFailures === 0

  return (
    <section onClick={onSelect}
      className={`cursor-pointer rounded-xl border bg-white p-4 shadow-xs transition ${selected ? 'border-zinc-900' : 'border-zinc-200/80 hover:border-zinc-300'}`}>
      <div className="flex items-start gap-2">
        <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${!e.active ? 'bg-zinc-300' : healthy ? 'bg-client' : 'bg-amber-400'}`} />
        <div className="min-w-0 flex-1">
          <p className="font-medium">{e.description || 'Webhook'}</p>
          <p className="truncate font-mono text-xs text-zinc-600" title={e.url}>{e.url}</p>
          <p className="mt-1 text-xs text-zinc-600"><span className="text-zinc-500">Sends:</span> {e.events.map(label).join(', ')}</p>
          <p className="mt-1 text-xs text-zinc-500">
            {!e.active ? 'Switched off' : e.lastSuccessAt ? `Working · last sent ${ago(e.lastSuccessAt)}` : 'Nothing sent yet'}
            {e.pending > 0 && ` · ${e.pending} waiting`}
            {e.failed > 0 && <span className="text-red-600"> · {e.failed} failed this week</span>}
          </p>
          {e.disabledReason && !e.active && (
            <p className="mt-2 flex gap-1.5 rounded bg-red-50 px-2 py-1 text-xs text-red-800"><AlertTriangle size={13} className="mt-0.5 shrink-0" />{e.disabledReason}</p>
          )}
        </div>
      </div>
      <div className="mt-3 flex flex-wrap gap-1.5" onClick={(ev) => ev.stopPropagation()}>
        <Button size="sm" variant="secondary" onClick={() => test.mutate()} disabled={!e.active || test.isPending}><Send size={13} /> Send a test</Button>
        <Button size="sm" variant="secondary" onClick={() => setEditing(true)}>Edit</Button>
        <Button size="sm" variant="secondary" onClick={() => toggle.mutate()} disabled={toggle.isPending}>{e.active ? 'Turn off' : 'Turn on'}</Button>
        <Button size="sm" variant="secondary" title="Make a new signing secret" disabled={rotate.isPending}
          onClick={() => { if (confirm('Make a new security key? The other system must be given the new one at once, or it will reject the updates.')) rotate.mutate() }}>
          <KeyRound size={13} /> New key
        </Button>
        <button type="button" className="ml-auto rounded p-1.5 text-zinc-400 hover:bg-zinc-100 hover:text-red-600" aria-label="Delete webhook"
          onClick={() => { if (confirm(`Delete the webhook to ${e.url}? Its delivery log is deleted too.`)) remove.mutate() }}>
          <Trash2 size={14} />
        </button>
      </div>
      <ErrorBox error={test.error ?? toggle.error ?? rotate.error ?? remove.error} />
      {editing && <EndpointDialog endpoint={e} onClose={() => setEditing(false)} onCreated={() => setEditing(false)} />}
    </section>
  )
}

function EndpointDialog({ endpoint, onClose, onCreated }: {
  endpoint?: WebhookEndpoint; onClose: () => void; onCreated: (s: WebhookEndpointWithSecret) => void
}) {
  const client = useQueryClient()
  const types = useEventTypes()
  const [url, setUrl] = useState(endpoint?.url ?? 'https://')
  const [description, setDescription] = useState(endpoint?.description ?? '')
  const [events, setEvents] = useState(new Set(endpoint?.events ?? ['deal.stage_changed', 'deal.won', 'deal.lost', 'deal.reopened']))
  const save = useMutation({
    mutationFn: () => {
      const body = { url, description, events: [...events], active: endpoint?.active ?? true }
      return endpoint
        ? api.put<WebhookEndpoint>(`/admin/webhooks/${endpoint.id}`, body).then((e) => ({ endpoint: e, secret: '' }))
        : api.post<WebhookEndpointWithSecret>('/admin/webhooks', body)
    },
    onSuccess: (s) => {
      void client.invalidateQueries({ queryKey: ['webhooks'] })
      onCreated(s)
    },
  })
  const toggle = (t: string) => setEvents((prev) => {
    const next = new Set(prev)
    if (next.has(t)) next.delete(t)
    else next.add(t)
    return next
  })
  return (
    <Modal title={endpoint ? 'Edit connection' : 'Connect a system'} onClose={onClose}>
      <div className="space-y-4 text-sm">
        <Field label="Web address (the other system gives you this)">
          <input className="input font-mono text-xs" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://revenue.example.com/hooks/pipewise" autoFocus />
        </Field>
        <Field label="Name"><input className="input" value={description} onChange={(e) => setDescription(e.target.value)} placeholder="Revenue system" /></Field>
        <div>
          <span className="label">Send it these changes</span>
          {types.isLoading ? <Spinner /> : (
            <div className="space-y-1.5">
              {types.data?.map((t) => (
                <label key={t.type} className="flex cursor-pointer gap-2.5">
                  <input type="checkbox" className="mt-0.5 h-4 w-4 accent-zinc-900" checked={events.has(t.type)} onChange={() => toggle(t.type)} />
                  <span><span className="font-medium">{label(t.type)}</span> <span className="text-zinc-500">· {t.description}</span></span>
                </label>
              ))}
            </div>
          )}
        </div>
        <ErrorBox error={save.error} />
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button onClick={() => save.mutate()} disabled={save.isPending || events.size === 0 || url.length < 9}>{save.isPending ? 'Saving…' : 'Save'}</Button>
        </div>
      </div>
    </Modal>
  )
}

function SecretDialog({ value, onClose }: { value: WebhookEndpointWithSecret; onClose: () => void }) {
  const [copied, setCopied] = useState(false)
  return (
    <Modal title="Security key" onClose={onClose}>
      <div className="space-y-3 text-sm">
        <p>Give this key to whoever runs the other system. With it, that system can check that each update really comes from Pipewise and not from someone pretending.</p>
        <div className="flex items-center gap-2 rounded-lg bg-zinc-50 p-2 ring-1 ring-zinc-200">
          <code className="min-w-0 flex-1 break-all text-xs">{value.secret}</code>
          <Button size="sm" variant="secondary" onClick={() => { void navigator.clipboard.writeText(value.secret); setCopied(true) }}>
            <Copy size={13} /> {copied ? 'Copied' : 'Copy'}
          </Button>
        </div>
        <p className="text-amber-700">It is shown only now. If it is lost, make a new one with “New key”.</p>
        <div className="flex justify-end"><Button onClick={onClose}>Done</Button></div>
      </div>
    </Modal>
  )
}

function Deliveries({ endpoint }: { endpoint: WebhookEndpoint }) {
  const l = useLocale()
  const client = useQueryClient()
  const [open, setOpen] = useState<number | null>(null)
  const deliveries = useQuery({
    queryKey: ['webhooks', endpoint.id, 'deliveries'],
    queryFn: () => api.get<WebhookDelivery[]>(`/admin/webhooks/${endpoint.id}/deliveries`),
    refetchInterval: 5_000,
  })
  const refresh = () => void client.invalidateQueries({ queryKey: ['webhooks'] })
  const retry = useMutation({ mutationFn: (id: number) => api.post(`/admin/webhooks/deliveries/${id}/retry`), onSuccess: refresh })
  const retryAll = useMutation({ mutationFn: () => api.post(`/admin/webhooks/${endpoint.id}/retry-failed`), onSuccess: refresh })

  return (
    <Card title={`What was sent to ${endpoint.description || 'this system'}`} bodyClassName="p-0"
      actions={endpoint.failed > 0 && endpoint.active
        ? <Button size="sm" onClick={() => retryAll.mutate()} disabled={retryAll.isPending}><RotateCcw size={13} /> Send failed ones again</Button>
        : undefined}>
      {deliveries.isLoading ? <Spinner /> : !deliveries.data?.length ? <Empty>Nothing sent yet. Click “Send a test”, or change a deal.</Empty> : (
        <ul className="divide-y divide-zinc-100">
          {deliveries.data.map((d) => (
            <li key={d.id} className="px-5 py-2.5 text-sm">
              <button type="button" className="flex w-full items-start gap-3 text-left" onClick={() => setOpen(open === d.id ? null : d.id)}>
                <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${{ SENT: 'bg-client', PENDING: 'bg-amber-400', FAILED: 'bg-red-500' }[d.status]}`} />
                <div className="min-w-0 flex-1">
                  <p className="font-medium">{label(d.eventType)}{dealName(d.payload) && <span className="font-normal text-zinc-500"> · {dealName(d.payload)}</span>}</p>
                  <p className="text-xs text-zinc-500">
                    {{ SENT: 'Delivered', PENDING: d.attempts > 0 ? 'Not received yet, will retry' : 'Sending…', FAILED: 'Failed, gave up' }[d.status]}
                    {' · '}<span title={dateTime(d.createdAt, l)}>{ago(d.createdAt)}</span>
                    {d.attempts > 1 && <> · {d.attempts} tries</>}
                    {d.status === 'PENDING' && d.nextAttemptAt && d.attempts > 0 && <> · next try {dateTime(d.nextAttemptAt, l)}</>}
                  </p>
                  {d.lastError && d.status !== 'SENT' && <p className="truncate font-mono text-xs text-red-700" title={d.lastError}>{d.lastError}</p>}
                </div>
              </button>
              {open === d.id && (
                <div className="mt-2 space-y-2 pl-5">
                  <p className="text-xs text-zinc-500">
                    Technical: <span className="font-mono">{d.eventType}</span>
                    {d.responseCode != null && <> · answered HTTP {d.responseCode}</>}
                    {d.durationMs != null && <> · in {d.durationMs} ms</>}
                  </p>
                  <pre className="max-h-72 overflow-auto rounded-lg bg-zinc-950 p-3 text-xs text-zinc-100">{pretty(d.payload)}</pre>
                  {d.status !== 'PENDING' && <Button size="sm" variant="secondary" onClick={() => retry.mutate(d.id)} disabled={retry.isPending}><RotateCcw size={13} /> Send again</Button>}
                </div>
              )}
            </li>
          ))}
        </ul>
      )}
      <ErrorBox error={deliveries.error ?? retry.error ?? retryAll.error} />
    </Card>
  )
}

/** The deal's name from a sent message, to show what it was about. */
function dealName(json: string): string | null {
  try {
    const title = JSON.parse(json)?.data?.deal?.title
    return typeof title === 'string' ? title : null
  } catch {
    return null
  }
}

function pretty(json: string) {
  try {
    return JSON.stringify(JSON.parse(json), null, 2)
  } catch {
    return json
  }
}

function DeveloperNotes() {
  return (
    <details className="rounded-xl border border-zinc-200/80 bg-white px-5 py-3 text-sm shadow-xs">
      <summary className="cursor-pointer font-medium text-zinc-700">Technical notes for the other system's developer</summary>
      <ul className="mt-3 list-disc space-y-1.5 pl-5 text-xs text-zinc-600">
        <li>Pipewise sends an HTTPS <code>POST</code> with a JSON body: <code>id</code>, <code>type</code>, <code>createdAt</code>, <code>data.deal</code> (with amount, stage, owner, account).</li>
        <li>Check the <code>Pipewise-Signature</code> header: <code>t=…,v1=…</code>, where v1 is HMAC-SHA256 of <code>t.body</code> with the security key. Reject old <code>t</code> values.</li>
        <li>Answer with any 2xx within 10 seconds. Anything else is retried 7 times (after 1, 5 and 30 minutes, then 2, 5, 10 and 10 hours: about 28 hours), then marked failed; after 10 failed deliveries in a row the webhook is switched off and admins are emailed.</li>
        <li>The same event can arrive twice: ignore an <code>id</code> already processed. Use <code>data.deal.version</code> to ignore older news.</li>
      </ul>
    </details>
  )
}
