export type LoggingKind = 'STRENGTH' | 'CARDIO' | 'HOLD'
export type SetType = 'WARMUP' | 'WORKING' | 'DROP' | 'FAILURE'
export type SessionStatus = 'DRAFT' | 'COMPLETED'

/**
 * One logged set. Every measurement is nullable because the three logging kinds use disjoint
 * subsets: a `STRENGTH` set has reps and weight, a `CARDIO` set has duration, distance and rpm, a
 * `HOLD` set has duration alone.
 */
export type SetDraft = {
  id: string
  setIndex: number
  setType: SetType
  reps: number | null
  /** For a rep count that is not a number — `"8/leg"`, `"AMRAP"`. Never both this and `reps`. */
  repsLabel: string | null
  weightKg: number | null
  perSide: boolean
  durationSeconds: number | null
  distanceKm: number | null
  rpm: number | null
  /** 0–10. `0` is a set taken to failure — the most informative value the field holds. */
  rir: number | null
  /** 6–10. There is no `rpe: 0`; "not rated" is `null`. Never set alongside `rir`. */
  rpe: number | null
  restSeconds: number | null
  completed: boolean
  note: string | null
}

/**
 * One exercise within a session, carrying the prescription it was given on the day.
 *
 * The `target*` fields are written when the session is composed and never re-read from the routine
 * afterwards — that is V15's stated purpose. A `null` target means the session carried **no**
 * prescription; it does not mean the prescription was missed.
 */
export type SessionExerciseDraft = {
  id: string
  exerciseId: string | null
  customName: string | null
  orderIndex: number
  kind: LoggingKind
  /** When true, `weightKg` on this exercise's sets means *added* load, not the total moved. */
  bodyweight: boolean
  /**
   * Adjacent entries sharing a value form one superset. Written by `compose.ts`, which copies the
   * key off the routine entry the session was composed from — so it is only ever non-null for a
   * routine the editor has linked (sub-project 5d; before it, nothing could put a value on a
   * routine entry and this was always null). An exercise added on the session screen itself starts
   * with no key: `SessionPage`'s `newExercise` writes null, and the session screen has no link
   * control of its own.
   */
  supersetGroup: string | null
  targetSets: number | null
  targetReps: number | null
  targetSetReps?: string[] | null
  targetWeightKg: number | null
  targetDurationSeconds: number | null
  targetRestSeconds: number | null
  /** Free text on the exercise itself, distinct from a set's own `note`. Maps to `text`, unbounded. */
  note: string | null
  sets: SetDraft[]
}

/**
 * An exercise-level edit. The function form receives the newest copy of the exercise, for edits
 * (such as adding a set) that depend on what the exercise already holds.
 */
export type ExercisePatch =
  | Partial<SessionExerciseDraft>
  | ((exercise: SessionExerciseDraft) => Partial<SessionExerciseDraft>)

/** A whole-session edit, applied by the page to the newest draft rather than the one a child rendered. */
export type DraftUpdate = (draft: SessionDraft) => SessionDraft

export type SessionDraft = {
  performedOn: string
  placeId: string | null
  status: SessionStatus
  startedAt: string | null
  completedAt: string | null
  /**
   * When this device reopened the session, kept until a push is judged. The server measures BR-03
   * against it (spec 2026-09-28 §3.1); a pull overwrites it away. Optional because the server
   * never sends it.
   */
  reopenedAt?: string | null
  /**
   * Whole-session duration, distinct from a set's own `durationSeconds`. Set only when a client
   * sends it (MCP, import); the PWA never does. Read it through `sessionDurationSeconds`, which
   * falls back to the start and completion stamps.
   */
  durationSeconds: number | null
  perceivedEffort: number | null
  note: string | null
  /** Which routine this was composed from. Write-once: the server's replace path cannot change it. */
  routineId: string | null
  exercises: SessionExerciseDraft[]
}

/** What a previous session contributes to a prefill. Deliberately narrower than `SetDraft`. */
export type EligibleSet = {
  reps: number | null
  repsLabel: string | null
  weightKg: number | null
  perSide: boolean
  restSeconds: number | null
}
