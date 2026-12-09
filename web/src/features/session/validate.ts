import { z } from 'zod'
import type { SessionDraft } from './types'

/**
 * True when the number has at most `places` decimals. `numeric(3,1)` on both effort columns, and
 * `numeric(6,2)` / `numeric(6,3)` on weight and distance: 7.55 is refused, never silently rounded.
 *
 * Read off the decimal string rather than by multiplying: `7.55 * 10` is 75.49999999999999 in
 * binary floating point, so an arithmetic check rounds it to 76 and accepts the very value it
 * was written to reject. The exponent is honoured, because `1e-7` prints with no dot at all.
 */
const decimalPlaces =
  (places: number) =>
  (value: number): boolean => {
    if (!Number.isFinite(value)) return false
    const [mantissa = '', exponent = '0'] = value.toString().toLowerCase().split('e')
    const fraction = mantissa.split('.')[1]?.length ?? 0
    return Math.max(0, fraction - Number(exponent)) <= places
  }

// numeric(6,2) on sets.weight_kg and session_exercises.target_weight_kg; negative is legal
// (assisted machines).
/** The numeric(6,2) bound; generated loads (chips, progression, plate calculator) reuse it. */
export const SESSION_WEIGHT_LIMIT_KG = 9999.99

const weight = (name: string) =>
  z
    .number()
    .min(-SESSION_WEIGHT_LIMIT_KG, `${name} must be at least -9999.99 kg`)
    .max(SESSION_WEIGHT_LIMIT_KG, `${name} must be at most 9999.99 kg`)
    .refine(decimalPlaces(2), `${name} takes at most two decimal places`)
    .nullable()

const setSchema = z
  .object({
    id: z.string().uuid(),
    setIndex: z.number().int().min(0),
    setType: z.enum(['WARMUP', 'WORKING', 'DROP', 'FAILURE']),
    reps: z.number().int().min(0).nullable(),
    repsLabel: z.string().max(20).nullable(),
    weightKg: weight('weight'),
    perSide: z.boolean(),
    durationSeconds: z.number().int().min(0).nullable(),
    distanceKm: z
      .number()
      .min(0, 'distance must be zero or more')
      .max(999.999, 'distance must be at most 999.999 km')
      .refine(decimalPlaces(3), 'distance takes at most three decimal places')
      .nullable(),
    rpm: z.number().int().min(0).nullable(),
    // 0 is a set taken to failure — the most informative value this field holds.
    rir: z.number().min(0).max(10).refine(decimalPlaces(1), 'rir takes one decimal place').nullable(),
    // 6 is the floor by convention: below it, the rating says nothing worth storing. There is no
    // rpe of 0, so an input meaning "not rated" must send null.
    rpe: z.number().min(6).max(10).refine(decimalPlaces(1), 'rpe takes one decimal place').nullable(),
    restSeconds: z.number().int().min(0).nullable(),
    completed: z.boolean(),
    note: z.string().max(255).nullable(),
  })
  .strict()
  .refine(
    (set) => set.rir === null || set.rpe === null,
    'a set carries rir or rpe, never both — the scale it was logged in is the one it keeps',
  )

const exerciseSchema = z
  .object({
    id: z.string().uuid(),
    exerciseId: z.string().uuid().nullable(),
    customName: z.string().max(160).nullable(),
    orderIndex: z.number().int().min(0),
    kind: z.enum(['STRENGTH', 'CARDIO', 'HOLD']),
    bodyweight: z.boolean(),
    supersetGroup: z.string().uuid().nullable(),
    targetSets: z.number().int().min(0).nullable(),
    targetReps: z.number().int().min(0).nullable(),
    targetSetReps: z
      .array(
        z
          .string()
          .max(20, 'a per-set rep target takes at most 20 characters')
          .refine((v) => v.trim().length > 0, 'a per-set rep target must not be blank'),
      )
      .min(1, 'targetSetReps needs at least one element')
      .max(100, 'at most 100 per-set targets')
      .nullish()
      .transform((v) => v ?? null),
    targetWeightKg: weight('target weight'),
    targetDurationSeconds: z.number().int().min(0).nullable(),
    targetRestSeconds: z.number().int().min(0).nullable(),
    // Unbounded, like the session's own note: session_exercises.note is `text`, which has no
    // length to exceed — SessionExerciseFields's javadoc states this explicitly.
    note: z.string().nullable(),
    sets: z.array(setSchema).max(100, 'at most 100 sets on one exercise'),
  })
  .strict()
  .refine(
    (exercise) => exercise.targetSetReps == null || exercise.kind === 'STRENGTH',
    'per-set rep targets are STRENGTH only',
  )
  .refine(
    (exercise) => exercise.exerciseId !== null || exercise.customName !== null,
    'BR-01: an entry names a catalogue exercise, a free-text name, or both',
  )

export const sessionDraftSchema = z
  .object({
    performedOn: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
    placeId: z.string().uuid().nullable(),
    status: z.enum(['DRAFT', 'COMPLETED']),
    startedAt: z.string().nullable(),
    completedAt: z.string().nullable(),
    reopenedAt: z.string().nullable().optional(),
    // `integer` NULL on workout_sessions, no CHECK — but a negative duration is not a real
    // duration, so this holds it to the same floor every other duration field in this schema does.
    durationSeconds: z.number().int().min(0).nullable(),
    perceivedEffort: z.number().int().min(1).max(10).nullable(),
    note: z.string().nullable(),
    routineId: z.string().uuid().nullable(),
    exercises: z.array(exerciseSchema).max(200, 'at most 200 exercises in one session'),
  })
  .strict()
  .refine(
    (draft) => draft.status !== 'COMPLETED' || draft.completedAt !== null,
    'BR-02: a completed session carries a completion timestamp',
  )

/**
 * The boundary every write crosses. Throws `ZodError`, which the caller surfaces to the user.
 *
 * This runs *before* anything reaches the outbox on purpose. A malformed mutation that gets as far
 * as `POST /sync/push` is refused `MALFORMED` — a reason 5a's routing treats as permanent, so it
 * dead-letters rather than retrying, and the set is never sent at all.
 */
export function parseSessionDraft(draft: unknown): SessionDraft {
  return sessionDraftSchema.parse(draft)
}
