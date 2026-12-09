import * as z from 'zod/v4'
import { expectedVersionField, EXPECTED_VERSION_MESSAGE, requireExpectedVersion } from './confirm.js'
import { dryRunField, id, PREVIEW_ID_MESSAGE, previewIdField, requirePreviewId } from './schemas.js'

/** The spellings the app's muscle balance treats as canonical (`web/src/features/balance/muscles.ts`). */
export const CANONICAL_MUSCLES = [
  'abdominals', 'abductors', 'adductors', 'biceps', 'calves', 'chest', 'forearms', 'glutes',
  'hamstrings', 'lats', 'lower back', 'middle back', 'neck', 'quadriceps', 'shoulders', 'traps',
  'triceps',
] as const

const muscles = (which: string) =>
  z
    .array(z.string().trim().min(1).max(40))
    .min(1)
    .max(10)
    .optional()
    .describe(`${which} muscles, free text. Prefer these spellings, which the app's muscle balance groups by: ${CANONICAL_MUSCLES.join(', ')}.`)

export const exerciseFields = {
  name: z.string().trim().min(1).max(160).describe('The name the user wants to see, up to 160 characters.'),
  defaultKind: z
    .enum(['STRENGTH', 'CARDIO', 'HOLD'])
    .describe('How its sets are normally logged: STRENGTH (weight and reps, the default), CARDIO (duration and distance) or HOLD (duration).'),
  equipment: z.string().trim().min(1).max(40).optional().describe('Equipment, lowercase like the catalogue: barbell, dumbbell, cable, machine, body only, …'),
  category: z.string().trim().min(1).max(30).optional().describe('Category, lowercase like the catalogue: strength, cardio, stretching, plyometrics, …'),
  primaryMuscles: muscles('Primary'),
  secondaryMuscles: muscles('Secondary'),
  instructions: z.array(z.string().trim().min(1).max(500)).min(1).max(20).optional().describe('How to perform it, one step per entry, up to 20.'),
}

/**
 * The strict input schema for `create_custom_exercise`. Bounds are `CreateExerciseRequest`'s, or
 * narrower; muscles stay free text (spec R2) and force, level and mechanic are not offered (R4).
 */
export const exerciseCreateSchema = z
  .strictObject({
    id: previewIdField('Exercise'),
    dryRun: dryRunField(),
    ...exerciseFields,
    defaultKind: exerciseFields.defaultKind.default('STRENGTH'),
  })
  .refine(requirePreviewId, PREVIEW_ID_MESSAGE)

export type ExerciseCreateArgs = z.output<typeof exerciseCreateSchema>

export const EDITABLE = ['name', 'defaultKind', 'equipment', 'category', 'primaryMuscles', 'secondaryMuscles', 'instructions'] as const

export const CLEARABLE = ['equipment', 'category', 'primaryMuscles', 'secondaryMuscles', 'instructions'] as const
export type ClearableExerciseField = (typeof CLEARABLE)[number]

const setAndCleared = (a: Record<string, unknown>): ClearableExerciseField[] => {
  const clearFields = a.clearFields as ClearableExerciseField[] | undefined
  return (clearFields ?? []).filter((f) => a[f] != null)
}

export const exerciseUpdateSchema = z
  .strictObject({
    id: id.describe('The custom exercise to change.'),
    dryRun: dryRunField('without saving', 'apply'),
    expectedVersion: expectedVersionField,
    name: exerciseFields.name.optional(),
    defaultKind: exerciseFields.defaultKind.optional(),
    equipment: exerciseFields.equipment,
    category: exerciseFields.category,
    primaryMuscles: exerciseFields.primaryMuscles,
    secondaryMuscles: exerciseFields.secondaryMuscles,
    instructions: exerciseFields.instructions,
    clearFields: z
      .array(z.enum(CLEARABLE))
      .min(1)
      .optional()
      .describe(
        'Fields to empty: equipment, category, primaryMuscles, secondaryMuscles, instructions. A field cannot be both given a value and cleared.',
      ),
  })
  .refine(
    (a) => EDITABLE.some((k) => a[k] !== undefined) || (a.clearFields?.length ?? 0) > 0,
    'Name at least one field to change.',
  )
  .refine(
    (a) => setAndCleared(a).length === 0,
    {
      error: (issue) =>
        `A field cannot be both set and cleared: ${setAndCleared(issue.input as Record<string, unknown>).join(', ')}.`,
    },
  )
  .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)

export type ExerciseUpdateArgs = z.output<typeof exerciseUpdateSchema>

export const exerciseDeleteSchema = z
  .strictObject({
    id: id.describe('The custom exercise to delete.'),
    dryRun: dryRunField('without deleting', 'delete'),
    expectedVersion: expectedVersionField,
  })
  .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)

export type ExerciseDeleteArgs = z.output<typeof exerciseDeleteSchema>
