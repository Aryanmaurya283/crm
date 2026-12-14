/** Product identity in one place: change the name here and the whole app follows. */
export const BRAND_NAME = 'Pipewise'
export const BRAND_TAGLINE = 'Every lead, every call, every rupee, in one place.'

/**
 * The logo mark: three rising bars in the stage colours (Lead, Prospect, Client), the pipeline
 * moving towards a win. Mirrors public/favicon.svg.
 */
export function LogoMark({ size = 32, className = '' }: { size?: number; className?: string }) {
  return (
    <svg width={size} height={size} viewBox="0 0 32 32" fill="none" className={className} aria-hidden="true">
      <rect width="32" height="32" rx="8" fill="#18181b" />
      <rect x="7" y="17" width="4.5" height="8" rx="2.25" fill="#3d8bea" />
      <rect x="13.75" y="12" width="4.5" height="13" rx="2.25" fill="#f07a47" />
      <rect x="20.5" y="7" width="4.5" height="18" rx="2.25" fill="#22c58b" />
    </svg>
  )
}

/** Mark plus wordmark. tone="light" for dark backgrounds. */
export function Logo({ tone = 'dark', size = 32, subtitle }: { tone?: 'dark' | 'light'; size?: number; subtitle?: string }) {
  return (
    <span className="inline-flex items-center gap-2.5">
      <LogoMark size={size} className={tone === 'light' ? 'ring-1 ring-white/10 rounded-lg' : ''} />
      <span className="leading-tight">
        <span className={`block text-[15px] font-semibold tracking-tight ${tone === 'light' ? 'text-white' : 'text-zinc-900'}`}>
          {BRAND_NAME}
        </span>
        {subtitle && <span className={`block text-xs ${tone === 'light' ? 'text-zinc-400' : 'text-zinc-500'}`}>{subtitle}</span>}
      </span>
    </span>
  )
}
