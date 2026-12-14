import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle, ArrowDown, ArrowUp, FlaskConical, History, Plus, RotateCcw, Trash2, Workflow as WorkflowIcon, X } from 'lucide-react'
import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api/http'
import { useLocale, useSettings, useUsers } from '../api/queries'
import type {
  Deal, Page, Settings, Team, User, WebhookEndpoint, WorkflowAction, WorkflowActionType, WorkflowCondition, WorkflowField,
  WorkflowInput, WorkflowPerson, WorkflowPreview, WorkflowRun, WorkflowTrigger, WorkflowView,
} from '../api/types'
import { Button, Card, Empty, ErrorBox, Field, HowItWorks, Modal, PageHeader, Spinner } from '../components/ui'
import { ago, dateTime, money, type Locale } from '../lib/format'

const TRIGGERS: Record<WorkflowTrigger, string> = {
  DEAL_CREATED: 'A new deal (lead) is added',
  DEAL_STAGE_CHANGED: 'A deal moves to another stage',
  DEAL_WON: 'A deal is won',
  DEAL_LOST: 'A deal is lost',
  DEAL_IDLE: 'An open deal has no activity for some days',
  SLA_BREACHED: 'A deal misses its SLA',
}

const FIELDS: Record<WorkflowField, string> = {
  AMOUNT: 'Amount', STAGE: 'Stage', FROM_STAGE: 'Previous stage', SOURCE: 'Source', OWNER: 'Owner', TEAM: "Owner's team", LOST_REASON: 'Lost reason',
}

const ACTIONS: Record<WorkflowActionType, string> = {
  CREATE_TASK: 'Create a follow-up task',
  SEND_EMAIL: 'Send an email (to people in the company)',
  ASSIGN_OWNER: 'Assign the deal to someone',
  ADD_NOTE: "Add a note to the deal's timeline",
  SEND_WEBHOOK: 'Tell another system (webhook)',
}

/** What each {{placeholder}} becomes in a task title, email or note. */
const PLACEHOLDERS: [string, string][] = [
  ['deal', "the deal's name"], ['amount', 'its value, e.g. ₹12,00,000'], ['account', 'the company'], ['contact', 'the contact person'],
  ['owner', "the owner's name"], ['stage', 'its stage now'], ['previousStage', 'the stage it came from'], ['source', 'where the lead came from'],
  ['link', 'a link to open the deal'], ['idleDays', 'days without activity'], ['workflow', "this workflow's name"],
]

function fieldApplies(field: WorkflowField, trigger: WorkflowTrigger) {
  if (field === 'FROM_STAGE') return trigger === 'DEAL_STAGE_CHANGED'
  if (field === 'LOST_REASON') return trigger === 'DEAL_LOST'
  return true
}

/** Minor units per main unit (100 paise in a rupee). */
function minorPerUnit(l: Locale) {
  const digits = new Intl.NumberFormat(l.locale, { style: 'currency', currency: l.currency }).resolvedOptions().maximumFractionDigits ?? 2
  return 10 ** digits
}

export default function Workflows() {
  const [editing, setEditing] = useState<{ id?: number; input: WorkflowInput } | null>(null)
  const [runsOf, setRunsOf] = useState<WorkflowView | null>(null)
  const workflows = useQuery({ queryKey: ['workflows'], queryFn: () => api.get<WorkflowView[]>('/admin/workflows'), refetchInterval: 15_000 })
  const blank: WorkflowInput = { name: '', trigger: 'DEAL_CREATED', conditions: [], actions: [{ type: 'CREATE_TASK', title: '', dueInHours: 24, assignee: 'OWNER' }] }

  return (
    <div>
      <PageHeader title="Workflows" subtitle="Let Pipewise do routine work for you when something happens to a deal."
        actions={<Button onClick={() => setEditing({ input: blank })}><Plus size={14} /> New workflow</Button>} />
      <HowItWorks id="workflows" steps={[
        <><b>When</b> something happens to a deal: it is added, changes stage, is won or lost, goes quiet, or misses its SLA.</>,
        <><b>If</b> it matches your conditions, such as “worth at least ₹5,00,000” or “source is Website”. No conditions means every deal.</>,
        <><b>Then</b> Pipewise does the steps for you: create a task, email someone, assign an owner, add a note or tell another system.</>,
      ]} example="When a deal moves to Prospect, if it is worth at least ₹5,00,000, then give the owner a task “Send proposal” due in 4 hours and email their manager. Easiest start: pick a ready-made template at the bottom of this page." />
      <div className="space-y-6">
        {workflows.isLoading ? <Spinner /> : workflows.data?.length ? (
          <div className="grid gap-4 lg:grid-cols-2">
            {workflows.data.map((w) => (
              <RuleCard key={w.id} rule={w} onEdit={() => setEditing({ id: w.id, input: w })} onRuns={() => setRunsOf(w)} />
            ))}
          </div>
        ) : <Card><Empty icon={WorkflowIcon}>No workflows yet. Start from a template below, or build your own.</Empty></Card>}
        <ErrorBox error={workflows.error} />
        <Templates onPick={(input) => setEditing({ input })} />
      </div>
      {editing && <Editor id={editing.id} initial={editing.input} onClose={() => setEditing(null)} />}
      {runsOf && <Runs rule={runsOf} onClose={() => setRunsOf(null)} />}
    </div>
  )
}

