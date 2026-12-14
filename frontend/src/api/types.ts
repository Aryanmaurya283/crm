/** Shapes returned by the v2 API (see Swagger at /swagger-ui.html). Money is always in minor units (paise). */

export type Role = 'ADMIN' | 'MANAGER' | 'REP'
export type Permission =
  | 'MANAGE_USERS' | 'MANAGE_TEAMS' | 'MANAGE_SETTINGS' | 'MANAGE_TARGETS' | 'VIEW_ALL_RECORDS'
  | 'VIEW_TEAM_RECORDS' | 'REASSIGN_RECORDS' | 'IMPORT_DATA' | 'EXPORT_DATA' | 'VIEW_TEAM_REPORTS' | 'VIEW_AUDIT_LOG'

export interface User {
  id: number
  name: string
  email: string
  role: Role
  teamId: number | null
  phone: string | null
  active: boolean
  lastLoginAt: string | null
  createdAt: string
  version: number
}

export interface Tenant {
  id: number
  name: string
  slug: string
  currency: string
  timezone: string
  locale: string
}

export interface Me {
  user: User
  tenant: Tenant
  permissions: Permission[]
}

export interface Page<T> {
  items: T[]
  nextCursor: string | null
}

export type StageKind = 'OPEN' | 'WON' | 'LOST'

export interface Stage {
  id: number
  name: string
  kind: StageKind
  position: number
  probability: number
  active: boolean
}

export interface Choice {
  id: number
  name: string
  active: boolean
}

export interface Settings {
  stages: Stage[]
  leadSources: Choice[]
  lostReasons: Choice[]
}

export interface Account {
  id: number
  name: string
  domain: string | null
  industry: string | null
  phone: string | null
  website: string | null
  city: string | null
  country: string | null
  sourceId: number | null
  ownerId: number
  customerSince: string | null
  notes: string | null
  createdAt: string
  updatedAt: string
  deletedAt: string | null
  version: number
}

export interface Contact {
  id: number
  firstName: string
  lastName: string | null
  fullName: string
  email: string | null
  phone: string | null
  jobTitle: string | null
  accountId: number | null
  accountName: string | null
  sourceId: number | null
  ownerId: number
  notes: string | null
  createdAt: string
  updatedAt: string
  version: number
}

export interface Deal {
  id: number
  title: string
  amountMinor: number
  currency: string
  stageId: number
  status: StageKind
  accountId: number | null
  accountName: string | null
  contactId: number | null
  contactName: string | null
  sourceId: number | null
  ownerId: number
  expectedClose: string | null
  stageChangedAt: string
  closedAt: string | null
  closedBy: number | null
  lostReasonId: number | null
  lostNote: string | null
  createdAt: string
  updatedAt: string
  version: number
}

export interface StageTotal {
  stageId: number
  count: number
  amountMinor: number
}

export type ActivityType = 'CALL' | 'MEETING' | 'EMAIL' | 'NOTE'

export interface Activity {
  id: number
  type: ActivityType
  body: string
  occurredAt: string
  durationMin: number | null
  userId: number
  accountId: number | null
  accountName: string | null
  contactId: number | null
  contactName: string | null
  dealId: number | null
  dealTitle: string | null
}

export type TaskStatus = 'OPEN' | 'OVERDUE' | 'DONE'

export interface Task {
  id: number
  title: string
  notes: string | null
  dueAt: string
  status: TaskStatus
  completedAt: string | null
  assigneeId: number
  accountId: number | null
  accountName: string | null
  contactId: number | null
  contactName: string | null
  dealId: number | null
  dealTitle: string | null
  version: number
}

export interface FeedItem {
  id: number
  at: string
  type: string
  entityType: string | null
  entityId: number | null
  actorId: number | null
  actorName: string | null
  summary: string
}

export interface DashboardRow {
  userId: number | null
  name: string
  dealsWon: number
  wonMinor: number
  targetRevenueMinor: number | null
  targetDealsWon: number | null
  dealsLost: number
  dealsCreated: number
  calls: number
  meetings: number
  emails: number
  notes: number
  followUpsDone: number
  followUpsOverdue: number
  openDeals: number
  pipelineMinor: number
  weightedPipelineMinor: number
}

export interface Dashboard {
  month: string
  currency: string
  timezone: string
  team: DashboardRow
  people: DashboardRow[]
}

export interface Target {
  userId: number
  name: string
  month: string
  revenueMinor: number | null
  dealsWon: number | null
}

export interface SearchHit {
  id: number
  label: string
  detail: string | null
}

export interface SearchResults {
  accounts: SearchHit[]
  contacts: SearchHit[]
  deals: SearchHit[]
}

export interface ImportResult {
  dryRun: boolean
  rows: number
  created: number
  duplicates: number
  accountsCreated: number
  failed: number
  errors: { line: number; message: string }[]
}

export interface NotificationSettings {
  workdayStart: string
  workdayEnd: string
  /** ISO weekday numbers: 1 = Monday ... 7 = Sunday */
  workDays: number[]
  timezone: string
  reminderIntervalMinutes: number
  maxReminders: number
  escalateToManager: boolean
  dueSoonMinutes: number
  overdueGraceMinutes: number
  /** The manager (or the admins) is told this long after the overdue email */
  escalateAfterMinutes: number
  /** Admins and team managers are emailed about new leads */
  newLeadAlerts: boolean
}

