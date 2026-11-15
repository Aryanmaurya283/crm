import {
  ArrowRightLeft,
  CalendarPlus,
  CircleCheck,
  FileUp,
  IndianRupee,
  LogIn,
  MessageSquareText,
  PencilLine,
  Repeat2,
  Trash2,
  UserPlus,
} from 'lucide-react'
import { Link } from 'react-router-dom'
import { formatDateTime, timeAgo } from '../lib/format'
import { Avatar, Empty } from './ui'

const TYPE_ICON = {
  CLIENT_CREATED: { icon: UserPlus, tone: 'bg-sky-50 text-sky-700' },
  CLIENT_UPDATED: { icon: PencilLine, tone: 'bg-zinc-100 text-zinc-600' },
  CLIENT_DELETED: { icon: Trash2, tone: 'bg-red-50 text-red-600' },
  STAGE_CHANGED: { icon: ArrowRightLeft, tone: 'bg-violet-50 text-violet-700' },
  DEAL_UPDATED: { icon: IndianRupee, tone: 'bg-amber-50 text-amber-700' },
  CLIENT_REASSIGNED: { icon: Repeat2, tone: 'bg-zinc-100 text-zinc-600' },
  ACTIVITY_LOGGED: { icon: MessageSquareText, tone: 'bg-emerald-50 text-emerald-700' },
  FOLLOW_UP_CREATED: { icon: CalendarPlus, tone: 'bg-orange-50 text-orange-700' },
  FOLLOW_UP_DONE: { icon: CircleCheck, tone: 'bg-emerald-50 text-emerald-700' },
  USER_LOGIN: { icon: LogIn, tone: 'bg-zinc-100 text-zinc-500' },
  CLIENTS_IMPORTED: { icon: FileUp, tone: 'bg-sky-50 text-sky-700' },
}

export function EventIcon({ type, size = 'h-7 w-7' }) {
  const { icon: Icon, tone } = TYPE_ICON[type] ?? TYPE_ICON.CLIENT_UPDATED
  return (
    <span className={`inline-flex shrink-0 items-center justify-center rounded-full ${tone} ${size}`}>
      <Icon size={14} strokeWidth={2} />
    </span>
  )
}

/**
 * Renders events newest-first. Ids in freshIds get a brief highlight so live arrivals stand out.
 * showActor=false is used on a client's own timeline, where the actor is still named in the text.
 */
export function EventFeed({ events, freshIds, showActor = true, linkUsers = false, empty = 'No activity yet' }) {
  if (!events?.length) return <Empty>{empty}</Empty>
  return (
    <ul className="divide-y divide-zinc-100">
      {events.map((e) => (
        <li key={e.id} className={`flex gap-3 px-1 py-3 ${freshIds?.has(e.id) ? 'flash-in' : ''}`}>
          {showActor ? (
            <span className="relative h-8 w-8 shrink-0">
              <Avatar name={e.actorName} />
              <span className="absolute -bottom-1 -right-1 rounded-full ring-2 ring-white">
                <EventIcon type={e.type} size="h-4.5 w-4.5 [&_svg]:h-2.5 [&_svg]:w-2.5" />
              </span>
            </span>
          ) : (
            <EventIcon type={e.type} />
          )}
          <div className="min-w-0 flex-1 text-sm">
            <p className="text-zinc-700">
              {linkUsers ? (
                <Link to={`/admin/team/${e.actorId}`} className="font-semibold text-zinc-900 hover:underline">
                  {e.actorName}
                </Link>
              ) : (
                <span className="font-semibold text-zinc-900">{e.actorName}</span>
              )}{' '}
              {e.clientId ? <EventMessage event={e} /> : e.message}
            </p>
            <p className="mt-0.5 text-xs text-zinc-500" title={formatDateTime(e.createdAt)}>
              {timeAgo(e.createdAt)}
            </p>
          </div>
        </li>
      ))}
    </ul>
  )
}

/** Turns the client's name inside the message into a link to the client. */
function EventMessage({ event }) {
  const name = event.clientName
  const at = name ? event.message.indexOf(name) : -1
  if (at < 0) return event.message
  return (
    <>
      {event.message.slice(0, at)}
      <Link to={`/clients/${event.clientId}`} className="link">
        {name}
      </Link>
      {event.message.slice(at + name.length)}
    </>
  )
}