function RuleCard({ rule: w, onEdit, onRuns }: { rule: WorkflowView; onEdit: () => void; onRuns: () => void }) {
  const client = useQueryClient()
  const refresh = () => void client.invalidateQueries({ queryKey: ['workflows'] })
  const toggle = useMutation({ mutationFn: () => api.put(`/admin/workflows/${w.id}`, { ...w, active: !w.active }), onSuccess: refresh })
  const remove = useMutation({ mutationFn: () => api.delete(`/admin/workflows/${w.id}`), onSuccess: refresh })
  return (
    <section className={`rounded-xl border bg-white p-4 shadow-xs ${w.active ? 'border-zinc-200/80' : 'border-dashed border-zinc-300'}`}>
      <div className="flex items-start gap-3">
        <div className="min-w-0 flex-1">
          <p className="font-medium">{w.name}</p>
          {w.description && <p className="text-xs text-zinc-500">{w.description}</p>}
        </div>
        <label className="flex cursor-pointer items-center gap-2 text-xs text-zinc-600">
          <input type="checkbox" className="h-4 w-4 accent-zinc-900" checked={w.active} onChange={() => toggle.mutate()} disabled={toggle.isPending} />
          {w.active ? 'On' : 'Off'}
        </label>
      </div>
      <ul className="mt-3 space-y-0.5 text-sm text-zinc-700">
        {w.summary.map((line, i) => <li key={i}><b className="font-medium">{line.split(' ')[0]}</b> {filled(line.split(' ').slice(1).join(' '))}</li>)}
      </ul>
      {w.pausedReason && !w.active && (
        <p className="mt-3 flex gap-1.5 rounded bg-red-50 px-2 py-1 text-xs text-red-800"><AlertTriangle size={13} className="mt-0.5 shrink-0" />{w.pausedReason}</p>
      )}
      {w.throttled > 0 && (
        <p className="mt-2 text-xs text-amber-700">Skipped {w.throttled} times because it ran too often in an hour (a burst, such as a big import).</p>
      )}
      <div className="mt-3 flex flex-wrap items-center gap-1.5 border-t border-zinc-100 pt-3">
        <span className="mr-auto text-xs text-zinc-500">
          {w.runs7d} runs this week{w.failed7d > 0 && <span className="text-red-600"> · {w.failed7d} failed</span>}
          {w.lastRunAt && <> · last {ago(w.lastRunAt)}</>}
        </span>
        <Button size="sm" variant="secondary" onClick={onRuns}><History size={13} /> Runs</Button>
        <Button size="sm" variant="secondary" onClick={onEdit}>Edit</Button>
        <button type="button" className="rounded p-1.5 text-zinc-400 hover:bg-zinc-100 hover:text-red-600" aria-label={`Delete ${w.name}`}
          onClick={() => { if (confirm(`Delete "${w.name}" and its run history? Switching it off keeps the history.`)) remove.mutate() }}>
          <Trash2 size={14} />
        </button>
      </div>
      <ErrorBox error={toggle.error ?? remove.error} />
    </section>
  )
}

/** Shows "{{account}}" in a rule's text as a small "company" label: it is filled in from each deal. */
function filled(text: string) {
  const meaning = Object.fromEntries(PLACEHOLDERS.map(([p]) => [p, p === 'account' ? 'company' : p === 'deal' ? 'deal name' : p === 'previousStage' ? 'previous stage' : p === 'idleDays' ? 'days quiet' : p]))
  return text.split(/(\{\{\w+\}\})/).map((part, i) => {
    const name = /^\{\{(\w+)\}\}$/.exec(part)?.[1]
    return name
      ? <span key={i} className="rounded bg-sky-100 px-1 text-xs text-sky-900" title={`Filled in from each deal: {{${name}}}`}>{meaning[name] ?? name}</span>
      : part
  })
}

