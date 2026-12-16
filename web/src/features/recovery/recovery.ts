import type { MirroredRow } from '../../db/schema'
import { completedSession, hardSets, muscleWeights, type BalanceEntry } from '../balance/balance'
import { CANONICAL_MUSCLES } from '../balance/muscles'
import { dayNumber, parseIsoDate, todayIn, type CalendarDate } from '../stats/dates'

const MS_PER_HOUR = 3_600_000
const WEEK_HOURS = 7 * 24
const RECENT_HOURS = 28 * 24
const SLOW_RECOVERY = new Set(['chest', 'lats', 'middle back', 'lower back', 'quadriceps', 'hamstrings', 'glutes'])
const WIRE_TIME = /^T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?(?:Z|[+-](?:(?:0\d|1[0-7]):[0-5]\d|18:00))$/i

export type MuscleState = 'RECOVERED' | 'RECOVERING' | 'FATIGUED'
export type MuscleRecovery = {
  muscle: string
  state: MuscleState
  fatigue: number
  hardSets7d: number
  volumeKg7d: number
  hoursSinceLastTrained: number | null
  notTrainedLately: boolean
}
export type Recovery = { muscles: MuscleRecovery[]; suggestions: string[]; hasRecentSession: boolean }

export function recoveryState(fatigue: number): MuscleState {
  if (fatigue < 0.25) return 'RECOVERED'
  return fatigue < 0.6 ? 'RECOVERING' : 'FATIGUED'
}

function completionTime(stamp: unknown, date: CalendarDate, now: Date): number {
  if (stamp != null) {
    // Unlike a performed day, the completion timestamp must carry an offset.
    return typeof stamp === 'string' && WIRE_TIME.test(stamp.slice(10)) && parseIsoDate(stamp.slice(0, 10)) !== null
      ? Date.parse(stamp) : NaN
  }
  const day = dayNumber(date)
  const today = dayNumber(todayIn(now))
  if (day > today) return NaN
  // Today's date-only record already says COMPLETED, so its estimated age is zero.
  if (day === today) return now.getTime()
  return new Date(date.year, date.month - 1, date.day + 1).getTime() - 1
}

function numberOrNull(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null
}

function effort(rir: number | null, rpe: number | null): number {
  const reserve = rir ?? (rpe === null ? null : 10 - rpe)
  if (reserve === null) return 0.8
  if (reserve <= 1) return 1
  return reserve < 4 ? 0.8 : 0.5
}

function setVolume(set: Record<string, unknown>): number {
  return Math.max(0, numberOrNull(set.weightKg) ?? 0) * (numberOrNull(set.reps) ?? 0) * (set.perSide === true ? 2 : 1)
}

const emptyTotals = () => ({ fatigue: 0, hardSets7d: 0, volumeKg7d: 0, hoursSinceLastTrained: Infinity })
type Totals = ReturnType<typeof emptyTotals>

function addSession(
  totals: ReadonlyMap<string, Totals>,
  entries: readonly BalanceEntry[],
  exercisesById: ReadonlyMap<string, MirroredRow>,
  hours: number,
): void {
  const withinWeek = hours <= WEEK_HOURS
  const stimulus = new Map<string, number>()
  for (const entry of entries) {
    const sets = hardSets(entry)
    if (sets.length === 0 || entry.exerciseId == null) continue
    const shares = muscleWeights(exercisesById.get(entry.exerciseId))
    if (shares === null) continue
    const reserveEffort = withinWeek
      ? sets.reduce((sum, set) => sum + effort(numberOrNull(set.rir), numberOrNull(set.rpe)), 0) : 0
    const volume = withinWeek ? sets.reduce((sum, set) => sum + setVolume(set), 0) : 0
    for (const [muscle, share] of shares) {
      const total = totals.get(muscle)
      if (total === undefined) continue
      total.hoursSinceLastTrained = Math.min(total.hoursSinceLastTrained, hours)
      if (!withinWeek) continue
      total.hardSets7d += share * sets.length
      total.volumeKg7d += share * volume
      stimulus.set(muscle, (stimulus.get(muscle) ?? 0) + share * reserveEffort)
    }
  }
  for (const [muscle, total] of totals) {
    const sum = stimulus.get(muscle)
    if (sum === undefined) continue
    const load = 1 - Math.exp(-sum / 6)
    const halfLife = SLOW_RECOVERY.has(muscle) ? 48 : 36
    total.fatigue += load * 2 ** (-hours / halfLife)
  }
}

/** Derive recovery from the mirror without reading the clock or the database. */
export function computeRecovery(
  sessions: readonly MirroredRow[],
  exercisesById: ReadonlyMap<string, MirroredRow>,
  now: Date,
): Recovery {
  let hasRecentSession = false
  const totals = new Map(CANONICAL_MUSCLES.map((muscle) => [muscle, emptyTotals()]))
  for (const row of sessions) {
    const session = completedSession(row)
    if (session === null) continue
    const hours = (now.getTime() - completionTime(row.data.completedAt, session.date, now)) / MS_PER_HOUR
    if (!Number.isFinite(hours) || hours < 0) continue
    hasRecentSession ||= hours <= RECENT_HOURS
    addSession(totals, session.entries, exercisesById, hours)
  }
  const muscles = [...totals].map(([muscle, total]) => {
    const fatigue = Math.min(1, total.fatigue)
    return {
      muscle, fatigue, state: recoveryState(fatigue), hardSets7d: total.hardSets7d, volumeKg7d: total.volumeKg7d,
      hoursSinceLastTrained: Number.isFinite(total.hoursSinceLastTrained) ? total.hoursSinceLastTrained : null,
      notTrainedLately: total.hoursSinceLastTrained > RECENT_HOURS,
    }
  })
  // Stable sort keeps the canonical order for ties in both keys.
  const suggestions = muscles.filter((row) => row.state === 'RECOVERED')
    .sort((a, b) => Number(b.notTrainedLately) - Number(a.notTrainedLately) || a.hardSets7d - b.hardSets7d)
    .slice(0, 3).map((row) => row.muscle)
  return { muscles, suggestions, hasRecentSession }
}
