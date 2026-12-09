import type { MirroredRow } from '../../db/schema'
import type { RoutineEntry } from '../progression/rules'
import type { Prescription } from '../progression/types'
import { repsForSet, startingWeightForSet } from '../routine/perSet'
import { defaultPerSide } from './kinds'
import type {
  EligibleSet,
  SessionDraft,
  SessionExerciseDraft,
  SetDraft,
  LoggingKind,
} from './types'

export type ComposeOptions = {
  routine: MirroredRow
  /** Keyed by exercise id, `[]` where there is no history. From `lastValuesByExercise`. */
  lastValues: Map<string, EligibleSet[]>
  performedOn: string
  placeId?: string | null
  note?: string | null
  /** Injected so tests can assert order without asserting randomness. Production passes `uuidv7`. */
  mintId: () => string
  prescriptions?: Map<string, Prescription>
  exercises?: MirroredRow[]
}

type StoredEntry = Record<string, unknown>

const asNumber = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null

const asString = (value: unknown): string | null => (typeof value === 'string' ? value : null)

/**
 * `ExerciseSetFields.MAX_SETS_PER_EXERCISE` on the server — the same constant `validate.ts`'s
 * `sets.max(100, ...)` enforces here. `SessionDraftFactory.setCount` clamps a routine's
 * `targetSets` to this range before building the set list, for a routine row written before the
 * routine side's own `@Max` existed; this clamp is that same second enforcement point, offline.
 * `targetSets` itself is stored and forwarded unclamped either way — only the list of composed
 * sets is capped, matching `SessionExerciseFields.targetSets` carrying no `@Max` of its own.
 */
const MAX_SETS_PER_EXERCISE = 100

const clampSetCount = (count: number): number => Math.min(Math.max(count, 0), MAX_SETS_PER_EXERCISE)

/**
 * Compose a draft session from a routine and the user's own history, entirely locally.
 *
 * The precedence below is `docs/reprise-api-endpoints.md`'s, restated: this function and
 * `SessionFromRoutineDrafter` must produce the same draft for the same inputs, and the tests in
 * `compose.test.ts` are what keeps that true. The server route is not called — it cannot be
 * reached offline, and neither can the `/last-values` prefill it depends on.
 */
export function composeFromRoutine(options: ComposeOptions): SessionDraft {
  const entries = Array.isArray(options.routine.data.exercises)
    ? (options.routine.data.exercises as StoredEntry[])
    : []

  return {
    performedOn: options.performedOn,
    // Matches SessionFromRoutineDrafter.placeIdFor's plain passthrough (request.placeId() != null
    // ? request.placeId() : routine.placeId()): both are the same UUID referencing the same
    // `places` row, so there is nothing left to convert, unlike the pre-cutover version's
    // asString(...) as SessionPlace cast.
    placeId: options.placeId ?? asString(options.routine.data.placeId) ?? null,
    // Always DRAFT. A session composed from a template records something that has not happened yet.
    status: 'DRAFT',
    startedAt: null,
    completedAt: null,
    durationSeconds: null,
    perceivedEffort: null,
    note: options.note ?? null,
    routineId: options.routine.id,
    exercises: entries
      .slice()
      .sort((a, b) => (asNumber(a.orderIndex) ?? 0) - (asNumber(b.orderIndex) ?? 0))
      .map((entry, index) => composeExercise(entry, index, options)),
  }
}

/**
 * The scalar weight a session entry freezes: the prescription's, else the routine's starting weight
 * for a strength entry with no eligible history. Shared with the drift check, which must judge
 * against what composition actually wrote and not against the raw prescription.
 */
export function frozenTargetWeightKg(
  prescription: Prescription | null,
  entry: RoutineEntry,
  hasHistory: boolean,
): number | null {
  const prescribed = prescription != null && prescription.rule !== 'NONE' ? prescription : undefined
  if (prescribed?.rule === 'PYRAMID') return null
  const starting = ((asString(entry.kind) as LoggingKind | null) ?? 'STRENGTH') === 'STRENGTH' && !hasHistory
  return prescribed?.weightKg ?? (starting ? asNumber(entry.targetWeightKg) : null)
}

