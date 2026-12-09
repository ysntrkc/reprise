import * as z from 'zod/v4'
import { EXPECTED_VERSION_MESSAGE, expectedVersionField, requireExpectedVersion } from './confirm.js'
import { dryRunField, EXACTLY_ONE_EXERCISE, exactlyOneExercise, exerciseNameField, id, placeNameField, previewIdField } from './schemas.js'
import { decimals } from './writeSchemas.js'

/** Bounds copied from `RoutineExerciseFields` and `CreateRoutineRequest`; the API stays the authority. */
export const MAX_NEW_ENTRIES = 30
const MAX_ENTRIES = 200

const kind = z.enum(['STRENGTH', 'CARDIO', 'HOLD'])
const targetSets = z.number().int().min(0).max(100)
const targetReps = z.string().min(1).max(20).describe('Target reps as text, e.g. "8", "8-10", "8/leg".')
const targetRestSeconds = z.number().int().min(0).max(32767)
const targetDurationSeconds = z.number().int().min(1).describe('Target seconds for a CARDIO or HOLD entry.')
const targetWeightKg = z
  .number()
  .min(0)
  .max(9999.99)
  .refine(decimals(2), 'Weight takes at most two decimal places')
  .describe('Starting weight in kg: used only until the user has history for this exercise. Never shared.')
const targetSetReps = z
  .array(targetReps)
  .min(1)
  .max(100)
  .describe('Target reps per set, e.g. ["12", "10", "8"].')
const targetSetWeightsKg = z
  .array(targetWeightKg.nullable())
  .min(1)
  .max(100)
  .describe('Starting weights per set in kg; null for sets with no starting weight.')
const routineName = z.string().max(120).regex(/\S/, 'must not be blank')

const newFields = {
  kind: kind.optional().describe('Omit to let the server take the kind from the catalogue.'),
  bodyweight: z.boolean().optional().describe('Omit to let the server decide from the catalogue equipment.'),
  targetSets: targetSets.optional(),
  targetReps: targetReps.optional(),
  targetRestSeconds: targetRestSeconds.optional(),
  targetDurationSeconds: targetDurationSeconds.optional(),
  targetWeightKg: targetWeightKg.optional(),
  targetSetReps: targetSetReps.optional(),
  targetSetWeightsKg: targetSetWeightsKg.optional(),
  note: z.string().optional(),
}

const newById = z.strictObject({ exerciseId: id.describe('The exercise to add.'), ...newFields })
const newByIdOrName = z
  .strictObject({
    exerciseId: id.optional().describe('The exercise to add. Give exactly one of exerciseId or exerciseName.'),
    exerciseName: exerciseNameField,
    ...newFields,
  })
  .refine(exactlyOneExercise, EXACTLY_ONE_EXERCISE)

const kept = z.strictObject({
  from: z.number().int().min(1).max(MAX_ENTRIES).describe('Keep the entry at this 1-based position of the routine as previewed.'),
  kind: kind.optional(),
  bodyweight: z.boolean().optional(),
  targetSets: targetSets.nullable().optional(),
  targetReps: targetReps.nullable().optional(),
  targetRestSeconds: targetRestSeconds.nullable().optional(),
  targetDurationSeconds: targetDurationSeconds.nullable().optional(),
  targetWeightKg: targetWeightKg.nullable().optional(),
  targetSetReps: targetSetReps.nullable().optional(),
  targetSetWeightsKg: targetSetWeightsKg.nullable().optional(),
  note: z.string().nullable().optional(),
}).describe('A kept entry; a field you omit stays as it is, null clears a target or the note. Its exercise cannot change.')

const placeIdField = id.optional().describe('The place this routine is for.')
const noBothPlaces = (a: { placeId?: unknown; place?: unknown }) => a.placeId === undefined || a.place == null

export type RoutineKind = 'STRENGTH' | 'CARDIO' | 'HOLD'

export type NewRoutineEntryArgs = z.infer<typeof newByIdOrName>
export type KeptRoutineEntryArgs = z.infer<typeof kept>

export type RoutineEntryArgs = KeptRoutineEntryArgs | NewRoutineEntryArgs

export function isKept(e: RoutineEntryArgs): e is KeptRoutineEntryArgs {
  return 'from' in e
}

