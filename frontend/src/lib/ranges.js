/** Dashboard date ranges. Dates are yyyy-MM-dd strings in local time; both ends inclusive. */

export const PRESETS = [
  { key: 'thisMonth', label: 'This month' },
  { key: 'lastMonth', label: 'Last month' },
  { key: 'last7', label: 'Last 7 days' },
  { key: 'last30', label: 'Last 30 days' },
  { key: 'thisQuarter', label: 'This quarter' },
  { key: 'thisYear', label: 'This year' },
]

export function isoDate(d) {
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

export function presetRange(key, today = new Date()) {
  const y = today.getFullYear()
  const m = today.getMonth()
  const day = (yy, mm, dd) => isoDate(new Date(yy, mm, dd))
  const daysAgo = (n) => isoDate(new Date(y, m, today.getDate() - n))
  switch (key) {
    case 'lastMonth':
      return { from: day(y, m - 1, 1), to: day(y, m, 0) }
    case 'last7':
      return { from: daysAgo(6), to: isoDate(today) }
    case 'last30':
      return { from: daysAgo(29), to: isoDate(today) }
    case 'thisQuarter':
      return { from: day(y, m - (m % 3), 1), to: isoDate(today) }
    case 'thisYear':
      return { from: day(y, 0, 1), to: isoDate(today) }
    default:
      return { from: day(y, m, 1), to: isoDate(today) }
  }
}

/** The preset key matching this range, or 'custom'. */
export function matchPreset(range, today = new Date()) {
  const hit = PRESETS.find(({ key }) => {
    const p = presetRange(key, today)
    return p.from === range.from && p.to === range.to
  })
  return hit ? hit.key : 'custom'
}

const short = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' })
const long = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })
const parse = (s) => {
  const [yy, mm, dd] = s.split('-').map(Number)
  return new Date(yy, mm - 1, dd)
}

/** "1 Nov – 13 Nov 2026", or a single day. */
export function describeRange({ from, to }) {
  if (from === to) return long.format(parse(from))
  const sameYear = from.slice(0, 4) === to.slice(0, 4)
  return `${(sameYear ? short : long).format(parse(from))} – ${long.format(parse(to))}`
}

/** "November" for a yyyy-MM month. */
export function monthName(month) {
  const [yy, mm] = month.split('-').map(Number)
  return new Intl.DateTimeFormat('en-IN', { month: 'long' }).format(new Date(yy, mm - 1, 1))
}