function composeExercise(
  entry: StoredEntry,
  orderIndex: number,
  options: ComposeOptions,
): SessionExerciseDraft {
  const exerciseId = asString(entry.exerciseId)
  const recommendation = exerciseId ? options.prescriptions?.get(exerciseId) : undefined
  const prescribed = recommendation?.rule !== 'NONE' ? recommendation : undefined
  const eligible = exerciseId ? (options.lastValues.get(exerciseId) ?? []) : []
  const equipment = exerciseId ? options.exercises?.find((row) => row.id === exerciseId)?.data.equipment : null
  const perSide = defaultPerSide(equipment)
  const targetSets = asNumber(entry.targetSets)
  const targetRestSeconds = asNumber(entry.targetRestSeconds)
  const parsedReps = splitTargetReps(asString(entry.targetReps))
  const targetReps = prescribed?.reps ?? parsedReps.reps

  const kind = (asString(entry.kind) as LoggingKind | null) ?? 'STRENGTH'

  // Spec §5: prescription → last values → routine starting weight → none.
  const starting = kind === 'STRENGTH' && eligible.length === 0

  // Precedence: the routine's own count; else what was actually done last time; else one set to
  // log into. Zero sets would be a session the user cannot write in. The routine's own count is
  // clamped to [0, 100] — see clampSetCount — so a legacy routine that composes fine online does
  // not fail validate.ts's own 100-set cap the moment it is composed offline.
  const setCount =
    targetSets === null ? (eligible.length > 0 ? eligible.length : 1) : clampSetCount(targetSets)

  return {
    id: options.mintId(),
    exerciseId,
    customName: asString(entry.customName),
    orderIndex,
    kind,
    // Wire field is `bodyweight` (see routine_exercises.is_bodyweight ↦ RoutineExerciseResponse's
    // `bodyweight` accessor) — not `isBodyweight`.
    bodyweight: entry.bodyweight === true,
    supersetGroup: asString(entry.supersetGroup),
    targetSets,
    targetReps,
    targetSetReps: Array.isArray(entry.targetSetReps) ? [...(entry.targetSetReps as string[])] : null,
    // The routine carries duration; F-21 supplies a user's own history-derived weight.
    targetWeightKg: frozenTargetWeightKg(recommendation ?? null, entry, eligible.length > 0),
    targetDurationSeconds: prescribed?.durationSeconds ?? asNumber(entry.targetDurationSeconds),
    targetRestSeconds,
    // The routine's cue for this exercise, copied so it can be edited in the session without
    // touching the routine; `SessionDraftFactory` does the same.
    note: asString(entry.note),
    sets: Array.from({ length: setCount }, (_unused, setIndex) => {
      const setReps = prescribed?.reps != null
        ? { reps: prescribed.reps, label: null }
        : splitTargetReps(asString(repsForSet(entry, setIndex)))
      return composeSet(setIndex, eligible, options, {
        perSide,
        targetReps: setReps.reps,
        targetRepsLabel: setReps.label,
        targetRestSeconds,
        targetWeightKg: prescribed?.setWeightsKg?.[setIndex] ?? prescribed?.weightKg ?? null,
        startingWeightKg: starting ? asNumber(startingWeightForSet(entry, setIndex)) : null,
        targetDurationSeconds: prescribed?.durationSeconds ?? null,
      })
    }),
  }
}

function composeSet(
  setIndex: number,
  eligible: EligibleSet[],
  options: ComposeOptions,
  targets: {
    perSide: boolean
    targetReps: number | null
    targetRepsLabel: string | null
    targetRestSeconds: number | null
    targetWeightKg: number | null
    startingWeightKg: number | null
    targetDurationSeconds: number | null
  },
): SetDraft {
  // Past the end of the history, the surplus repeats the LAST eligible set: the routine asks for
  // four and you did three, so the fourth is another of the third.
  const source = eligible[setIndex] ?? eligible[eligible.length - 1] ?? null
  const targetsReps = targets.targetReps !== null || targets.targetRepsLabel !== null

  return {
    id: options.mintId(),
    setIndex,
    setType: 'WORKING',
    // The routine's target overrides the history wherever it states one, and only ever one of the
    // pair is set — a set carrying both a count and a label says two different things.
    reps: targetsReps ? targets.targetReps : (source?.reps ?? null),
    // History never supplies a label — the server's `RepsFields` fallback branch hardcodes
    // `null` there, so a set carried through from history keeps its numeric reps only.
    repsLabel: targetsReps ? targets.targetRepsLabel : null,
    weightKg: targets.targetWeightKg ?? source?.weightKg ?? targets.startingWeightKg ?? null,
    perSide: source?.perSide ?? targets.perSide,
    durationSeconds: targets.targetDurationSeconds ?? null,
    distanceKm: null,
    rpm: null,
    rir: null,
    rpe: null,
    restSeconds: targets.targetRestSeconds ?? source?.restSeconds ?? null,
    // Planned, not performed.
    completed: false,
    note: null,
  }
}

/**
 * `"10"` is a count; `"8-12"` and `"AMRAP"` are labels. Never both, never a coerced 8.
 *
 * Deliberately stricter than `Number()`, to match the server's `Short.parseShort`: it accepts an
 * optional sign and digits only, so `" 10"`, `"10.0"`, `"1e3"` and `"0x0A"` are labels there and
 * must be labels here. The 32767 bound is `session_exercises.target_reps` being a `smallint` — a
 * larger value composes a session the server cannot deserialize, which the user could never sync.
 */
export function splitTargetReps(target: string | null): { reps: number | null; label: string | null } {
  if (target === null) return { reps: null, label: null }
  const parsed = /^\+?\d+$/.test(target) ? Number(target) : Number.NaN
  return Number.isInteger(parsed) && parsed > 0 && parsed <= 32767
    ? { reps: parsed, label: null }
    : { reps: null, label: target }
}