export interface RoutineCreateArgs {
  id?: string | undefined
  dryRun: boolean
  name: string
  description?: string | undefined
  placeId?: string | undefined
  place?: string | undefined
  exercises: NewRoutineEntryArgs[]
}

export interface RoutineUpdateArgs {
  routineId: string
  dryRun: boolean
  expectedVersion?: number | undefined
  name?: string | undefined
  description?: string | null | undefined
  placeId?: string | null | undefined
  place?: string | undefined
  archived?: boolean | undefined
  exercises?: RoutineEntryArgs[] | undefined
  removeExercises?: number[] | undefined
}

export function routineCreateSchema(hasExercisesRead: boolean, hasPlacesRead: boolean): z.ZodType<RoutineCreateArgs, unknown> {
  const entry = hasExercisesRead ? newByIdOrName : newById
  const schema = z
    .strictObject({
      id: previewIdField('Routine'),
      dryRun: dryRunField(),
      name: routineName,
      description: z.string().optional(),
      placeId: placeIdField,
      ...(hasPlacesRead ? { place: placeNameField } : {}),
      exercises: z.array(entry).min(1).max(MAX_NEW_ENTRIES).describe('One to 30 exercises, in order.'),
    })
    .refine(noBothPlaces, 'Give at most one of placeId or place.')
  return schema as z.ZodType<RoutineCreateArgs, unknown>
}

export const UPDATE_ROUTINE_FIELDS = ['name', 'description', 'placeId', 'place', 'archived', 'exercises'] as const

const newCount = (a: { exercises?: unknown[] | undefined }) => (a.exercises ?? []).filter((e) => !(typeof e === 'object' && e !== null && 'from' in e)).length

export function routineUpdateSchema(hasExercisesRead: boolean, hasPlacesRead: boolean): z.ZodType<RoutineUpdateArgs, unknown> {
  const entry = z.union([kept, hasExercisesRead ? newByIdOrName : newById])
  const schema = z
    .strictObject({
      routineId: id.describe('The routine to change.'),
      dryRun: dryRunField('without changing anything', 'apply'),
      expectedVersion: expectedVersionField,
      name: routineName.optional(),
      description: z.string().nullable().optional().describe('Replaces the description; null removes it.'),
      placeId: id.nullable().optional().describe('The place this routine is for; null removes it.'),
      ...(hasPlacesRead ? { place: placeNameField } : {}),
      archived: z.boolean().optional().describe('True hides the routine from the list without deleting it.'),
      exercises: z.array(entry).max(MAX_ENTRIES).optional().describe(
        'The complete new exercise list, in order. Keep an entry with {from: n} (its position in the preview), add one with exerciseId or exerciseName. Every current position must be kept or listed in removeExercises.'),
      removeExercises: z.array(z.number().int().min(1).max(MAX_ENTRIES)).optional().describe('Positions (as previewed) to remove.'),
    })
    .refine((a) => UPDATE_ROUTINE_FIELDS.some((k) => (a as Record<string, unknown>)[k] !== undefined), 'Name at least one field to change.')
    .refine((a) => a.removeExercises == null || a.exercises != null, 'To remove entries, give the full exercises list too.')
    .refine((a) => new Set(a.removeExercises ?? []).size === (a.removeExercises ?? []).length, 'A position is listed twice in removeExercises.')
    .refine((a) => newCount(a) <= MAX_NEW_ENTRIES, `At most ${String(MAX_NEW_ENTRIES)} new exercises per call.`)
    .refine(noBothPlaces, 'Give at most one of placeId or place.')
    .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)
  return schema as z.ZodType<RoutineUpdateArgs, unknown>
}

export const routineDeleteSchema = z
  .strictObject({
    routineId: id.describe('The routine to delete.'),
    dryRun: dryRunField('without deleting', 'delete'),
    expectedVersion: expectedVersionField,
  })
  .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)
export type RoutineDeleteArgs = z.infer<typeof routineDeleteSchema>

export const routineFromSessionSchema = z.strictObject({
  sessionId: id.describe('The logged session to turn into a routine.'),
  id: previewIdField('Routine'),
  dryRun: dryRunField('the server-composed routine without saving'),
  name: routineName.optional().describe('Defaults to the session note, or its date.'),
  description: z.string().optional(),
})
export type RoutineFromSessionArgs = z.infer<typeof routineFromSessionSchema>
