import { z } from 'zod'
import type { MirroredRow } from '../../db/schema'

/**
 * Fix round 1, item 1: gaps between logged weights were computed in float kg, and float64
 * subtraction does not land on exact tenths (`20.2 - 20.1` is `0.09999999999999787`). This feeds
 * `chips.ts`'s ceiling (`(nextKg ?? rangeKg[1]) + 2 * smallestJumpKg`), so the drift was a
 * user-visible wrong suggested weight, not a display rounding artefact — the same fix `ladder.ts`
 * and `lib/plates.ts` already use for the same reason.
 */
const toGrams = (kg: number): number => Math.round(kg * 1000)
const toKg = (grams: number): number => grams / 1000

/**
 * How much evidence before the app is willing to suggest anything.
 *
 * The handoff says "two or three sessions is enough to suggest; below that, suggest nothing rather
 * than guess". Three is the conservative end of that range: one more session of silence costs less
 * than a confident wrong chip, and the whole feature's credibility rests on the chips being true.
 */
export const SESSION_FLOOR = 3

export type ExerciseKey = { exerciseId: string } | { customName: string }

export type Observed = {
  /** Distinct working weights logged here, ascending. Screen 06 renders these as solid chips. */
  weights: number[]
  /** Least positive gap between consecutive weights. Null when only one weight was ever used. */
  smallestJumpKg: number | null
  rangeKg: [number, number]
  sessions: number
}

const setSchema = z.object({
  weightKg: z.number().nullish(),
  setType: z.string().nullish(),
  perSide: z.unknown().optional(),
})
const exerciseSchema = z.object({
  exerciseId: z.string().nullish(),
  customName: z.string().nullish(),
  bodyweight: z.boolean().nullish(),
  sets: z.array(setSchema).nullish(),
})
const sessionSchema = z.object({
  placeId: z.string().nullish(),
  exercises: z.array(exerciseSchema).nullish(),
})

const matches = (exercise: z.infer<typeof exerciseSchema>, key: ExerciseKey): boolean =>
  'exerciseId' in key
    ? exercise.exerciseId === key.exerciseId
    : (exercise.customName ?? '').toLowerCase() === key.customName.toLowerCase()

/**
 * The three figures screen 06's "Inferred, not entered" card shows, derived from the mirror.
 *
 * Keyed on (place, exercise) and nothing else — there is deliberately no equipment-level tier and
 * no global default. A new exercise at a familiar gym therefore gets nothing, which is a known and
 * accepted cost recorded in the 8b design spec §14.1: pooling `exercises.equipment` would put a
 * fixed dumbbell rack and loadable handles in one ladder, whose steps differ.
 */
export function observeLadder(
  rows: MirroredRow[],
  placeId: string,
  key: ExerciseKey,
  perHand = false,
): Observed | null {
  const weights = new Set<number>()
  let sessions = 0

  for (const row of rows) {
    const parsed = sessionSchema.safeParse(row.data)
    if (!parsed.success || parsed.data.placeId !== placeId) continue

    const found = (parsed.data.exercises ?? [])
      .filter((exercise) => matches(exercise, key) && exercise.bodyweight !== true)
      .flatMap((exercise) => exercise.sets ?? [])
      .filter(
        (set): set is typeof set & { weightKg: number } =>
          set.setType !== 'WARMUP' && set.weightKg != null && set.weightKg > 0,
      )
      .map((set) => perHand && set.perSide !== true ? set.weightKg / 2 : set.weightKg)

    if (found.length === 0) continue
    sessions += 1
    for (const weight of found) weights.add(weight)
  }

  if (sessions < SESSION_FLOOR || weights.size === 0) return null

  const ascending = [...weights].sort((a, b) => a - b)
  const gramsAscending = ascending.map(toGrams)
  const gapsGrams = gramsAscending.slice(1).map((grams, index) => grams - gramsAscending[index]!)
  return {
    weights: ascending,
    smallestJumpKg: gapsGrams.length === 0 ? null : toKg(Math.min(...gapsGrams)),
    rangeKg: [ascending[0]!, ascending[ascending.length - 1]!],
    sessions,
  }
}