// --- Templates ----------------------------------------------------------------------------------

function Templates({ onPick }: { onPick: (input: WorkflowInput) => void }) {
  const l = useLocale()
  const settings = useSettings()
  const users = useUsers()
  if (!settings.data || !users.data) return null
  const unit = minorPerUnit(l)
  const stage = (name: string) => settings.data.stages.find((s) => s.name === name)?.id
  const prospect = stage('Prospect') ?? settings.data.stages.find((s) => s.kind === 'OPEN')?.id
  const reps = users.data.filter((u) => u.active && u.role === 'REP').map((u) => u.id)
  const templates: { title: string; why: string; input: WorkflowInput }[] = [
    {
      title: 'Big deal reaches Prospect', why: 'Managers hear about large deals early; the owner gets a deadline for the proposal.',
      input: {
        name: 'Big deal reaches Prospect', trigger: 'DEAL_STAGE_CHANGED',
        conditions: [{ field: 'STAGE', op: 'IS_ANY_OF', ids: prospect ? [prospect] : [] }, { field: 'AMOUNT', op: 'AT_LEAST', amountMinor: 500_000 * unit }],
        actions: [
          { type: 'CREATE_TASK', title: 'Send proposal to {{account}}', dueInHours: 4, assignee: 'OWNER' },
          { type: 'SEND_EMAIL', recipients: ['MANAGER'], subject: 'Big deal in {{stage}}: {{deal}} ({{amount}})', body: '{{owner}} moved {{deal}} from {{previousStage}} to {{stage}}.\n\nOpen it: {{link}}' },
        ],
      },
    },
    {
      title: 'Share new leads fairly', why: 'Each new lead goes to the rep with the fewest open deals, with a first call due in 2 working hours.',
      input: {
        name: 'Share new leads fairly', trigger: 'DEAL_CREATED', conditions: [],
        actions: [
          { type: 'ASSIGN_OWNER', assignMode: 'FEWEST_OPEN_DEALS', userIds: reps },
          { type: 'CREATE_TASK', title: 'First call: {{deal}}', dueInHours: 2, assignee: 'OWNER' },
        ],
      },
    },
    {
      title: 'Won deal hand-off', why: 'Nothing falls through after the sale: a kick-off task, and the admins hear about the revenue.',
      input: {
        name: 'Won deal hand-off', trigger: 'DEAL_WON', conditions: [],
        actions: [
          { type: 'CREATE_TASK', title: 'Kick-off call with {{account}}', dueInHours: 8, assignee: 'OWNER' },
          { type: 'SEND_EMAIL', recipients: ['ADMINS'], subject: 'Won: {{deal}} ({{amount}})', body: '{{owner}} won {{deal}} for {{account}}: {{amount}}.\n\n{{link}}' },
        ],
      },
    },
    {
      title: 'Review large losses', why: 'The manager learns why big deals are lost, while it is fresh.',
      input: {
        name: 'Review large losses', trigger: 'DEAL_LOST', conditions: [{ field: 'AMOUNT', op: 'AT_LEAST', amountMinor: 100_000 * unit }],
        actions: [{ type: 'CREATE_TASK', title: 'Review the lost deal {{deal}} with {{owner}}', dueInHours: 24, assignee: 'MANAGER' }],
      },
    },
    {
      title: 'Nudge quiet deals', why: 'Open deals with no call, meeting, email or note for 5 days get a reminder and a task.',
      input: {
        name: 'Nudge quiet deals', trigger: 'DEAL_IDLE', idleDays: 5, conditions: [],
        actions: [
          { type: 'SEND_EMAIL', recipients: ['OWNER'], subject: '{{deal}} has gone quiet', body: 'There has been no activity on {{deal}} ({{account}}) for {{idleDays}} days.\n\nOpen it: {{link}}' },
          { type: 'CREATE_TASK', title: 'Follow up on {{deal}}', dueInHours: 4, assignee: 'OWNER' },
        ],
      },
    },
    {
      title: 'Missed SLA: manager steps in', why: 'When a lead waits too long, the manager gets a task to help.',
      input: {
        name: 'Missed SLA: manager steps in', trigger: 'SLA_BREACHED', conditions: [],
        actions: [{ type: 'CREATE_TASK', title: 'Help {{owner}} with {{deal}} (SLA missed)', dueInHours: 2, assignee: 'MANAGER' }],
      },
    },
  ]
  return (
    <Card title="Start from a template">
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {templates.map((t) => (
          <button key={t.title} type="button" onClick={() => onPick(t.input)}
            className="rounded-lg border border-zinc-200 p-3 text-left transition hover:border-zinc-400 hover:bg-zinc-50">
            <p className="text-sm font-medium">{t.title}</p>
            <p className="mt-1 text-xs text-zinc-500">{t.why}</p>
          </button>
        ))}
      </div>
    </Card>
  )
}

