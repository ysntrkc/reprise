import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  dayNumber,
  formatCalendarDay as formatDay,
  formatIsoDay,
  minusMonths,
  parseIsoDate,
  todayIn,
  toIsoDate,
  type CalendarDate,
} from './dates'

const ORIGINAL_TZ = process.env.TZ

afterEach(() => {
  if (ORIGINAL_TZ === undefined) delete process.env.TZ
  else process.env.TZ = ORIGINAL_TZ
})

describe('parseIsoDate', () => {
  it('should_readTheCalendarFields_when_theDateIsReal', () => {
    // given / when / then
    expect(parseIsoDate('2026-08-09')).toEqual({ year: 2026, month: 8, day: 9 })
  })

  it('should_refuse_when_theDateDoesNotExistOrIsNotIso', () => {
    // given / when / then: 30 February must not roll over into March
    expect(parseIsoDate('2026-02-30')).toBeNull()
    expect(parseIsoDate('9 Aug 2026')).toBeNull()
    expect(parseIsoDate('2026-8-9')).toBeNull()
    expect(parseIsoDate('')).toBeNull()
  })
})

describe('toIsoDate', () => {
  it('should_padMonthAndDay_when_formatting', () => {
    // given / when / then
    expect(toIsoDate({ year: 2026, month: 2, day: 3 })).toBe('2026-02-03')
  })
})

describe('dayNumber', () => {
  it('should_countWholeDays_when_comparingTwoDates', () => {
    // given / when / then: 18 July to 9 August is 22 days
    expect(dayNumber({ year: 2026, month: 8, day: 9 }) - dayNumber({ year: 2026, month: 7, day: 18 })).toBe(22)
  })
})

describe('minusMonths', () => {
  it('should_keepTheDay_when_theTargetMonthHasIt', () => {
    // given / when / then
    expect(minusMonths({ year: 2026, month: 8, day: 11 }, 3)).toEqual({ year: 2026, month: 5, day: 11 })
  })

  it('should_clampToTheMonthsLastDay_when_theTargetMonthIsShorter', () => {
    // given / when / then
    expect(minusMonths({ year: 2026, month: 5, day: 31 }, 3)).toEqual({ year: 2026, month: 2, day: 28 })
    expect(minusMonths({ year: 2028, month: 5, day: 31 }, 3)).toEqual({ year: 2028, month: 2, day: 29 })
  })

  it('should_crossTheYearBoundary_when_goingBackATwelvemonth', () => {
    // given / when / then
    expect(minusMonths({ year: 2026, month: 2, day: 28 }, 12)).toEqual({ year: 2025, month: 2, day: 28 })
    expect(minusMonths({ year: 2028, month: 2, day: 29 }, 12)).toEqual({ year: 2027, month: 2, day: 28 })
    expect(minusMonths({ year: 2026, month: 1, day: 15 }, 3)).toEqual({ year: 2025, month: 10, day: 15 })
  })
})

describe('todayIn', () => {
  it('should_readTheLocalCalendarDate_when_given_an_instant', () => {
    // given: 23:30 on 9 August in Los Angeles is already 10 August in UTC
    process.env.TZ = 'America/Los_Angeles'
    const lateEvening = new Date('2026-08-10T06:30:00Z')

    // when / then: "today" is the user's own day, not Greenwich's
    expect(todayIn(lateEvening)).toEqual({ year: 2026, month: 8, day: 9 })
  })
})

describe('formatDay', () => {
  it('should_showTheStoredDay_when_theDeviceIsWestOfUtc', () => {
    // given: the trap this module exists to avoid — new Date('2026-08-09') is UTC midnight, which
    // is still 8 August in Los Angeles
    process.env.TZ = 'America/Los_Angeles'
    expect(new Date('2026-08-09').getDate()).toBe(8)

    // when / then
    expect(formatDay({ year: 2026, month: 8, day: 9 })).toBe('9 Aug 2026')
    expect(formatIsoDay('2026-08-09')).toBe('9 Aug 2026')
  })

  it('should_passTheTextThrough_when_theIsoDateIsUnreadable', () => {
    // given / when / then: display never throws
    expect(formatIsoDay('garbage')).toBe('garbage')
  })
})

type DateCase = {
  name: string
  expected: unknown
  date: CalendarDate
  since: CalendarDate
  months: number
  value: string
  instant: string
  epochMs: number
  zone: string
}

describe('contract/stats-range.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/stats-range.json'), 'utf8')) as Record<string, DateCase[]>
  it.each(cases.minusMonths!)('minusMonths: $name', (c) => {
    expect(minusMonths(c.date, c.months)).toEqual(c.expected)
  })
  it.each(cases.parseIsoDate!)('parseIsoDate: $name', (c) => {
    expect(parseIsoDate(c.value)).toEqual(c.expected)
  })
  it.each(cases.toIsoDate!)('toIsoDate: $name', (c) => {
    expect(toIsoDate(c.date)).toEqual(c.expected)
  })
  it.each(cases.dayNumber!)('dayNumber: $name', (c) => {
    expect(dayNumber(c.date) - dayNumber(c.since)).toEqual(c.expected)
  })
  it.each(cases.todayIn!)('todayIn: $name', (c) => {
    process.env.TZ = c.zone
    expect(todayIn(new Date(c.instant))).toEqual(c.expected)
  })
})

describe('contract/stats-format.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/stats-format.json'), 'utf8')) as Record<string, DateCase[]>
  it.each(cases.formatCalendarDay!)('formatCalendarDay: $name', (c) => {
    expect(formatDay(c.date)).toEqual(c.expected)
  })
  it.each(cases.formatIsoDay!)('formatIsoDay: $name', (c) => {
    expect(formatIsoDay(c.value)).toEqual(c.expected)
  })
  it.each(cases.formatTime!)('formatTime: $name', async (c) => {
    process.env.TZ = c.zone
    // The formatter captures its timezone at module initialization.
    vi.resetModules()
    const { formatTime } = await import('./dates')
    expect(formatTime(c.epochMs)).toEqual(c.expected)
  })
})
