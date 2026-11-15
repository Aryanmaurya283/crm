const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 })

/** ₹1,25,000 */
export function money(value) {
  return inr.format(Number(value || 0))
}

/** Compact Indian units for tight spaces: ₹4.3 Cr, ₹85 L, ₹45K. */
export function moneyShort(value) {
  const n = Number(value || 0)
  const trim = (x) => x.toFixed(x >= 10 ? 0 : 1).replace(/\.0$/, '')
  if (n >= 1e7) return `₹${trim(n / 1e7)} Cr`
  if (n >= 1e5) return `₹${trim(n / 1e5)} L`
  if (n >= 1e3) return `₹${trim(n / 1e3)}K`
  return inr.format(n)
}

const dateTime = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' })
const dateOnly = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })

export const formatDateTime = (iso) => (iso ? dateTime.format(new Date(iso)) : '—')
export const formatDate = (iso) => (iso ? dateOnly.format(new Date(iso)) : '—')

/** "just now", "5 min ago", "3 h ago", "2 d ago", then a date. */
export function timeAgo(iso) {
  if (!iso) return 'never'
  const seconds = Math.round((Date.now() - new Date(iso).getTime()) / 1000)
  if (seconds < 45) return 'just now'
  if (seconds < 3600) return `${Math.round(seconds / 60)} min ago`
  if (seconds < 86400) return `${Math.round(seconds / 3600)} h ago`
  if (seconds < 7 * 86400) return `${Math.round(seconds / 86400)} d ago`
  return formatDate(iso)
}

/** Value for <input type="datetime-local"> in local time. */
export function toLocalInput(date) {
  const d = new Date(date)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export const STAGES = ['LEAD', 'PROSPECT', 'CLIENT']
export const STAGE_LABEL = { LEAD: 'Lead', PROSPECT: 'Prospect', CLIENT: 'Client' }
export const ACTIVITY_TYPES = ['CALL', 'MEETING', 'EMAIL', 'NOTE']
export const ACTIVITY_LABEL = { CALL: 'Call', MEETING: 'Meeting', EMAIL: 'Email', NOTE: 'Note' }

export const SOURCES = ['WEBSITE', 'REFERRAL', 'WALK_IN', 'COLD_CALL', 'SOCIAL_MEDIA', 'EVENT', 'ADVERTISEMENT', 'OTHER']
export const SOURCE_LABEL = {
  WEBSITE: 'Website',
  REFERRAL: 'Referral',
  WALK_IN: 'Walk-in',
  COLD_CALL: 'Cold call',
  SOCIAL_MEDIA: 'Social media',
  EVENT: 'Event',
  ADVERTISEMENT: 'Advertisement',
  OTHER: 'Other',
}