// --- Editor -------------------------------------------------------------------------------------

interface Choices {
  settings: Settings
  users: User[]
  teams: Team[]
  webhooks: WebhookEndpoint[]
}

function useChoices(): Choices | null {
  const settings = useSettings()
  const users = useUsers()
  const teams = useQuery({ queryKey: ['teams'], queryFn: () => api.get<Team[]>('/teams'), staleTime: 300_000 })
  const webhooks = useQuery({ queryKey: ['webhooks'], queryFn: () => api.get<WebhookEndpoint[]>('/admin/webhooks') })
  if (!settings.data || !users.data || !teams.data || !webhooks.data) return null
  return { settings: settings.data, users: users.data.filter((u) => u.active), teams: teams.data, webhooks: webhooks.data }
}

function options(field: WorkflowField, c: Choices): { id: number; name: string }[] {
  switch (field) {
    case 'STAGE': case 'FROM_STAGE': return c.settings.stages
    case 'SOURCE': return c.settings.leadSources
    case 'LOST_REASON': return c.settings.lostReasons
    case 'OWNER': return c.users
    case 'TEAM': return c.teams
    default: return []
  }
}

function Editor({ id, initial, onClose }: { id?: number; initial: WorkflowInput; onClose: () => void }) {
  const client = useQueryClient()
  const choices = useChoices()
  const [rule, setRule] = useState<WorkflowInput>(() => structuredClone(initial))
  const set = (patch: Partial<WorkflowInput>) => setRule((r) => ({ ...r, ...patch }))
  const save = useMutation({
    mutationFn: () => (id ? api.put(`/admin/workflows/${id}`, rule) : api.post('/admin/workflows', { ...rule, active: true })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['workflows'] })
      onClose()
    },
  })

  return (
    <Modal title={id ? 'Edit workflow' : 'New workflow'} onClose={onClose} width="max-w-3xl">
      {!choices ? <Spinner /> : (
        <div className="space-y-5 text-sm">
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Name"><input className="input" value={rule.name} onChange={(e) => set({ name: e.target.value })} placeholder="Big deal reaches Prospect" autoFocus /></Field>
            <Field label="Description (optional)"><input className="input" value={rule.description ?? ''} onChange={(e) => set({ description: e.target.value })} /></Field>
          </div>

          <Section n={1} title="When">
            <div className="flex flex-wrap items-end gap-3">
              <select className="input w-auto" value={rule.trigger}
                onChange={(e) => {
                  const trigger = e.target.value as WorkflowTrigger
                  set({ trigger, idleDays: trigger === 'DEAL_IDLE' ? rule.idleDays ?? 5 : null, conditions: rule.conditions.filter((c) => fieldApplies(c.field, trigger)) })
                }}>
                {(Object.keys(TRIGGERS) as WorkflowTrigger[]).map((t) => <option key={t} value={t}>{TRIGGERS[t]}</option>)}
              </select>
              {rule.trigger === 'DEAL_IDLE' && (
                <label className="flex items-center gap-2">
                  <input type="number" min={1} max={365} className="input w-20" value={rule.idleDays ?? 5} onChange={(e) => set({ idleDays: Number(e.target.value) })} /> days
                </label>
              )}
            </div>
            {rule.trigger === 'DEAL_IDLE' && <p className="mt-1 text-xs text-zinc-500">Checked every 15 minutes in working hours. A deal gets this once per quiet spell; logging any activity starts a new spell.</p>}
          </Section>

          <Section n={2} title="If (all must be true; leave empty for every deal)">
            <Conditions rule={rule} choices={choices} onChange={(conditions) => set({ conditions })} />
          </Section>

          <Section n={3} title="Then">
            <Actions actions={rule.actions} choices={choices} onChange={(actions) => set({ actions })} />
            <details className="mt-2 text-xs text-zinc-500">
              <summary className="cursor-pointer">Fill in deal details automatically: type a word in double curly brackets</summary>
              <p className="mt-1.5">For example <code className="rounded bg-zinc-100 px-1">{'Send proposal to {{account}}'}</code> becomes “Send proposal to Nirmal Textiles”.</p>
              <ul className="mt-1.5 grid gap-x-4 gap-y-0.5 sm:grid-cols-2">
                {PLACEHOLDERS.map(([p, meaning]) => <li key={p}><code className="rounded bg-zinc-100 px-1">{`{{${p}}}`}</code> {meaning}</li>)}
              </ul>
            </details>
          </Section>

          <TestPanel rule={rule} />

          <ErrorBox error={save.error} />
          <div className="flex justify-end gap-2 border-t border-zinc-100 pt-4">
            <Button variant="secondary" onClick={onClose}>Cancel</Button>
            <Button onClick={() => save.mutate()} disabled={save.isPending || !rule.name.trim() || rule.actions.length === 0}>
              {save.isPending ? 'Saving…' : id ? 'Save' : 'Save and switch on'}
            </Button>
          </div>
        </div>
      )}
    </Modal>
  )
}

