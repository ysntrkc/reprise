import * as z from 'zod/v4'
import { EXPECTED_VERSION_MESSAGE, expectedVersionField, requireExpectedVersion } from './confirm.js'
import { dryRunField, EXACTLY_ONE_EXERCISE, exactlyOneExercise, exerciseNameField, id, isoDate, placeNameField, previewIdField } from './schemas.js'

/**
 * Input schemas for the write tools. Every bound below is copied from the request DTO that states
 * it (see `CreateSessionRequest`, `SessionExerciseFields`, `ExerciseSetFields`); fields the DTO
 * leaves unbounded keep only their wire type. The API stays the authority for business rules.
 */

const EFFORT_EPSILON = 1e-9

/** At most one decimal place, tolerant of binary floating point (1.1 * 10 is not exactly 11). */
function oneDecimal(value: number): boolean {
  const scaled = value * 10
  return Math.abs(scaled - Math.round(scaled)) < EFFORT_EPSILON
}

/** Precision of the decimal string JSON sends, including exponent notation; no floating-point tolerance. */
export function decimals(places: number): (value: number) => boolean {
  return (value) => {
    if (!Number.isFinite(value)) return false
    const [mantissa = '', exponent = '0'] = value.toString().toLowerCase().split('e')
    const fraction = mantissa.split('.')[1]?.length ?? 0
    return Math.max(0, fraction - Number(exponent)) <= places
  }
}

const instant = z.iso.datetime({ offset: true })

/** The set field validators, shared with `edit_session_sets`. */
export const setFields = {
  setType: z.enum(['WARMUP', 'WORKING', 'DROP', 'FAILURE']).optional(),
  reps: z.number().int().min(0).optional(),
  weightKg: z
    .number()
    .min(-9999.99)
    .max(9999.99)
    .refine(decimals(2), 'Weight takes at most two decimal places')
    .optional()
    .describe('Load in kilograms, -9999.99 to 9999.99, at most two decimal places.'),
  perSide: z.boolean().optional().describe('True when weightKg is the load on each side. For a new dumbbell set, omitting perSide means weight is per hand.'),
  durationSeconds: z.number().int().min(0).optional(),
  distanceKm: z.number().min(0).max(999.999).refine(decimals(3), 'Distance takes at most three decimal places').optional(),
  rpm: z.number().int().min(0).optional(),
  rir: z.number().min(0).max(10).refine(oneDecimal, 'At most one decimal place').optional().describe('Reps in reserve, 0 to 10. Give rir or rpe, never both.'),
  rpe: z.number().min(6).max(10).refine(oneDecimal, 'At most one decimal place').optional().describe('Rate of perceived exertion, 6 to 10. Give rpe or rir, never both.'),
  restSeconds: z.number().int().min(0).optional(),
  note: z.string().max(255).optional(),
}

const setInput = z
  .strictObject(setFields)
  .refine((s) => s.rir == null || s.rpe == null, 'Give rir or rpe, not both.')

const sets = z.array(setInput).min(1).max(50).describe('One to 50 sets, in the order they were done.')

const exerciseCommon = {
  kind: z
    .enum(['STRENGTH', 'CARDIO', 'HOLD'])
    .optional()
    .describe('Omit to let the server take the exercise kind from the catalogue.'),
  bodyweight: z.boolean().optional(),
  note: z.string().optional(),
  sets,
}

const exerciseById = z.strictObject({ exerciseId: id.describe('The exercise to log.'), ...exerciseCommon })

const exerciseByIdOrName = z
  .strictObject({
    exerciseId: id.optional().describe('The exercise to log. Give exactly one of exerciseId or exerciseName.'),
    exerciseName: exerciseNameField,
    ...exerciseCommon,
  })
  .refine(exactlyOneExercise, EXACTLY_ONE_EXERCISE)

const topLevel = {
  id: previewIdField('Session'),
  dryRun: dryRunField(),
  performedOn: isoDate.describe('The day the session took place, yyyy-MM-dd.'),
  status: z.enum(['COMPLETED', 'DRAFT']).default('COMPLETED'),
  startedAt: instant.optional().describe('ISO-8601 instant with an offset, e.g. 2026-09-29T08:00:00Z.'),
  completedAt: instant.optional().describe('ISO-8601 instant with an offset. Defaults to now for a COMPLETED session.'),
  durationSeconds: z.number().int().min(0).optional(),
  perceivedEffort: z.number().int().min(1).max(10).optional(),
  note: z.string().optional(),
}

const placeIdField = id.optional().describe('The place where the session took place.')

const noBothPlaces = (a: { placeId?: unknown; place?: unknown }) => a.placeId == null || a.place == null

/** A set as the handler sees it after parsing. */
export interface SessionSetArgs {
  setType?: 'WARMUP' | 'WORKING' | 'DROP' | 'FAILURE' | undefined
  reps?: number | undefined
  weightKg?: number | undefined
  perSide?: boolean | undefined
  durationSeconds?: number | undefined
  distanceKm?: number | undefined
  rpm?: number | undefined
  rir?: number | undefined
  rpe?: number | undefined
  restSeconds?: number | undefined
  note?: string | undefined
}

