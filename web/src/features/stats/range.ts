import { dayNumber, minusMonths, parseIsoDate, toIsoDate, type CalendarDate } from './dates'

export type RangePreset = '3m' | '1y' | 'all'

export type StatsRange =
  | { readonly kind: 'preset'; readonly preset: RangePreset }
  | { readonly kind: 'custom'; readonly from: string; readonly to: string }

export const DEFAULT_RANGE: StatsRange = { kind: 'preset', preset: 'all' }

export const RANGE_PRESETS: readonly { preset: RangePreset; label: string }[] = [
  { preset: '3m', label: '3M' },
  { preset: '1y', label: '1Y' },
  { preset: 'all', label: 'All' },
]

const MONTHS_BACK: Readonly<Record<Exclude<RangePreset, 'all'>, number>> = { '3m': 3, '1y': 12 }

export type CustomRangeError = 'missing' | 'invalid' | 'inverted'

export const CUSTOM_RANGE_MESSAGES: Readonly<Record<CustomRangeError, string>> = {
  missing: 'Choose both dates.',
  invalid: 'Enter valid dates.',
  inverted: 'The start date must be on or before the end date.',
}

/** `null` when the pair can be sent. The server's own 400 for an inverted range stays reachable. */
export function validateCustomRange(from: string, to: string): CustomRangeError | null {
  if (from === '' || to === '') return 'missing'
  const start = parseIsoDate(from)
  const end = parseIsoDate(to)
  if (start === null || end === null) return 'invalid'
  return dayNumber(start) > dayNumber(end) ? 'inverted' : null
}

/**
 * The query string is user-editable and therefore a boundary, the rule `historyParams.ts` states for
 * the session list: anything unreadable falls back to the default rather than throwing.
 */
export function rangeFromParams(params: URLSearchParams): StatsRange {
  const range = params.get('range')
  if (range === '3m' || range === '1y') return { kind: 'preset', preset: range }
  if (range === 'custom') {
    const from = params.get('from') ?? ''
    const to = params.get('to') ?? ''
    if (validateCustomRange(from, to) === null) return { kind: 'custom', from, to }
  }
  return DEFAULT_RANGE
}

/** A new `URLSearchParams`; the one passed in is not modified. `All` is the absence of a param. */
export function writeRange(params: URLSearchParams, range: StatsRange): URLSearchParams {
  const next = new URLSearchParams(params)
  next.delete('range')
  next.delete('from')
  next.delete('to')
  if (range.kind === 'custom') {
    next.set('range', 'custom')
    next.set('from', range.from)
    next.set('to', range.to)
  } else if (range.preset !== 'all') {
    next.set('range', range.preset)
  }
  return next
}

export type QueryBounds = { readonly from: string | null; readonly to: string | null }

/** What the endpoint is asked for. `today` is the device's own calendar day (`todayIn`). */
export function queryBounds(range: StatsRange, today: CalendarDate): QueryBounds {
  if (range.kind === 'custom') return { from: range.from, to: range.to }
  if (range.preset === 'all') return { from: null, to: null }
  return { from: toIsoDate(minusMonths(today, MONTHS_BACK[range.preset])), to: toIsoDate(today) }
}