function Section({ n, title, children }: { n: number; title: string; children: React.ReactNode }) {
  return (
    <div>
      <p className="mb-2 flex items-center gap-2 font-medium">
        <span className="flex h-5 w-5 items-center justify-center rounded-full bg-zinc-900 text-xs text-white">{n}</span>{title}
      </p>
      <div className="pl-7">{children}</div>
    </div>
  )
}

function Conditions({ rule, choices, onChange }: { rule: WorkflowInput; choices: Choices; onChange: (c: WorkflowCondition[]) => void }) {
  const l = useLocale()
  const unit = minorPerUnit(l)
  const update = (i: number, patch: Partial<WorkflowCondition>) => onChange(rule.conditions.map((c, j) => (j === i ? { ...c, ...patch } : c)))
  const fields = (Object.keys(FIELDS) as WorkflowField[]).filter((f) => fieldApplies(f, rule.trigger))
  return (
    <div className="space-y-2">
      {rule.conditions.map((c, i) => (
        <div key={i} className="flex flex-wrap items-start gap-2 rounded-lg bg-zinc-50 p-2">
          <select className="input w-auto" value={c.field}
            onChange={(e) => {
              const field = e.target.value as WorkflowField
              update(i, field === 'AMOUNT' ? { field, op: 'AT_LEAST', amountMinor: 0, ids: null } : { field, op: 'IS_ANY_OF', ids: [], amountMinor: null })
            }}>
            {fields.map((f) => <option key={f} value={f}>{FIELDS[f]}</option>)}
          </select>
          <select className="input w-auto" value={c.op} onChange={(e) => update(i, { op: e.target.value as WorkflowCondition['op'] })}>
            {c.field === 'AMOUNT'
              ? <><option value="AT_LEAST">is at least</option><option value="AT_MOST">is at most</option></>
              : <><option value="IS_ANY_OF">is</option><option value="IS_NONE_OF">is not</option></>}
          </select>
          {c.field === 'AMOUNT' ? (
            <label className="flex items-center gap-1.5">
              <input type="number" min={0} className="input w-40" value={(c.amountMinor ?? 0) / unit}
                onChange={(e) => update(i, { amountMinor: Math.round(Number(e.target.value) * unit) })} />
              <span className="text-xs text-zinc-500">{money(c.amountMinor ?? 0, l)}</span>
            </label>
          ) : (
            <Chips options={options(c.field, choices)} selected={c.ids ?? []} onChange={(ids) => update(i, { ids })} />
          )}
          <button type="button" className="ml-auto rounded p-1.5 text-zinc-400 hover:bg-zinc-200" aria-label="Remove condition"
            onClick={() => onChange(rule.conditions.filter((_, j) => j !== i))}><X size={14} /></button>
        </div>
      ))}
      {rule.conditions.length < 10 && (
        <Button size="sm" variant="secondary" onClick={() => onChange([...rule.conditions, { field: 'AMOUNT', op: 'AT_LEAST', amountMinor: 0 }])}>
          <Plus size={13} /> Add condition
        </Button>
      )}
    </div>
  )
}