export interface EmailPreferences {
  dueSoon: boolean
  reminders: boolean
  newLeads: boolean
}

export interface EmailStatus {
  /** host:port of the mail server, or null when emails are only written to the server log */
  server: string | null
  healthy: boolean
  pending: number
  failedRecently: number
  oldestPendingAt: string | null
  lastError: string | null
}

export interface OutboxEmail {
  id: number
  to: string
  subject: string
  status: 'PENDING' | 'SENT' | 'FAILED'
  attempts: number
  lastError: string | null
  createdAt: string
  sentAt: string | null
}

// --- SLA ----------------------------------------------------------------------------------------

export type SlaKind = 'RESPONSE' | 'STAGE_TIME'
export type SlaStatus = 'ON_TRACK' | 'AT_RISK' | 'BREACHED' | 'MET' | 'MISSED' | 'CANCELLED'

export interface SlaPolicy {
  id: number
  stageId: number
  stage: string
  kind: SlaKind
  targetMinutes: number
  warnPercent: number
  active: boolean
  /** "first response within 2 working hours in Lead" */
  label: string
  running: number
}

export interface SlaTimer {
  id: number
  dealId: number
  deal: string
  account: string | null
  ownerId: number
  owner: string
  kind: SlaKind
  label: string
  startedAt: string
  dueAt: string
  endedAt: string | null
  status: SlaStatus
}

export interface SlaPersonResult {
  userId: number
  name: string
  met: number
  missed: number
  breachedNow: number
  running: number
  metPercent: number | null
  avgResponseMinutes: number | null
}

export interface SlaReport {
  days: number
  met: number
  missed: number
  breachedNow: number
  running: number
  metPercent: number | null
  people: SlaPersonResult[]
}

// --- Webhooks -----------------------------------------------------------------------------------

export interface WebhookEventInfo {
  type: string
  description: string
}

export interface WebhookEndpoint {
  id: number
  url: string
  description: string | null
  events: string[]
  active: boolean
  disabledReason: string | null
  /** The start and end of the signing secret, to tell secrets apart */
  secretHint: string
  createdAt: string
  lastSuccessAt: string | null
  consecutiveFailures: number
  pending: number
  failed: number
}

export interface WebhookEndpointWithSecret {
  endpoint: WebhookEndpoint
  secret: string
}

export interface WebhookDelivery {
  id: number
  eventType: string
  eventId: string | null
  status: 'PENDING' | 'SENT' | 'FAILED'
  attempts: number
  responseCode: number | null
  durationMs: number | null
  lastError: string | null
  createdAt: string
  deliveredAt: string | null
  nextAttemptAt: string | null
  payload: string
}

// --- Workflows ----------------------------------------------------------------------------------

export type WorkflowTrigger = 'DEAL_CREATED' | 'DEAL_STAGE_CHANGED' | 'DEAL_WON' | 'DEAL_LOST' | 'DEAL_IDLE' | 'SLA_BREACHED'
export type WorkflowField = 'AMOUNT' | 'STAGE' | 'FROM_STAGE' | 'SOURCE' | 'OWNER' | 'TEAM' | 'LOST_REASON'
export type WorkflowOp = 'AT_LEAST' | 'AT_MOST' | 'IS_ANY_OF' | 'IS_NONE_OF'
export type WorkflowActionType = 'CREATE_TASK' | 'SEND_EMAIL' | 'ASSIGN_OWNER' | 'ADD_NOTE' | 'SEND_WEBHOOK'
export type WorkflowPerson = 'OWNER' | 'MANAGER' | 'ADMINS' | 'USER'

export interface WorkflowCondition {
  field: WorkflowField
  op: WorkflowOp
  amountMinor?: number | null
  ids?: number[] | null
}

export interface WorkflowAction {
  type: WorkflowActionType
  title?: string | null
  dueInHours?: number | null
  assignee?: WorkflowPerson | null
  userId?: number | null
  recipients?: WorkflowPerson[] | null
  userIds?: number[] | null
  subject?: string | null
  body?: string | null
  assignMode?: 'ROUND_ROBIN' | 'FEWEST_OPEN_DEALS' | null
  endpointId?: number | null
}

export interface WorkflowInput {
  name: string
  description?: string | null
  trigger: WorkflowTrigger
  idleDays?: number | null
  conditions: WorkflowCondition[]
  actions: WorkflowAction[]
  active?: boolean
}

export interface WorkflowView extends WorkflowInput {
  id: number
  active: boolean
  pausedReason: string | null
  /** Plain-language lines: "When ...", "If ...", "Then ..." */
  summary: string[]
  createdAt: string
  lastRunAt: string | null
  runs7d: number
  failed7d: number
  throttled: number
}

export interface WorkflowRun {
  id: number
  dealId: number
  deal: string
  status: 'PENDING' | 'SUCCEEDED' | 'FAILED'
  attempts: number
  createdAt: string
  finishedAt: string | null
  result: string[]
  error: string | null
  context: Record<string, unknown>
}

export interface WorkflowPreview {
  deal: string
  matches: boolean
  conditions: { text: string; passed: boolean }[]
  actions: string[]
}

export interface Team {
  id: number
  name: string
  managerId: number | null
}
