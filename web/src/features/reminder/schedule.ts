import type { Reminder } from './api'

/** ISO weekdays, as the server numbers them: 1 = Monday to 7 = Sunday. */
export const DAYS = [
  { value: 1, short: 'Mon', long: 'Monday' },
  { value: 2, short: 'Tue', long: 'Tuesday' },
  { value: 3, short: 'Wed', long: 'Wednesday' },
  { value: 4, short: 'Thu', long: 'Thursday' },
  { value: 5, short: 'Fri', long: 'Friday' },
  { value: 6, short: 'Sat', long: 'Saturday' },
  { value: 7, short: 'Sun', long: 'Sunday' },
] as const

/** What the first reminder starts as: three training days and an evening hour. */
export const DEFAULT_DAYS = [1, 3, 5]
export const DEFAULT_TIME = '18:00'

/** The Settings row's one fact: the schedule, or "Off". `undefined` while the list has not loaded. */
export function describeSchedule(reminders: Reminder[] | undefined): string | undefined {
  if (reminders === undefined) return undefined
  const reminder = reminders[0]
  if (reminder === undefined || !reminder.enabled) return 'Off'
  if (reminder.daysOfWeek.length === DAYS.length) return `Every day at ${reminder.timeOfDay}`
  const names = DAYS.filter((day) => reminder.daysOfWeek.includes(day.value)).map((day) => day.short)
  return `${names.join(' · ')} at ${reminder.timeOfDay}`
}

/** The days after pressing one, in week order; `null` when that would leave none (the server needs one). */
export function toggleDay(days: number[], day: number): number[] | null {
  if (days.includes(day)) {
    const rest = days.filter((chosen) => chosen !== day)
    return rest.length === 0 ? null : rest
  }
  return [...days, day].sort((a, b) => a - b)
}

/** "Europe/Istanbul" -> "Istanbul": the zone's own city is what a person recognises. */
export const placeOf = (zone: string): string => (zone.split('/').at(-1) ?? zone).replace(/_/g, ' ')
