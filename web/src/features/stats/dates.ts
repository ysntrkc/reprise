/**
 * Calendar dates — `performedOn`, `achievedOn`, a range bound — as the plain year/month/day they
 * are. None of these is an instant, and `new Date('2026-08-09')` reads one as UTC midnight, which is
 * still 8 August anywhere west of Greenwich. Every `LocalDate` in this feature goes through here.
 */
export type CalendarDate = { readonly year: number; readonly month: number; readonly day: number }

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/
const MS_PER_DAY = 86_400_000
const DAY_FORMAT = new Intl.DateTimeFormat('en-GB', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  timeZone: 'UTC',
})
const TIME_FORMAT = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit' })

const pad = (value: number): string => String(value).padStart(2, '0')

/** `null` for anything that is not a real calendar date written `YYYY-MM-DD`. */
export function parseIsoDate(value: string): CalendarDate | null {
  const match = ISO_DATE.exec(value)
  if (match === null) return null
  const date = { year: Number(match[1]), month: Number(match[2]), day: Number(match[3]) }
  // Round-trip through UTC so 2026-02-30 is refused rather than rolled into March.
  const probe = new Date(Date.UTC(date.year, date.month - 1, date.day))
  const real =
    probe.getUTCFullYear() === date.year &&
    probe.getUTCMonth() === date.month - 1 &&
    probe.getUTCDate() === date.day
  return real ? date : null
}

export function toIsoDate(date: CalendarDate): string {
  return `${String(date.year).padStart(4, '0')}-${pad(date.month)}-${pad(date.day)}`
}

/** Whole days since the epoch — an axis position, identical in every timezone. */
export function dayNumber(date: CalendarDate): number {
  return Date.UTC(date.year, date.month - 1, date.day) / MS_PER_DAY
}

/** The user's own calendar day at `now`, read in the device's timezone. */
export function todayIn(now: Date): CalendarDate {
  return { year: now.getFullYear(), month: now.getMonth() + 1, day: now.getDate() }
}

/** Calendar months back, the day clamped to the target month's length (31 May − 3 → 28/29 Feb). */
export function minusMonths(date: CalendarDate, months: number): CalendarDate {
  const index = date.year * 12 + (date.month - 1) - months
  const year = Math.floor(index / 12)
  const month = index - year * 12 + 1
  const lastDay = new Date(Date.UTC(year, month, 0)).getUTCDate()
  return { year, month, day: Math.min(date.day, lastDay) }
}

/** "9 Aug 2026". */
export function formatCalendarDay(date: CalendarDate): string {
  return DAY_FORMAT.format(new Date(Date.UTC(date.year, date.month - 1, date.day)))
}

/** `formatCalendarDay` for a wire string; an unreadable one is shown as sent rather than throwing. */
export function formatIsoDay(value: string): string {
  const date = parseIsoDate(value)
  return date === null ? value : formatCalendarDay(date)
}

/** "14:32", in the device's timezone — this one *is* an instant (a query's fetched-at time). */
export function formatTime(epochMs: number): string {
  return TIME_FORMAT.format(new Date(epochMs))
}

const SHORT_DAY_FORMAT = new Intl.DateTimeFormat('en-GB', {
  weekday: 'short', day: 'numeric', month: 'short', timeZone: 'UTC',
})

const DAY_MONTH_FORMAT = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', timeZone: 'UTC' })

/** "6 Oct", with no shift of the stored calendar date. */
export function formatDayMonth(isoDate: string): string {
  return DAY_MONTH_FORMAT.format(new Date(`${isoDate}T00:00:00Z`))
}

/** "Tue 6 Oct", with no shift of the stored calendar date. */
export function formatDay(isoDate: string): string {
  return SHORT_DAY_FORMAT.format(new Date(`${isoDate}T00:00:00Z`)).replace(',', '')
}
