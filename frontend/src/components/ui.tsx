import { Inbox, X, type LucideIcon } from 'lucide-react'
import { useEffect, useState, type ButtonHTMLAttributes, type ReactNode } from 'react'
import type { StageKind } from '../api/types'
import { useLive } from '../stores/live'

export function PageHeader({ title, subtitle, actions }: { title: string; subtitle?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="mb-6 flex flex-wrap items-end justify-between gap-3">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">{title}</h1>
        {subtitle && <p className="mt-1 text-sm text-zinc-500">{subtitle}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </div>
  )
}

export function Card({ title, actions, children, className = '', bodyClassName = 'p-5' }: {
  title?: ReactNode; actions?: ReactNode; children: ReactNode; className?: string; bodyClassName?: string
}) {
  return (
    <section className={`rounded-xl border border-zinc-200/80 bg-white shadow-xs ${className}`}>
      {(title || actions) && (
        <header className="flex items-center justify-between gap-2 border-b border-zinc-100 px-5 py-3.5">
          <h2 className="text-sm font-semibold text-zinc-900">{title}</h2>
          {actions}
        </header>
      )}
      <div className={bodyClassName}>{children}</div>
    </section>
  )
}

export function StatTile({ label, value, hint, icon: Icon }: { label: string; value: ReactNode; hint?: ReactNode; icon?: LucideIcon }) {
  return (
    <div className="rounded-xl border border-zinc-200/80 bg-white p-4 shadow-xs">
      <div className="flex items-center justify-between">
        <div className="text-[13px] font-medium text-zinc-500">{label}</div>
        {Icon && (
          <span className="flex h-7 w-7 items-center justify-center rounded-md bg-zinc-100 text-zinc-500">
            <Icon size={15} strokeWidth={1.75} />
          </span>
        )}
      </div>
      <div className="mt-2 text-[26px] font-semibold leading-none tracking-tight tabular-nums text-zinc-900">{value}</div>
      {hint && <div className="mt-2 text-xs text-zinc-500">{hint}</div>}
    </div>
  )
}

const BUTTON_VARIANTS = {
  primary: 'bg-zinc-900 text-white hover:bg-zinc-800 shadow-xs',
  secondary: 'border border-zinc-300 bg-white text-zinc-800 shadow-xs hover:bg-zinc-50',
  danger: 'bg-red-600 text-white hover:bg-red-700',
  ghost: 'text-zinc-600 hover:bg-zinc-100',
}

export function Button({ variant = 'primary', size = 'md', className = '', type = 'button', ...props }:
  ButtonHTMLAttributes<HTMLButtonElement> & { variant?: keyof typeof BUTTON_VARIANTS; size?: 'sm' | 'md' }) {
  const sizeClass = size === 'sm' ? 'px-2.5 py-1 text-xs' : 'px-3.5 py-2 text-sm'
  return (
    <button
      type={type}
      className={`inline-flex items-center justify-center gap-1.5 rounded-lg font-medium transition disabled:cursor-not-allowed disabled:opacity-50 ${sizeClass} ${BUTTON_VARIANTS[variant]} ${className}`}
      {...props}
    />
  )
}

export function Modal({ title, onClose, children, width = 'max-w-lg' }: { title: string; onClose: () => void; children: ReactNode; width?: string }) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])
  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center overflow-y-auto bg-zinc-950/40 p-4 pt-[8vh] backdrop-blur-[2px]" onMouseDown={onClose}>
      <div className={`w-full ${width} rounded-xl bg-white shadow-2xl ring-1 ring-zinc-900/5`} onMouseDown={(e) => e.stopPropagation()}>
        <div className="flex items-center justify-between border-b border-zinc-100 px-5 py-3.5">
          <h3 className="font-semibold tracking-tight">{title}</h3>
          <button type="button" onClick={onClose} className="rounded-md p-1 text-zinc-400 hover:bg-zinc-100 hover:text-zinc-700" aria-label="Close">
            <X size={18} />
          </button>
        </div>
        <div className="p-5">{children}</div>
      </div>
    </div>
  )
}

const KIND_STYLE: Record<StageKind, string> = {
  OPEN: 'bg-lead/10 text-lead ring-lead/30',
  WON: 'bg-client/10 text-[#0f7a53] ring-client/30',
  LOST: 'bg-zinc-100 text-zinc-600 ring-zinc-300',
}

const KIND_DOT: Record<StageKind, string> = { OPEN: 'bg-lead', WON: 'bg-client', LOST: 'bg-zinc-400' }

