import * as z from 'zod/v4'
import { EXPECTED_VERSION_MESSAGE, expectedVersionField, requireExpectedVersion } from './confirm.js'
import { dryRunField, id } from './schemas.js'
import { setFields } from './writeSchemas.js'

export const MAX_EDITS = 50

export type SetType = 'WARMUP' | 'WORKING' | 'DROP' | 'FAILURE'

export interface SetChangeArgs {
  exercise: number
  set: number
  setType?: SetType | undefined
  reps?: number | null | undefined
  repsLabel?: string | null | undefined
  weightKg?: number | null | undefined
  perSide?: boolean | undefined
  durationSeconds?: number | null | undefined
  distanceKm?: number | null | undefined
  rpm?: number | null | undefined
  rir?: number | null | undefined
  rpe?: number | null | undefined
  restSeconds?: number | null | undefined
  completed?: boolean | undefined
  note?: string | null | undefined
}

export interface SetAddArgs {
  exercise: number
  setType?: SetType | undefined
  reps?: number | undefined
  repsLabel?: string | undefined
  weightKg?: number | undefined
  perSide?: boolean | undefined
  durationSeconds?: number | undefined
  distanceKm?: number | undefined
  rpm?: number | undefined
  rir?: number | undefined
  rpe?: number | undefined
  restSeconds?: number | undefined
  completed?: boolean | undefined
  note?: string | undefined
}

export interface SetRemoveArgs {
  exercise: number
  set: number
}

export interface SetEditArgs {
  sessionId: string
  dryRun: boolean
  expectedVersion?: number | undefined
  changeSets?: SetChangeArgs[] | undefined
  addSets?: SetAddArgs[] | undefined
  removeSets?: SetRemoveArgs[] | undefined
}

export const SET_FIELD_NAMES = ['setType', 'reps', 'repsLabel', 'weightKg', 'perSide', 'durationSeconds', 'distanceKm', 'rpm', 'rir', 'rpe', 'restSeconds', 'completed', 'note'] as const

const position = z.number().int().min(1)
const repsLabel = z.string().min(1).max(20)
const completed = z.boolean()
const notBoth = (s: { rir?: number | null | undefined; rpe?: number | null | undefined }) => s.rir == null || s.rpe == null
const NOT_BOTH = 'Give rir or rpe, not both.'

const addSet = z
  .strictObject({ exercise: position, ...setFields, repsLabel: repsLabel.optional(), completed: completed.optional() })
  .refine(notBoth, NOT_BOTH)

const changeSet = z
  .strictObject({
    exercise: position,
    set: position,
    setType: setFields.setType,
    perSide: setFields.perSide.describe('True when weightKg is the load on each side. Omitting perSide on a change keeps the existing value.'),
    completed: completed.optional(),
    reps: setFields.reps.nullable(),
    repsLabel: repsLabel.nullable().optional(),
    weightKg: setFields.weightKg.nullable(),
    durationSeconds: setFields.durationSeconds.nullable(),
    distanceKm: setFields.distanceKm.nullable(),
    rpm: setFields.rpm.nullable(),
    rir: setFields.rir.nullable(),
    rpe: setFields.rpe.nullable(),
    restSeconds: setFields.restSeconds.nullable(),
    note: setFields.note.nullable(),
  })
  .describe('Change one set: a field you name replaces it, null clears it, a field you omit stays as it is.')
  .refine((c) => SET_FIELD_NAMES.some((k) => k in c), 'Name at least one field to change.')
  .refine(notBoth, NOT_BOTH)

const removeSet = z.strictObject({ exercise: position, set: position })

const list = <T extends z.ZodType>(item: T, what: string) => z.array(item).max(MAX_EDITS).optional().describe(what)

export const setEditSchema = z
  .strictObject({
    sessionId: id.describe('The session whose sets change.'),
    dryRun: dryRunField('without changing anything', 'apply'),
    expectedVersion: expectedVersionField,
    changeSets: list(changeSet, 'Sets to change, by exercise position (#n) and set position as get_workout_session or the preview shows them.'),
    addSets: list(addSet, 'Sets to add at the end of each exercise. For a new dumbbell set, omitting perSide means weight is per hand.'),
    removeSets: list(removeSet, 'Sets to remove, by exercise and set position.'),
  })
  .refine((a) => (a.changeSets?.length ?? 0) + (a.addSets?.length ?? 0) + (a.removeSets?.length ?? 0) > 0, 'Name at least one set to change, add or remove.')
  .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE) as z.ZodType<SetEditArgs, unknown>