function Chips({ options: opts, selected, onChange }: { options: { id: number; name: string }[]; selected: number[]; onChange: (ids: number[]) => void }) {
  return (
    <div className="flex max-w-md flex-wrap gap-1">
      {opts.map((o) => {
        const on = selected.includes(o.id)
        return (
          <button key={o.id} type="button" aria-pressed={on} onClick={() => onChange(on ? selected.filter((x) => x !== o.id) : [...selected, o.id])}
            className={`rounded-md px-2 py-1 text-xs ring-1 transition ${on ? 'bg-zinc-900 text-white ring-zinc-900' : 'bg-white text-zinc-600 ring-zinc-200 hover:ring-zinc-300'}`}>
            {o.name}
          </button>
        )
      })}
    </div>
  )
}

const DEFAULT_ACTION: Record<WorkflowActionType, WorkflowAction> = {
  CREATE_TASK: { type: 'CREATE_TASK', title: '', dueInHours: 24, assignee: 'OWNER' },
  SEND_EMAIL: { type: 'SEND_EMAIL', recipients: ['OWNER'], userIds: [], subject: '', body: '' },
  ASSIGN_OWNER: { type: 'ASSIGN_OWNER', assignMode: 'ROUND_ROBIN', userIds: [] },
  ADD_NOTE: { type: 'ADD_NOTE', body: '' },
  SEND_WEBHOOK: { type: 'SEND_WEBHOOK', endpointId: null },
}

function Actions({ actions, choices, onChange }: { actions: WorkflowAction[]; choices: Choices; onChange: (a: WorkflowAction[]) => void }) {
  const update = (i: number, patch: Partial<WorkflowAction>) => onChange(actions.map((a, j) => (j === i ? { ...a, ...patch } : a)))
  const moveBy = (i: number, d: number) => {
    const next = [...actions]
    ;[next[i], next[i + d]] = [next[i + d], next[i]]
    onChange(next)
  }
  return (
    <div className="space-y-2">
      {actions.map((a, i) => (
        <div key={i} className="rounded-lg border border-zinc-200 p-3">
          <div className="mb-2 flex items-center gap-2">
            <select className="input w-auto font-medium" value={a.type} onChange={(e) => onChange(actions.map((x, j) => (j === i ? DEFAULT_ACTION[e.target.value as WorkflowActionType] : x)))}>
              {(Object.keys(ACTIONS) as WorkflowActionType[]).map((t) => <option key={t} value={t}>{ACTIONS[t]}</option>)}
            </select>
            <span className="ml-auto" />
            {i > 0 && <button type="button" className="rounded p-1 text-zinc-400 hover:bg-zinc-100" aria-label="Move up" onClick={() => moveBy(i, -1)}><ArrowUp size={14} /></button>}
            {i < actions.length - 1 && <button type="button" className="rounded p-1 text-zinc-400 hover:bg-zinc-100" aria-label="Move down" onClick={() => moveBy(i, 1)}><ArrowDown size={14} /></button>}
            <button type="button" className="rounded p-1 text-zinc-400 hover:bg-zinc-100 hover:text-red-600" aria-label="Remove step" onClick={() => onChange(actions.filter((_, j) => j !== i))}><X size={14} /></button>
          </div>
          <ActionFields action={a} choices={choices} onChange={(patch) => update(i, patch)} />
        </div>
      ))}
      {actions.length < 5 && (
        <Button size="sm" variant="secondary" onClick={() => onChange([...actions, DEFAULT_ACTION.CREATE_TASK])}><Plus size={13} /> Add step</Button>
      )}
      {actions.length > 1 && <p className="text-xs text-zinc-500">Steps run in this order, all together: if one fails, none of them happen and the run is retried.</p>}
    </div>
  )
}

