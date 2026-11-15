import { afterEach, describe, expect, test, vi } from 'vitest'
import { qs } from './api'
import { money, moneyShort, timeAgo, toLocalInput } from './format'
import { describeRange, matchPreset, presetRange } from './ranges'

describe('money', () => {
  test('uses Indian digit grouping like the server', () => {
    expect(money(125000)).toBe('₹1,25,000')
    expect(money('12500000.00')).toBe('₹1,25,00,000')
    expect(money(null)).toBe('₹0')
  })

  test('compact form uses lakh and crore', () => {
    expect(moneyShort(43_30_000)).toBe('₹43 L')
    expect(moneyShort(3_85_000)).toBe('₹3.9 L')
    expect(moneyShort(2_50_00_000)).toBe('₹2.5 Cr')
    expect(moneyShort(75_000)).toBe('₹75K')
    expect(moneyShort(500)).toBe('₹500')
  })
})

describe('timeAgo', () => {
  afterEach(() => vi.useRealTimers())

  test('describes recent times relative to now', () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-11-13T12:00:00Z'))
    expect(timeAgo('2026-11-13T11:59:50Z')).toBe('just now')
    expect(timeAgo('2026-11-13T11:55:00Z')).toBe('5 min ago')
    expect(timeAgo('2026-11-13T09:00:00Z')).toBe('3 h ago')
    expect(timeAgo('2026-11-11T12:00:00Z')).toBe('2 d ago')
    expect(timeAgo(null)).toBe('never')
  })
})

describe('helpers', () => {
  test('qs drops empty values', () => {
    expect(qs({ q: 'acme', stage: '', ownerId: null, limit: 50 })).toBe('?q=acme&limit=50')
    expect(qs({ q: '' })).toBe('')
  })

  test('toLocalInput formats for datetime-local inputs', () => {
    expect(toLocalInput(new Date(2026, 0, 5, 9, 7))).toBe('2026-01-05T09:07')
  })
})

describe('date ranges', () => {
  const today = new Date(2026, 10, 13) // 13 Nov 2026

  test('presets resolve to inclusive local dates', () => {
    expect(presetRange('thisMonth', today)).toEqual({ from: '2026-11-01', to: '2026-11-13' })
    expect(presetRange('lastMonth', today)).toEqual({ from: '2026-10-01', to: '2026-10-31' })
    expect(presetRange('last7', today)).toEqual({ from: '2026-11-07', to: '2026-11-13' })
    expect(presetRange('thisQuarter', today)).toEqual({ from: '2026-10-01', to: '2026-11-13' })
    expect(presetRange('lastMonth', new Date(2026, 0, 15))).toEqual({ from: '2025-12-01', to: '2025-12-31' })
  })

  test('recognises presets and describes ranges', () => {
    expect(matchPreset({ from: '2026-10-01', to: '2026-10-31' }, today)).toBe('lastMonth')
    expect(matchPreset({ from: '2026-10-02', to: '2026-10-31' }, today)).toBe('custom')
    expect(describeRange({ from: '2026-11-01', to: '2026-11-13' })).toBe('1 Nov – 13 Nov 2026')
    expect(describeRange({ from: '2025-12-20', to: '2026-01-05' })).toBe('20 Dec 2025 – 5 Jan 2026')
  })
})
