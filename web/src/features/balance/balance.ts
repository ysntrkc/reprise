import { z } from 'zod'
import type { MirroredRow } from '../../db/schema'
import { dayNumber, parseIsoDate, type CalendarDate } from '../stats/dates'
import { CANONICAL_MUSCLES } from './muscles'

export type BalanceWindow = 7 | 28
export type RankedMuscle = { muscle: string; setsPerWeek: number }
export type Balance = {
  ranked: RankedMuscle[]
  notTrained: string[]
  unattributedSetsPerWeek: number
  sessionsCounted: number
}

const COUNTED_TYPES = new Set(['WORKING', 'DROP', 'FAILURE'])
const PRIMARY = 1
const SECONDARY = 0.5

const setSchema = z.looseObject({ setType: z.string().nullish(), completed: z.boolean().nullish(), deletedAt: z.string().nullish() })
const entrySchema = z.object({ exerciseId: z.string().nullish(), kind: z.string().nullish(),
  deletedAt: z.string().nullish(), sets: z.array(setSchema).nullish() })
const sessionSchema = z.object({ status: z.string(), performedOn: z.string(), exercises: z.array(entrySchema).nullish() })
const exerciseSchema = z.object({ primaryMuscles: z.array(z.string()).nullish(), secondaryMuscles: z.array(z.string()).nullish() })

export type BalanceEntry = z.infer<typeof entrySchema>

/** Sets that count as hard sets: completed unless marked otherwise, WORKING unless typed otherwise. */
export function hardSets(entry: BalanceEntry) {
  if (entry.deletedAt != null || entry.kind === 'CARDIO') return []
  return (entry.sets ?? []).filter((set) =>
    set.deletedAt == null && set.completed !== false && COUNTED_TYPES.has(set.setType ?? 'WORKING'))
}

const normalise = (name: string): string => name.trim().toLowerCase()

/** Muscle → weight for one exercise, primary winning over secondary; `null` when nothing is known. */
export function muscleWeights(exercise: MirroredRow | undefined): Map<string, number> | null {
  if (exercise === undefined) return null
  const parsed = exerciseSchema.safeParse(exercise.data)
  if (!parsed.success) return null
  const map = new Map<string, number>()
  for (const name of parsed.data.secondaryMuscles ?? []) {
    if (normalise(name) !== '') map.set(normalise(name), SECONDARY)
  }
  for (const name of parsed.data.primaryMuscles ?? []) {
    if (normalise(name) !== '') map.set(normalise(name), PRIMARY)
  }
  return map.size === 0 ? null : map
}

/** A completed session, or `null` when it is malformed, a draft or tombstoned. */
export function completedSession(row: MirroredRow): { date: CalendarDate; entries: BalanceEntry[] } | null {
  if (row.deletedAt != null) return null
  const parsed = sessionSchema.safeParse(row.data)
  if (!parsed.success || parsed.data.status !== 'COMPLETED') return null
  const date = parseIsoDate(parsed.data.performedOn)
  if (date === null) return null
  return { date, entries: parsed.data.exercises ?? [] }
}

/**
 * Hard sets per week per muscle over the last `span` local days, today included (spec §3–§4).
 * Pure: every rule is testable from plain rows.
 */
export function computeBalance(
  sessions: readonly MirroredRow[],
  exercisesById: ReadonlyMap<string, MirroredRow>,
  today: CalendarDate,
  span: BalanceWindow,
): Balance {
  const totals = new Map<string, number>()
  let unattributed = 0
  let sessionsCounted = 0
  const todayDay = dayNumber(today)
  for (const row of sessions) {
    const found = completedSession(row)
    if (found === null) continue
    const offset = todayDay - dayNumber(found.date)
    if (offset < 0 || offset >= span) continue
    sessionsCounted += 1
    for (const entry of found.entries) {
      const count = hardSets(entry).length
      if (count === 0) continue
      const muscles = entry.exerciseId == null ? null : muscleWeights(exercisesById.get(entry.exerciseId))
      if (muscles === null) {
        unattributed += count
        continue
      }
      for (const [muscle, weight] of muscles) totals.set(muscle, (totals.get(muscle) ?? 0) + weight * count)
    }
  }
  const weeks = span / 7
  return {
    ranked: [...totals]
      .map(([muscle, total]) => ({ muscle, setsPerWeek: total / weeks }))
      .sort((a, b) => b.setsPerWeek - a.setsPerWeek || a.muscle.localeCompare(b.muscle)),
    notTrained: CANONICAL_MUSCLES.filter((muscle) => !totals.has(muscle)),
    unattributedSetsPerWeek: unattributed / weeks,
    sessionsCounted,
  }
}