/** A deal's stage, with its name and a colour by kind (open / won / lost). */
export function StageBadge({ name, kind }: { name: string; kind: StageKind }) {
  return (
    <span className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-medium ring-1 ring-inset ${KIND_STYLE[kind]}`}>
      <span className={`h-1.5 w-1.5 rounded-full ${KIND_DOT[kind]}`} />
      {name}
    </span>
  )
}

export function Spinner({ label = 'Loading…' }: { label?: string }) {
  return (
    <div className="flex items-center justify-center gap-2 py-10 text-sm text-zinc-500">
      <span className="h-4 w-4 animate-spin rounded-full border-2 border-zinc-300 border-t-zinc-900" />
      {label}
    </div>
  )
}

export function ErrorBox({ error }: { error: unknown }) {
  if (!error) return null
  const message = error instanceof Error ? error.message : String(error)
  return <div className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700">{message}</div>
}

export function Empty({ children, icon: Icon = Inbox }: { children: ReactNode; icon?: LucideIcon }) {
  return (
    <div className="flex flex-col items-center gap-2 py-8 text-center text-sm text-zinc-500">
      <Icon size={22} strokeWidth={1.5} className="text-zinc-300" />
      {children}
    </div>
  )
}

export function LiveIndicator({ tone = 'light' }: { tone?: 'light' | 'dark' }) {
  const status = useLive((s) => s.status)
  const live = status === 'live'
  const colors = tone === 'dark'
    ? live ? 'bg-emerald-400/10 text-emerald-300' : 'bg-white/5 text-zinc-400'
    : live ? 'bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-600/20' : 'bg-zinc-100 text-zinc-500'
  return (
    <span className={`inline-flex items-center gap-1.5 rounded-full px-2 py-0.5 text-xs font-medium ${colors}`}>
      <span className="relative flex h-2 w-2">
        {live && <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-emerald-400 opacity-75" />}
        <span className={`relative inline-flex h-2 w-2 rounded-full ${live ? 'bg-emerald-500' : 'bg-zinc-400'}`} />
      </span>
      {live ? 'Live' : status === 'offline' ? 'Offline' : 'Connecting…'}
    </span>
  )
}

const AVATAR_COLORS = [
  'bg-sky-100 text-sky-800', 'bg-amber-100 text-amber-800', 'bg-emerald-100 text-emerald-800', 'bg-rose-100 text-rose-800',
  'bg-violet-100 text-violet-800', 'bg-teal-100 text-teal-800', 'bg-orange-100 text-orange-800', 'bg-indigo-100 text-indigo-800',
]

export function Avatar({ name, size = 'h-8 w-8 text-xs' }: { name?: string | null; size?: string }) {
  const n = name || '?'
  const initials = n.split(/\s+/).slice(0, 2).map((p) => p[0]?.toUpperCase()).join('')
  const hash = [...n].reduce((h, ch) => (h * 31 + ch.charCodeAt(0)) >>> 0, 7)
  return (
    <span className={`inline-flex shrink-0 items-center justify-center rounded-full font-semibold ${AVATAR_COLORS[hash % AVATAR_COLORS.length]} ${size}`}>
      {initials}
    </span>
  )
}

export function Field({ label, error, className = '', children }: { label: string; error?: string; className?: string; children: ReactNode }) {
  return (
    <label className={`block ${className}`}>
      <span className="label">{label}</span>
      {children}
      {error && <span className="mt-1 block text-xs text-red-600">{error}</span>}
    </label>
  )
}

/** "Load more" for cursor-paged lists. */
export function LoadMore({ hasMore, loading, onClick }: { hasMore: boolean; loading: boolean; onClick: () => void }) {
  if (!hasMore) return null
  return (
    <div className="flex justify-center p-3">
      <Button variant="secondary" size="sm" onClick={onClick} disabled={loading}>{loading ? 'Loading…' : 'Load more'}</Button>
    </div>
  )
}

/**
 * A short "how it works" strip at the top of a page: numbered steps and one real example. People can
 * hide it once they know; the choice is remembered in this browser.
 */
export function HowItWorks({ id, steps, example }: { id: string; steps: ReactNode[]; example?: ReactNode }) {
  const key = `how-it-works:${id}`
  const [open, setOpen] = useState(() => localStorage.getItem(key) !== 'hidden')
  const toggle = () => {
    localStorage.setItem(key, open ? 'hidden' : 'shown')
    setOpen(!open)
  }
  if (!open) {
    return <button type="button" onClick={toggle} className="mb-4 text-xs text-zinc-500 underline hover:text-zinc-800">How does this work?</button>
  }
  return (
    <section className="mb-6 rounded-xl border border-sky-100 bg-sky-50/70 p-4">
      <div className="flex items-center justify-between">
        <p className="text-sm font-semibold text-zinc-900">How it works</p>
        <button type="button" onClick={toggle} className="text-xs text-zinc-500 hover:underline">Hide</button>
      </div>
      <ol className="mt-3 grid gap-4 sm:grid-cols-3">
        {steps.map((s, i) => (
          <li key={i} className="flex gap-2.5 text-sm text-zinc-700">
            <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-zinc-900 text-xs font-medium text-white">{i + 1}</span>
            <span>{s}</span>
          </li>
        ))}
      </ol>
      {example && <p className="mt-3 border-t border-sky-100 pt-3 text-sm text-zinc-600"><b className="font-medium text-zinc-800">Example:</b> {example}</p>}
    </section>
  )
}
