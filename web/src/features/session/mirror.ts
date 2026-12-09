import { z } from 'zod'
import type { SessionDraft, SessionExerciseDraft, SetDraft } from './types'

/**
 * Turns a mirrored `workoutSessions` row's `data` into a `SessionDraft`.
 *
 * Every screen that reads a session used to cast `row.data` straight to `SessionDraft`
 * (`as unknown as SessionDraft`). That cast is a lie for any row the change feed pulled, and the
 * lie has one cause: the API sets `default-property-inclusion: non_null`
 * (`api/src/main/resources/application.yml`), so Jackson omits null fields entirely, and
 * `db/sync.ts`'s `toRow` stores the payload verbatim as `data`. A field that is `null` on the
 * server is therefore `undefined` on the client, and every `=== null` guard downstream reads it
 * wrong.
 *
 * The concrete damage that cast did:
 *   - `parseSessionDraft` gates every session write, and its schema is `.nullable()`, which accepts
 *     `null` but not `undefined`. **A session pulled from the server could not be edited or
 *     completed at all** — the write threw before reaching the outbox.
 *   - `validate.ts`'s effort refinement compared two `undefined`s against `null` and concluded a
 *     set carried both `rir` and `rpe` when it carried neither.
 *   - `SetRow` renders each effort input behind `set.rpe === null` / `set.rir === null`, so a
 *     pulled set offered neither.
 *   - `ExerciseCard` treats two `undefined` targets as a prescription and rendered "— × —" for a
 *     freehand exercise.
 *
 * Normalising once, here, fixes all four: they are one bug read at four sites.
 *
 * The same read-projection pattern as `features/exercise/catalogue.ts`, and deliberately
 * **not** `.strict()` for the same reason it gives: a server that adds a field to
 * `WorkoutSessionResponse` must not make every mirrored row unreadable on clients that predate it.
 *
 * The safety argument that shape needs here is different from the catalogue's, because sessions
 * *are* written back. A non-strict parse drops unmodelled fields, and `writes.ts` persists its
 * validated draft to both the mirror and the outbox — so a dropped field would be silent data
 * loss, which is the exact failure 5b's review caught elsewhere. Two things prevent it:
 * `sessionDraftSchema` stays `.strict()` on the write path, so an unmodelled field that reached a
 * draft is refused loudly rather than quietly stripped; and the three keys this parse *does* drop
 * (`id`, `version`, `updatedAt`) are the row envelope, which the mirror maintains separately and
 * which no write DTO declares.
 */

/** `undefined` (the server omitted it) and `null` (it is explicitly empty) mean the same thing. */
const nullable = <T extends z.ZodTypeAny>(schema: T) => schema.nullish()

const setSchema = z.object({
  id: z.string(),
  setIndex: z.number(),
  setType: z.enum(['WARMUP', 'WORKING', 'DROP', 'FAILURE']),
  reps: nullable(z.number()),
  repsLabel: nullable(z.string()),
  weightKg: nullable(z.number()),
  perSide: z.boolean(),
  durationSeconds: nullable(z.number()),
  distanceKm: nullable(z.number()),
  rpm: nullable(z.number()),
  rir: nullable(z.number()),
  rpe: nullable(z.number()),
  restSeconds: nullable(z.number()),
  completed: z.boolean(),
  note: nullable(z.string()),
})

const exerciseSchema = z.object({
  id: z.string(),
  exerciseId: nullable(z.string()),
  customName: nullable(z.string()),
  orderIndex: z.number(),
  kind: z.enum(['STRENGTH', 'CARDIO', 'HOLD']),
  bodyweight: z.boolean(),
  supersetGroup: nullable(z.string()),
  targetSets: nullable(z.number()),
  targetReps: nullable(z.number()),
  targetSetReps: nullable(z.array(z.string())),
  targetWeightKg: nullable(z.number()),
  targetDurationSeconds: nullable(z.number()),
  targetRestSeconds: nullable(z.number()),
  note: nullable(z.string()),
  sets: z.array(setSchema).default([]),
})

const sessionSchema = z.object({
  performedOn: z.string(),
  placeId: nullable(z.string()),
  status: z.enum(['DRAFT', 'COMPLETED']),
  startedAt: nullable(z.string()),
  completedAt: nullable(z.string()),
  reopenedAt: nullable(z.string()),
  durationSeconds: nullable(z.number()),
  perceivedEffort: nullable(z.number()),
  note: nullable(z.string()),
  routineId: nullable(z.string()),
  exercises: z.array(exerciseSchema).default([]),
})

const toSet = (set: z.infer<typeof setSchema>): SetDraft => ({
  id: set.id,
  setIndex: set.setIndex,
  setType: set.setType,
  reps: set.reps ?? null,
  repsLabel: set.repsLabel ?? null,
  weightKg: set.weightKg ?? null,
  perSide: set.perSide,
  durationSeconds: set.durationSeconds ?? null,
  distanceKm: set.distanceKm ?? null,
  rpm: set.rpm ?? null,
  rir: set.rir ?? null,
  rpe: set.rpe ?? null,
  restSeconds: set.restSeconds ?? null,
  completed: set.completed,
  note: set.note ?? null,
})

const toExercise = (exercise: z.infer<typeof exerciseSchema>): SessionExerciseDraft => ({
  id: exercise.id,
  exerciseId: exercise.exerciseId ?? null,
  customName: exercise.customName ?? null,
  orderIndex: exercise.orderIndex,
  kind: exercise.kind,
  bodyweight: exercise.bodyweight,
  supersetGroup: exercise.supersetGroup ?? null,
  targetSets: exercise.targetSets ?? null,
  targetReps: exercise.targetReps ?? null,
  targetSetReps: exercise.targetSetReps ?? null,
  targetWeightKg: exercise.targetWeightKg ?? null,
  targetDurationSeconds: exercise.targetDurationSeconds ?? null,
  targetRestSeconds: exercise.targetRestSeconds ?? null,
  note: exercise.note ?? null,
  sets: exercise.sets.map(toSet),
})

const project = (parsed: z.infer<typeof sessionSchema>): SessionDraft => ({
  performedOn: parsed.performedOn,
  placeId: parsed.placeId ?? null,
  status: parsed.status,
  startedAt: parsed.startedAt ?? null,
  completedAt: parsed.completedAt ?? null,
  // Only a local row written by reopenSession carries it; a pulled row never does, and adding a
  // null key to every parsed session would change the shape every caller compares against.
  ...(parsed.reopenedAt != null ? { reopenedAt: parsed.reopenedAt } : {}),
  durationSeconds: parsed.durationSeconds ?? null,
  perceivedEffort: parsed.perceivedEffort ?? null,
  note: parsed.note ?? null,
  routineId: parsed.routineId ?? null,
  exercises: parsed.exercises.map(toExercise),
})

/**
 * Throws `ZodError` if the row is not a session at all. For callers that already hold a row they
 * believe is one — the write path, tests — where a malformed row is a bug worth surfacing loudly.
 */
export function parseMirroredSession(data: Record<string, unknown>): SessionDraft {
  return project(sessionSchema.parse(data))
}

/**
 * `null` when the row cannot be read as a session.
 *
 * Rendering code needs this rather than the throwing form. The call it replaces was a cast, which
 * cannot fail; a parse can, and a throw during render blanks the screen with no explanation. A
 * caller that gets `null` here is holding a corrupt mirror row and should say so — not fall back
 * to "not found", which claims something different and untrue.
 */
export function safeParseMirroredSession(data: Record<string, unknown>): SessionDraft | null {
  const parsed = sessionSchema.safeParse(data)
  return parsed.success ? project(parsed.data) : null
}
