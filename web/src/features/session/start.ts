import { db } from '../../db/schema'
import type { MirroredRow } from '../../db/schema'
import { uuidv7 } from '../../lib/uuidv7'
import { composeFromRoutine } from './compose'
import { lastValuesByExercise } from './lastValues'
import { createSession } from './writes'
import type { SessionDraft } from './types'
import { prescribe } from '../progression/prescribe'
import { sessionsBefore } from '../progression/history'
import type { RoutineEntry } from '../progression/rules'
import type { WeightUnit } from '../units/units'

/** The mirrored rows composition reads, and the account unit progression's default tier steps in. */
export type StartMirrors = { sessions: MirroredRow[]; places: MirroredRow[]; exercises: MirroredRow[]; unit: WeightUnit }

export function effectivePlaceId(optionPlaceId: string | null | undefined, routinePlaceId: unknown): string | null {
  return optionPlaceId ?? (typeof routinePlaceId === 'string' ? routinePlaceId : null)
}

export function startDay(stamp: string, offsetMinutes: number): string {
  return new Date(Date.parse(stamp) + offsetMinutes * 60_000).toISOString().slice(0, 10)
}

// Composition stays local: the server's from-routine route cannot be reached offline.
export async function startBlank(placeId: string | null, stamp: string, performedOn: string): Promise<string> {
  const draft: SessionDraft = {
    performedOn,
    placeId,
    status: 'DRAFT',
    startedAt: stamp,
    completedAt: null,
    durationSeconds: null,
    perceivedEffort: null,
    note: null,
    routineId: null,
    exercises: [],
  }
  return createSession(db, draft, stamp)
}

export async function startFrom(routineId: string, optionPlaceId: string | null | undefined, stamp: string,
  performedOn: string, mirrors: StartMirrors): Promise<string> {
  const routine = await db.routines.get(routineId)
  // A routine visible in the list a moment ago can be gone by the time this tap lands — the
  // list comes from a separate live query, and this device may have received a deletion from
  // another one mid-sync. Returning silently here would leave the tap looking like it did
  // nothing at all.
  if (!routine) {
    throw new Error('This routine is no longer on this device — it may have been deleted elsewhere.')
  }
  const draft = previewFrom(routine, optionPlaceId, performedOn, mirrors)
  const id = await createSession(db, { ...draft, startedAt: stamp }, stamp)
  return id
}

/** Unsaved preview and Start share the same history and progression composition. */
export function previewFrom(routine: MirroredRow, optionPlaceId: string | null | undefined, performedOn: string,
  mirrors: StartMirrors): SessionDraft {
  const { sessions, places, exercises, unit } = mirrors
  const exerciseIds = (routine.data.exercises as { exerciseId?: string }[] | undefined ?? [])
    .map((entry) => entry.exerciseId)
    .filter((entryExerciseId): entryExerciseId is string => typeof entryExerciseId === 'string')

  const routineEntries = (Array.isArray(routine.data.exercises) ? routine.data.exercises : []) as RoutineEntry[]
  const placeId = effectivePlaceId(optionPlaceId, routine.data.placeId)
  // The draft's id is minted later and is a UUIDv7 newer than every existing row, so null
  // (same-day rows included) is the same cut the logging card applies.
  const context = {
    routineId: routine.id,
    routineEntries,
    placeId,
    sessions: sessionsBefore(sessions, performedOn, null),
    places,
    exercises,
    unit,
  }
  const prescriptions = new Map(routineEntries.flatMap((entry) =>
    typeof entry.exerciseId === 'string' ? [[entry.exerciseId, prescribe(entry, context)] as const] : []))

  return composeFromRoutine({
    routine,
    lastValues: lastValuesByExercise(sessions, exerciseIds),
    performedOn,
    exercises,
    mintId: uuidv7,
    placeId,
    prescriptions,
  })
}