export interface SessionExerciseArgs {
  exerciseId?: string | undefined
  exerciseName?: string | undefined
  kind?: 'STRENGTH' | 'CARDIO' | 'HOLD' | undefined
  bodyweight?: boolean | undefined
  note?: string | undefined
  sets: SessionSetArgs[]
}

/** The parsed shape the handler works with; the scope variants produce subsets of it. */
export interface SessionCreateArgs {
  id?: string | undefined
  dryRun: boolean
  performedOn: string
  status: 'COMPLETED' | 'DRAFT'
  startedAt?: string | undefined
  completedAt?: string | undefined
  durationSeconds?: number | undefined
  perceivedEffort?: number | undefined
  note?: string | undefined
  placeId?: string | undefined
  place?: string | undefined
  exercises: SessionExerciseArgs[]
}

/**
 * The strict input schema for `create_workout_session`. Without `exercises:read` an exercise takes
 * `exerciseId` only, and without `places:read` the tool takes `placeId` only, so a by-name field is
 * rejected before any request is made rather than silently ignored.
 */
export function sessionCreateSchema(hasExercisesRead: boolean, hasPlacesRead: boolean): z.ZodType<SessionCreateArgs, unknown> {
  const exercise = hasExercisesRead ? exerciseByIdOrName : exerciseById
  const schema = z
    .strictObject({
      ...topLevel,
      placeId: placeIdField,
      ...(hasPlacesRead ? { place: placeNameField } : {}),
      exercises: z.array(exercise).min(1).max(30).describe('One to 30 exercises, in the order they were done.'),
    })
    .refine(noBothPlaces, 'Give at most one of placeId or place.')
    .refine((a) => a.status !== 'DRAFT' || a.completedAt == null, 'completedAt applies only to a COMPLETED session.')
  // The `place` key exists only in the places:read variant, which zod cannot express in the type.
  return schema as z.ZodType<SessionCreateArgs, unknown>
}

/** The parsed shape of `create_session_from_routine` (`DraftSessionRequest` plus `routineId` and `dryRun`). */
export interface RoutineDraftArgs {
  routineId: string
  id?: string | undefined
  dryRun: boolean
  performedOn?: string | undefined
  placeId?: string | undefined
  place?: string | undefined
  note?: string | undefined
}

/**
 * The strict input schema for `create_session_from_routine`. `note` carries the 2000-character
 * bound of `DraftSessionRequest`; without `places:read` the tool takes `placeId` only.
 */
export function routineDraftSchema(hasPlacesRead: boolean): z.ZodType<RoutineDraftArgs, unknown> {
  const schema = z
    .strictObject({
      routineId: id.describe('The routine to draft a session from.'),
      id: previewIdField('Session'),
      dryRun: dryRunField('the server-composed draft without saving'),
      performedOn: isoDate.optional().describe('The day the session takes place, yyyy-MM-dd. Defaults to today on the server.'),
      placeId: placeIdField,
      ...(hasPlacesRead ? { place: placeNameField } : {}),
      note: z.string().max(2000).optional(),
    })
    .refine(noBothPlaces, 'Give at most one of placeId or place.')
  // The `place` key exists only in the places:read variant, which zod cannot express in the type.
  return schema as z.ZodType<RoutineDraftArgs, unknown>
}

/** The strict input schema for `complete_workout_session`; effort mirrors `CompleteSessionRequest`. */
export const sessionCompleteSchema = z
  .strictObject({
    id: id.describe('The draft session to complete.'),
    perceivedEffort: z.number().int().min(1).max(10).optional().describe('How hard the session felt, 1 to 10.'),
    dryRun: dryRunField('without completing', 'complete'),
    expectedVersion: expectedVersionField,
  })
  .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)

export type SessionCompleteArgs = z.infer<typeof sessionCompleteSchema>

/** The fields `update_workout_session` may change: `PatchSessionRequest` minus `clientUpdatedAt`. */
export const UPDATE_FIELDS = ['performedOn', 'placeId', 'place', 'startedAt', 'durationSeconds', 'perceivedEffort', 'note'] as const

/** The fields `update_workout_session` may empty: `PatchSessionRequest.ClearableField`. */
export const CLEARABLE_FIELDS = ['note', 'placeId', 'startedAt', 'durationSeconds', 'perceivedEffort'] as const
export type ClearableField = (typeof CLEARABLE_FIELDS)[number]

export interface SessionUpdateArgs {
  id: string
  dryRun: boolean
  expectedVersion?: number | undefined
  performedOn?: string | undefined
  placeId?: string | undefined
  place?: string | undefined
  startedAt?: string | undefined
  durationSeconds?: number | undefined
  perceivedEffort?: number | undefined
  note?: string | undefined
  clearFields?: ClearableField[] | undefined
}

