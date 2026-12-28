import type { MirroredRow } from '../../db/schema'
import { completedSession, hardSets } from '../balance/balance'
import { estimatedOneRepMax } from '../session/records'
import { dayNumber, toIsoDate, type CalendarDate } from '../stats/dates'

/** The window, ending on the last session, whose best estimate stands for current strength. */
const RECENT_BEST_DAYS = 28
/** Strength holds for about three weeks (research §A); nothing is claimed before this. */
const BANDS = [
  { fromDay: 21, lowPercent: 90, highPercent: 100 },
  { fromDay: 42, lowPercent: 85, highPercent: 95 },
  { fromDay: 84, lowPercent: 80, highPercent: 92 },
] as const
/** No study measures loss this far out, so the card shows no number beyond it. */
const LONG_BREAK_DAYS = 182

export type StrengthAfterBreak =
  | { kind: 'NONE' }
  | { kind: 'LONG_BREAK'; daysOff: number; lastTrained: string }
  | {
      kind: 'RANGE'
      daysOff: number
      lastTrained: string
      recentBestKg: number
      recentBestOn: string
      lowPercent: number
      highPercent: number
      lowKg: number
      highKg: number
    }

type TrainedDay = { day: number; date: CalendarDate; best: number | null }

const NONE: StrengthAfterBreak = { kind: 'NONE' }

function finite(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null
}

/** Positive load only: an assisted or unloaded set has no meaningful one-rep maximum. */
function estimate(set: Record<string, unknown>): number | null {
  const weight = finite(set.weightKg)
  const reps = finite(set.reps)
  if (weight === null || reps === null || weight <= 0 || !Number.isInteger(reps)) return null
  return estimatedOneRepMax(weight, reps)
}

function trainedDays(sessions: readonly MirroredRow[], exerciseId: string): TrainedDay[] {
  const days: TrainedDay[] = []
  for (const row of sessions) {
    const session = completedSession(row)
    if (session === null) continue
    const sets = session.entries.filter((entry) => entry.exerciseId === exerciseId).flatMap(hardSets)
    if (sets.length === 0) continue
    const estimates = sets.map(estimate).filter((value) => value !== null)
    days.push({ day: dayNumber(session.date), date: session.date, best: estimates.length === 0 ? null : Math.max(...estimates) })
  }
  return days
}

type BestDay = { day: number; date: CalendarDate; best: number }

/** The best estimate in the 28 days up to the last session; a tie keeps the later day. */
function recentBest(days: readonly TrainedDay[], lastDay: number): BestDay | null {
  let best: BestDay | null = null
  for (const { day, date, best: value } of days) {
    if (value === null || day > lastDay || day <= lastDay - RECENT_BEST_DAYS) continue
    if (best === null || value > best.best || (value === best.best && day > best.day)) best = { day, date, best: value }
  }
  return best
}

const twoDecimals = (value: number): number => Math.round(value * 100) / 100

/**
 * How much of an exercise's recent strength is likely left after time off (F-23). Pure: the
 * sessions come from the mirror and `today` from the device clock. Display only, never a load.
 */
export function strengthAfterBreak(
  sessions: readonly MirroredRow[],
  exerciseId: string,
  today: CalendarDate,
): StrengthAfterBreak {
  const days = trainedDays(sessions, exerciseId)
  if (days.length === 0) return NONE
  const last = days.reduce((latest, entry) => (entry.day > latest.day ? entry : latest))
  const daysOff = dayNumber(today) - last.day
  const best = recentBest(days, last.day)
  if (best === null || daysOff < BANDS[0].fromDay) return NONE
  const lastTrained = toIsoDate(last.date)
  if (daysOff >= LONG_BREAK_DAYS) return { kind: 'LONG_BREAK', daysOff, lastTrained }
  const band = BANDS.filter((candidate) => daysOff >= candidate.fromDay).at(-1) ?? BANDS[0]
  const recentBestKg = best.best
  return {
    kind: 'RANGE',
    daysOff,
    lastTrained,
    recentBestKg,
    recentBestOn: toIsoDate(best.date),
    lowPercent: band.lowPercent,
    highPercent: band.highPercent,
    lowKg: twoDecimals((recentBestKg * band.lowPercent) / 100),
    highKg: twoDecimals((recentBestKg * band.highPercent) / 100),
  }
}
