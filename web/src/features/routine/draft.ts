import { z } from 'zod'
import { readLocal, writeLocal } from '../../theme/storage'
import type { RoutineDraft, RoutineExerciseDraft } from './writes'

const number = z.number().nullable().optional().transform((value) => value ?? undefined)
const storedDraftSchema = z.object({
  basedOnVersion: z.number().int().nonnegative().nullable(),
  values: z.object({
    name: z.string(), description: z.string().optional(), placeId: z.string().optional(), archived: z.boolean().optional(),
    exercises: z.array(z.object({
      id: z.string(), exerciseId: z.string().nullable().optional().transform((value) => value ?? null),
      customName: z.string().nullable().optional(), orderIndex: z.number().int().nonnegative(),
      supersetGroup: z.string().nullable().optional().transform((value) => value ?? null),
      kind: z.enum(['STRENGTH', 'CARDIO', 'HOLD']).optional(), bodyweight: z.boolean().optional(),
      targetSets: number, targetReps: z.string().optional(), targetSetReps: z.array(z.string()).optional(), targetDurationSeconds: number,
      targetRestSeconds: number, targetWeightKg: number, targetSetWeightsKg: z.array(z.number().nullable()).optional(), note: z.string().optional(),
    })),
  }),
})
export type StoredRoutineDraft = { values: RoutineDraft; basedOnVersion: number | null }
export const routineDraftKey = (id: string) => `reprise.routineDraft.${id}`

export function readRoutineDraft(id: string): StoredRoutineDraft | null {
  try {
    const raw = readLocal(routineDraftKey(id))
    if (raw === null) return null
    const result = storedDraftSchema.safeParse(JSON.parse(raw))
    return result.success ? result.data : null
  } catch {
    return null
  }
}
export function writeRoutineDraft(id: string, draft: StoredRoutineDraft) {
  writeLocal(routineDraftKey(id), JSON.stringify(draft))
}
export function clearRoutineDraft(id: string) {
  try { localStorage.removeItem(routineDraftKey(id)) } catch { /* Blocked storage must not block editing. */ }
}

/** Mounting an untouched input can replace absence with an empty string or NaN. */
export function draftSignature(draft: RoutineDraft): string {
  return JSON.stringify({ ...draft, description: draft.description ?? '', placeId: draft.placeId ?? '', archived: draft.archived ?? false,
    exercises: draft.exercises.map((entry) => ({ ...entry, exerciseId: entry.exerciseId ?? null, supersetGroup: entry.supersetGroup ?? null })),
  }, (key, value: unknown) => {
    if ((key !== 'name' && value === '') || (typeof value === 'number' && !Number.isFinite(value))) return undefined
    if (value != null && typeof value === 'object' && !Array.isArray(value)) {
      return Object.fromEntries(Object.entries(value).sort(([a], [b]) => a.localeCompare(b)))
    }
    return value
  })
}

export function draftFromRowData(data: Record<string, unknown> & { exercises?: unknown[] }): RoutineDraft {
  // Fields are `unknown` on the shared row shape; narrowed before use so `no-base-to-string`
  // doesn't flag a fallback expression that could, by its static type, be a plain object.
  const name = data.name as string | undefined
  const description = data.description as string | undefined
  const placeId = data.placeId as string | undefined
  return {
    name: name ?? '',
    description: description ?? '',
    placeId: placeId ?? '',
    archived: data.archived === true,
    exercises: exercisesFromRowData(data).map((exercise) => ({ ...exercise })),
  }
}

function exercisesFromRowData(data: Record<string, unknown> & { exercises?: unknown[] }): RoutineExerciseDraft[] {
  return (data.exercises ?? []) as RoutineExerciseDraft[]
}

