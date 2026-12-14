/** Formatting in the company's locale and time zone (from /auth/me), not the browser's. */

export interface Locale {
  currency: string
  locale: string
  timezone: string
}

/** 185000000 paise → "₹18,50,000" (Indian grouping for en-IN). */
export function money(minor: number, l: Locale, decimals = false): string {
  return new Intl.NumberFormat(l.locale, {
    style: 'currency',
    currency: l.currency.trim(),
    maximumFractionDigits: decimals ? 2 : 0,
    minimumFractionDigits: decimals ? 2 : 0,
  }).format(minor / 100)
}

/** "₹18.5L" / "₹1.2Cr" for tight spaces (board columns, tiles) in Indian locales; compact otherwise. */
export function moneyShort(minor: number, l: Locale): string {
  return new Intl.NumberFormat(l.locale, {
    style: 'currency',
    currency: l.currency.trim(),
    notation: 'compact',
    maximumFractionDigits: 1,
  }).format(minor / 100)
}

/** User input "18,50,000.50" → 185000050 paise. Returns null when it is not a number. */
export function parseMoney(input: string): number | null {
  const cleaned = input.replace(/[^\d.]/g, '')
  if (!cleaned || !/^\d+(\.\d{0,2})?$/.test(cleaned)) return null
  const [whole, fraction = ''] = cleaned.split('.')
  return Number(whole) * 100 + Number(fraction.padEnd(2, '0'))
}

export function dateTime(iso: string, l: Locale): string {
  return new Intl.DateTimeFormat(l.locale, {
    timeZone: l.timezone,
    day: 'numeric',
    month: 'short',
    hour: 'numeric',
    minute: '2-digit',
  }).format(new Date(iso))
}

export function date(iso: string, l: Locale): string {
  return new Intl.DateTimeFormat(l.locale, { timeZone: l.timezone, day: 'numeric', month: 'short', year: 'numeric' })
    .format(new Date(iso))
}

/** "5 min ago", "3 h ago", "2 d ago". */
export function ago(iso: string, now = Date.now()): string {
  const s = Math.round((now - new Date(iso).getTime()) / 1000)
  if (s < 60) return 'just now'
  if (s < 3600) return `${Math.floor(s / 60)} min ago`
  if (s < 86400) return `${Math.floor(s / 3600)} h ago`
  return `${Math.floor(s / 86400)} d ago`
}

/** Value for <input type="datetime-local"> in the company's time zone. */
export function toLocalInput(iso: string, timezone: string): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(new Date(iso))
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? '00'
  return `${get('year')}-${get('month')}-${get('day')}T${get('hour')}:${get('minute')}`
}

/** "2026-11-20T15:30" typed in the company's time zone → ISO instant for the API. */
export function fromLocalInput(value: string, timezone: string): string {
  const asUtc = new Date(`${value}:00Z`)
  // The offset of that wall-clock time in the zone, found by formatting the instant back
  const back = new Date(toLocalInput(asUtc.toISOString(), timezone) + ':00Z')
  return new Date(asUtc.getTime() - (back.getTime() - asUtc.getTime())).toISOString()
}

/** "in 45 min", "2 h 10 min late" */
export function untilDue(dueAt: string, now = Date.now()): string {
  const minutes = Math.round((new Date(dueAt).getTime() - now) / 60_000)
  const abs = Math.abs(minutes)
  const text = abs < 60 ? `${abs} min` : abs < 48 * 60 ? `${Math.floor(abs / 60)} h ${abs % 60} min` : `${Math.floor(abs / 1440)} days`
  return minutes >= 0 ? `in ${text}` : `${text} late`
}
