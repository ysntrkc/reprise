import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import {
  CUSTOM_RANGE_MESSAGES,
  DEFAULT_RANGE,
  queryBounds,
  rangeFromParams,
  validateCustomRange,
  writeRange,
  type StatsRange,
} from './range'
import type { CalendarDate } from './dates'

const TODAY = { year: 2026, month: 8, day: 11 }

describe('queryBounds', () => {
  it('should_sendNoBounds_when_theRangeIsAll', () => {
    // given / when / then: the endpoint's own default is the caller's whole history
    expect(queryBounds(DEFAULT_RANGE, TODAY)).toEqual({ from: null, to: null })
  })

  it('should_goBackCalendarMonths_when_thePresetIs3mOr1y', () => {
    // given / when / then
    expect(queryBounds({ kind: 'preset', preset: '3m' }, TODAY)).toEqual({ from: '2026-05-11', to: '2026-08-11' })
    expect(queryBounds({ kind: 'preset', preset: '1y' }, TODAY)).toEqual({ from: '2025-08-11', to: '2026-08-11' })
  })

  it('should_clampTheStart_when_monthEndIsShorter', () => {
    // given / when / then
    expect(queryBounds({ kind: 'preset', preset: '3m' }, { year: 2026, month: 5, day: 31 })).toEqual({
      from: '2026-02-28',
      to: '2026-05-31',
    })
  })

  it('should_sendTheChosenDates_when_theRangeIsCustom', () => {
    // given / when / then
    expect(queryBounds({ kind: 'custom', from: '2026-01-01', to: '2026-03-31' }, TODAY)).toEqual({
      from: '2026-01-01',
      to: '2026-03-31',
    })
  })
})

describe('validateCustomRange', () => {
  it('should_acceptOneDayOrLonger_when_bothDatesAreReal', () => {
    // given / when / then
    expect(validateCustomRange('2026-01-01', '2026-03-31')).toBeNull()
    expect(validateCustomRange('2026-01-01', '2026-01-01')).toBeNull()
  })

  it('should_nameTheFault_when_theRangeCannotBeSent', () => {
    // given / when / then
    expect(validateCustomRange('', '2026-01-01')).toBe('missing')
    expect(validateCustomRange('2026-02-30', '2026-03-01')).toBe('invalid')
    expect(validateCustomRange('2026-03-01', '2026-01-01')).toBe('inverted')
  })

  it('should_haveASentenceForEveryFault_when_shown', () => {
    // given / when / then
    expect(CUSTOM_RANGE_MESSAGES).toEqual({
      missing: 'Choose both dates.',
      invalid: 'Enter valid dates.',
      inverted: 'The start date must be on or before the end date.',
    })
  })
})

describe('rangeFromParams', () => {
  it('should_readEachPreset_when_named', () => {
    // given / when / then
    expect(rangeFromParams(new URLSearchParams(''))).toEqual(DEFAULT_RANGE)
    expect(rangeFromParams(new URLSearchParams('range=3m'))).toEqual({ kind: 'preset', preset: '3m' })
    expect(rangeFromParams(new URLSearchParams('range=1y'))).toEqual({ kind: 'preset', preset: '1y' })
  })

  it('should_readACustomRange_when_itIsValid', () => {
    // given / when / then
    expect(rangeFromParams(new URLSearchParams('range=custom&from=2026-01-01&to=2026-03-31'))).toEqual({
      kind: 'custom',
      from: '2026-01-01',
      to: '2026-03-31',
    })
  })

  it('should_fallBackToAll_when_theUrlCannotBeRead', () => {
    // given / when / then: the query string is user-editable, so it is a boundary — never a throw
    for (const search of [
      'range=5y',
      'range=custom&from=2026-03-01&to=2026-01-01',
      'range=custom&from=2026-01-01',
      'range=custom&from=2026-02-30&to=2026-03-01',
    ]) {
      expect(rangeFromParams(new URLSearchParams(search))).toEqual(DEFAULT_RANGE)
    }
  })
})

describe('writeRange', () => {
  it('should_keepOtherParamsAndDropStaleDates_when_switchingToAPreset', () => {
    // given
    const before = new URLSearchParams('metric=TOTAL_VOLUME&range=custom&from=2026-01-01&to=2026-03-31')

    // when
    const after = writeRange(before, { kind: 'preset', preset: '1y' })

    // then
    expect(after.toString()).toBe('metric=TOTAL_VOLUME&range=1y')
    expect(before.get('from')).toBe('2026-01-01')
  })

  it('should_omitTheRange_when_itIsTheDefault', () => {
    // given / when / then: an unfiltered view has a clean URL
    expect(writeRange(new URLSearchParams('range=3m'), DEFAULT_RANGE).toString()).toBe('')
  })

  it('should_writeBothDates_when_theRangeIsCustom', () => {
    // given / when / then
    expect(writeRange(new URLSearchParams(''), { kind: 'custom', from: '2026-01-01', to: '2026-03-31' }).toString()).toBe(
      'range=custom&from=2026-01-01&to=2026-03-31',
    )
  })
})

type RangeCase = {
  name: string
  expected: unknown
  from: string
  to: string
  params: Record<string, string>
  range: StatsRange
  today: CalendarDate
}

describe('contract/stats-range.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/stats-range.json'), 'utf8')) as Record<string, RangeCase[]>
  it.each(cases.validateCustomRange!)('validateCustomRange: $name', (c) => {
    expect(validateCustomRange(c.from, c.to)).toEqual(c.expected)
  })
  it.each(cases.CUSTOM_RANGE_MESSAGES!)('CUSTOM_RANGE_MESSAGES: $name', (c) => {
    expect(CUSTOM_RANGE_MESSAGES).toEqual(c.expected)
  })
  it.each(cases.rangeFromParams!)('rangeFromParams: $name', (c) => {
    expect(rangeFromParams(new URLSearchParams(c.params))).toEqual(c.expected)
  })
  it.each(cases.writeRange!)('writeRange: $name', (c) => {
    const before = new URLSearchParams(c.params)
    expect(Object.fromEntries(writeRange(before, c.range))).toEqual(c.expected)
    expect(Object.fromEntries(before)).toEqual(c.params)
  })
  it.each(cases.queryBounds!)('queryBounds: $name', (c) => {
    expect(queryBounds(c.range, c.today)).toEqual(c.expected)
  })
})
