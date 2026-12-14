import { describe, expect, it } from 'vitest'
import { ago, fromLocalInput, money, parseMoney, toLocalInput } from './format'

const india = { currency: 'INR', locale: 'en-IN', timezone: 'Asia/Kolkata' }

describe('money', () => {
  it('uses Indian grouping and paise', () => {
    expect(money(185000000, india)).toBe('₹18,50,000')
    expect(money(5050, india, true)).toBe('₹50.50')
  })

  it('parses what people type into paise without float errors', () => {
    expect(parseMoney('18,50,000')).toBe(185000000)
    expect(parseMoney('0.10')).toBe(10)
    expect(parseMoney('19.99')).toBe(1999)
    expect(parseMoney('abc')).toBeNull()
    expect(parseMoney('1.234')).toBeNull()
  })
})

describe('time', () => {
  it('reads and writes datetime inputs in the company zone, not the browser zone', () => {
    expect(toLocalInput('2026-11-17T09:30:00.000Z', 'Asia/Kolkata')).toBe('2026-11-17T15:00')
    expect(fromLocalInput('2026-11-17T15:00', 'Asia/Kolkata')).toBe('2026-11-17T09:30:00.000Z')
  })

  it('says how long ago', () => {
    const now = Date.parse('2026-11-17T12:00:00Z')
    expect(ago('2026-11-17T11:59:30Z', now)).toBe('just now')
    expect(ago('2026-11-17T11:00:00Z', now)).toBe('1 h ago')
    expect(ago('2026-11-15T12:00:00Z', now)).toBe('2 d ago')
  })
})