function ActionFields({ action: a, choices, onChange }: { action: WorkflowAction; choices: Choices; onChange: (p: Partial<WorkflowAction>) => void }) {
  const people = choices.users
  switch (a.type) {
    case 'CREATE_TASK':
      return (
        <div className="grid gap-2 sm:grid-cols-[2fr_1fr_1fr]">
          <Field label="Task title"><input className="input" value={a.title ?? ''} onChange={(e) => onChange({ title: e.target.value })} placeholder="Send proposal to {{account}}" /></Field>
          <Field label="Due in (working hours)"><input type="number" min={0} max={720} className="input" value={a.dueInHours ?? 24} onChange={(e) => onChange({ dueInHours: Number(e.target.value) })} /></Field>
          <Field label="For">
            <select className="input" value={a.assignee === 'USER' ? `u${a.userId}` : a.assignee ?? 'OWNER'}
              onChange={(e) => (e.target.value.startsWith('u') ? onChange({ assignee: 'USER', userId: Number(e.target.value.slice(1)) }) : onChange({ assignee: e.target.value as WorkflowPerson, userId: null }))}>
              <option value="OWNER">The deal's owner</option>
              <option value="MANAGER">The owner's manager</option>
              {people.map((u) => <option key={u.id} value={`u${u.id}`}>{u.name}</option>)}
            </select>
          </Field>
        </div>
      )
    case 'SEND_EMAIL': {
      const roles: { value: WorkflowPerson; label: string }[] = [{ value: 'OWNER', label: 'Owner' }, { value: 'MANAGER', label: "Owner's manager" }, { value: 'ADMINS', label: 'Admins' }]
      const recipients = a.recipients ?? []
      return (
        <div className="space-y-2">
          <div>
            <span className="label">To</span>
            <div className="flex flex-wrap gap-1">
              {roles.map((r) => {
                const on = recipients.includes(r.value)
                return (
                  <button key={r.value} type="button" aria-pressed={on} onClick={() => onChange({ recipients: on ? recipients.filter((x) => x !== r.value) : [...recipients, r.value] })}
                    className={`rounded-md px-2 py-1 text-xs ring-1 ${on ? 'bg-zinc-900 text-white ring-zinc-900' : 'bg-white text-zinc-600 ring-zinc-200'}`}>{r.label}</button>
                )
              })}
              <span className="mx-1 self-center text-xs text-zinc-400">and</span>
              <Chips options={people} selected={a.userIds ?? []} onChange={(userIds) => onChange({ userIds })} />
            </div>
          </div>
          <Field label="Subject"><input className="input" value={a.subject ?? ''} onChange={(e) => onChange({ subject: e.target.value })} placeholder="Big deal: {{deal}} ({{amount}})" /></Field>
          <Field label="Message"><textarea className="input min-h-24" value={a.body ?? ''} onChange={(e) => onChange({ body: e.target.value })} placeholder="{{owner}} moved {{deal}} to {{stage}}. {{link}}" /></Field>
        </div>
      )
    }
    case 'ASSIGN_OWNER':
      return (
        <div className="space-y-2">
          <Field label="How">
            <select className="input" value={a.assignMode ?? 'ROUND_ROBIN'} onChange={(e) => onChange({ assignMode: e.target.value as WorkflowAction['assignMode'] })}>
              <option value="ROUND_ROBIN">In turn (round robin)</option>
              <option value="FEWEST_OPEN_DEALS">To whoever has the fewest open deals</option>
            </select>
          </Field>
          <div><span className="label">Between</span><Chips options={people} selected={a.userIds ?? []} onChange={(userIds) => onChange({ userIds })} /></div>
          <p className="text-xs text-zinc-500">People who are deactivated later are skipped automatically.</p>
        </div>
      )
    case 'ADD_NOTE':
      return <Field label="Note"><textarea className="input min-h-16" value={a.body ?? ''} onChange={(e) => onChange({ body: e.target.value })} placeholder="Big deal: proposal due within 4 working hours." /></Field>
    case 'SEND_WEBHOOK':
      return choices.webhooks.length ? (
        <Field label="Webhook">
          <select className="input" value={a.endpointId ?? ''} onChange={(e) => onChange({ endpointId: Number(e.target.value) })}>
            <option value="" disabled>Choose…</option>
            {choices.webhooks.map((w) => <option key={w.id} value={w.id}>{w.description || w.url}</option>)}
          </select>
        </Field>
      ) : <p className="text-xs text-zinc-500">No webhooks yet. <Link className="underline" to="/integrations">Connect one under Webhooks</Link>.</p>
  }
}