const setAndCleared = (a: SessionUpdateArgs): ClearableField[] =>
  (a.clearFields ?? []).filter((f) => a[f] != null || (f === 'placeId' && a.place != null))

/**
 * The strict input schema for `update_workout_session`. PATCH semantics: a named field changes, an
 * omitted one is left alone, and a field is emptied by naming it in `clearFields` (the server reads
 * null as "not supplied", so a value cannot say "remove").
 * No status or completedAt: completing has its own tool, and BR-03 stays out of reach.
 */
export function sessionUpdateSchema(hasPlacesRead: boolean): z.ZodType<SessionUpdateArgs, unknown> {
  const schema = z
    .strictObject({
      id: id.describe('The session to change.'),
      dryRun: dryRunField('without changing anything', 'apply'),
      expectedVersion: expectedVersionField,
      performedOn: isoDate.optional().describe('The day the session took place, yyyy-MM-dd.'),
      placeId: placeIdField,
      ...(hasPlacesRead ? { place: placeNameField } : {}),
      startedAt: instant.optional().describe('ISO-8601 instant with an offset, e.g. 2026-09-29T08:00:00Z.'),
      durationSeconds: z.number().int().min(0).optional(),
      perceivedEffort: z.number().int().min(1).max(10).optional().describe('How hard the session felt, 1 to 10.'),
      note: z.string().min(1).optional().describe('Replaces the note. To remove it, use clearFields.'),
      clearFields: z.array(z.enum(CLEARABLE_FIELDS)).min(1).optional().describe('Fields to empty: note, placeId (the place), startedAt, durationSeconds, perceivedEffort. A field cannot be both given a value and cleared.'),
    })
    .refine(
      (a) => UPDATE_FIELDS.some((k) => (a as Record<string, unknown>)[k] != null) || (a.clearFields?.length ?? 0) > 0,
      'Name at least one field to change.',
    )
    .refine(noBothPlaces, 'Give at most one of placeId or place.')
    .refine((a) => setAndCleared(a as SessionUpdateArgs).length === 0, {
      error: (issue) => `A field cannot be both set and cleared: ${setAndCleared(issue.input as SessionUpdateArgs).join(', ')}.`,
    })
    .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)
  // The `place` key exists only in the places:read variant, which zod cannot express in the type.
  return schema as z.ZodType<SessionUpdateArgs, unknown>
}

/** The strict input schema for `delete_workout_session`. */
export const sessionDeleteSchema = z
  .strictObject({
    id: id.describe('The session to delete.'),
    dryRun: dryRunField('without deleting', 'delete'),
    expectedVersion: expectedVersionField,
  })
  .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)

export type SessionDeleteArgs = z.infer<typeof sessionDeleteSchema>

const measured = (min: number, max: number, places: number, what: string) =>
  z
    .number()
    .min(min)
    .max(max)
    .refine(decimals(places), `At most ${String(places)} decimal place${places === 1 ? '' : 's'}`)
    .optional()
    .describe(`${what}, ${String(min)} to ${String(max)}, at most ${String(places)} decimal place${places === 1 ? '' : 's'}.`)

const circumference = (what: string) => measured(10, 300, 1, `${what} in centimetres`)

const MEASURED_FIELDS = ['weightKg', 'bodyFatPercent', 'waistCm', 'chestCm', 'hipCm', 'armCm', 'thighCm', 'neckCm'] as const

/** The parsed shape of `log_body_measurement` (`SaveBodyMeasurementRequest` plus `dryRun`). */
export interface MeasurementCreateArgs {
  id?: string | undefined
  dryRun: boolean
  measuredOn: string
  weightKg?: number | undefined
  bodyFatPercent?: number | undefined
  waistCm?: number | undefined
  chestCm?: number | undefined
  hipCm?: number | undefined
  armCm?: number | undefined
  thighCm?: number | undefined
  neckCm?: number | undefined
  note?: string | undefined
}

/**
 * The strict input schema for `log_body_measurement`. Bounds and precision are those of
 * `SaveBodyMeasurementRequest`; at least one measured value is required (a note alone is not
 * enough). The future-date rule is deliberately absent: the server judges it with its own clock.
 */
export function measurementCreateSchema(): z.ZodType<MeasurementCreateArgs, unknown> {
  return z
    .strictObject({
      id: previewIdField('Measurement'),
      dryRun: dryRunField(),
      measuredOn: isoDate.describe('The day of the measurement, yyyy-MM-dd. The server refuses future dates.'),
      weightKg: measured(20, 500, 2, 'Body weight in kilograms'),
      bodyFatPercent: measured(1, 75, 1, 'Body fat percentage'),
      waistCm: circumference('Waist'),
      chestCm: circumference('Chest'),
      hipCm: circumference('Hip'),
      armCm: circumference('Arm'),
      thighCm: circumference('Thigh'),
      neckCm: circumference('Neck'),
      note: z.string().max(1000).optional(),
    })
    .refine((m) => MEASURED_FIELDS.some((f) => m[f] != null), 'Give at least one measured value; a note alone is not enough.')
}