function TestPanel({ rule }: { rule: WorkflowInput }) {
  const [q, setQ] = useState('')
  const [deal, setDeal] = useState<Deal | null>(null)
  const deals = useQuery({
    queryKey: ['deals', 'pick', q],
    queryFn: () => api.get<Page<Deal>>('/deals', { q: q || undefined, size: 6 }),
    enabled: !deal,
  })
  const preview = useMutation({ mutationFn: (d: Deal) => api.post<WorkflowPreview>('/admin/workflows/preview', { dealId: d.id, workflow: rule }) })
  const ruleKey = useMemo(() => JSON.stringify(rule), [rule])
  const [testedKey, setTestedKey] = useState('')
  const stale = preview.data && testedKey !== ruleKey
  const run = (d: Deal) => {
    setDeal(d)
    setTestedKey(ruleKey)
    preview.mutate(d)
  }
  return (
    <div className="rounded-lg bg-zinc-50 p-3">
      <p className="mb-2 flex items-center gap-1.5 font-medium"><FlaskConical size={14} /> Test on a deal <span className="font-normal text-zinc-500">(nothing is changed)</span></p>
      {!deal ? (
        <>
          <input className="input" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search deals…" />
          <ul className="mt-1 divide-y divide-zinc-100 rounded-lg bg-white">
            {deals.data?.items.map((d) => (
              <li key={d.id}><button type="button" className="w-full px-3 py-1.5 text-left hover:bg-zinc-50" onClick={() => run(d)}>{d.title}{d.accountName && <span className="text-zinc-500"> · {d.accountName}</span>}</button></li>
            ))}
          </ul>
        </>
      ) : (
        <div>
          <div className="mb-2 flex items-center gap-2">
            <span>On <b>{deal.title}</b></span>
            <Button size="sm" variant="secondary" onClick={() => run(deal)} disabled={preview.isPending}><RotateCcw size={13} /> {stale ? 'Test again (rule changed)' : 'Test again'}</Button>
            <button type="button" className="text-xs text-zinc-500 underline" onClick={() => { setDeal(null); preview.reset() }}>Other deal</button>
          </div>
          {preview.isPending && <Spinner />}
          {preview.data && (
            <div className={`space-y-2 ${stale ? 'opacity-50' : ''}`}>
              {preview.data.conditions.length > 0 && (
                <ul className="space-y-0.5">
                  {preview.data.conditions.map((c, i) => <li key={i} className={c.passed ? 'text-emerald-700' : 'text-red-700'}>{c.passed ? '✓' : '✗'} {c.text}</li>)}
                </ul>
              )}
              <p className="font-medium">{preview.data.matches ? 'It matches. It would:' : 'It does not match, so nothing would happen. If it matched, it would:'}</p>
              <ul className="list-disc space-y-0.5 pl-5 text-zinc-700">{preview.data.actions.map((a, i) => <li key={i}>{a}</li>)}</ul>
            </div>
          )}
          <ErrorBox error={preview.error} />
        </div>
      )}
    </div>
  )
}

// --- Runs ---------------------------------------------------------------------------------------

function Runs({ rule, onClose }: { rule: WorkflowView; onClose: () => void }) {
  const l = useLocale()
  const client = useQueryClient()
  const runs = useQuery({ queryKey: ['workflows', rule.id, 'runs'], queryFn: () => api.get<WorkflowRun[]>(`/admin/workflows/${rule.id}/runs`), refetchInterval: 5_000 })
  const retry = useMutation({ mutationFn: (id: number) => api.post(`/admin/workflows/runs/${id}/retry`), onSuccess: () => void client.invalidateQueries({ queryKey: ['workflows'] }) })
  return (
    <Modal title={`Runs · ${rule.name}`} onClose={onClose} width="max-w-2xl">
      {runs.isLoading ? <Spinner /> : !runs.data?.length ? <Empty>It has not run yet.</Empty> : (
        <ul className="max-h-[60vh] divide-y divide-zinc-100 overflow-auto text-sm">
          {runs.data.map((r) => (
            <li key={r.id} className="py-2.5">
              <div className="flex items-center gap-2">
                <span className={`h-2 w-2 shrink-0 rounded-full ${{ SUCCEEDED: 'bg-client', PENDING: 'bg-amber-400', FAILED: 'bg-red-500' }[r.status]}`} />
                <Link to={`/deals/${r.dealId}`} className="font-medium hover:underline" onClick={onClose}>{r.deal}</Link>
                <span className="ml-auto text-xs text-zinc-500" title={dateTime(r.createdAt, l)}>{ago(r.createdAt)}</span>
              </div>
              <ul className="mt-1 space-y-0.5 pl-4 text-xs text-zinc-600">{r.result.map((line, i) => <li key={i}>{line}</li>)}</ul>
              {r.error && <p className="mt-1 pl-4 font-mono text-xs text-red-700">{r.error}</p>}
              {r.status === 'FAILED' && <div className="mt-1 pl-4"><Button size="sm" variant="secondary" onClick={() => retry.mutate(r.id)} disabled={retry.isPending}><RotateCcw size={13} /> Run again</Button></div>}
            </li>
          ))}
        </ul>
      )}
      <ErrorBox error={runs.error ?? retry.error} />
    </Modal>
  )
}
