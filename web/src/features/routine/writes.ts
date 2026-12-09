import { uuidv7 } from '../../lib/uuidv7'
import { enqueue } from '../../db/outbox'
import type { RepriseDb } from '../../db/schema'
import type { LoggingKind } from '../session/types'

export type RoutineExerciseDraft = {
  id: string
  /** Null when the entry names a free-text `customName` instead. BR-01 admits either. */
  exerciseId: string | null
  /** Set when the catalogue has no row for this exercise. Bounded at 160, matching the column. */
  customName?: string | null
  orderIndex: number
  /**
   * What kind of work this is. Absent means the server's own `NOT NULL DEFAULT 'STRENGTH'`
   * applies. It decides what the session screen asks for: `SetRow` renders weight, reps and the
   * plate calculator for `STRENGTH`, and different fields entirely for `CARDIO` and `HOLD`.
   */
  kind?: LoggingKind
  /**
   * Wire name is `bodyweight`, **not** `isBodyweight` — `routine_exercises.is_bodyweight` maps to
   * a `bodyweight` accessor on the response. Absent is meaningful and distinct from `false`: the
   * server seeds the flag from the catalogue's `equipment` value when the entry omits it
   * (`RoutineExerciseResolver.withSeededBodyweight`, gated on `bodyweight() == null`), and an
   * explicit `false` suppresses that seed permanently.
   *
   * The editor keeps the key genuinely absent until someone states a value, which is why its
   * checkbox is the one control in the row that is not `register`ed with react-hook-form —
   * `register` on a checkbox writes the DOM's `checked` into form state at mount, and a `false`
   * nobody chose is indistinguishable on the wire from one they did.
   */
  bodyweight?: boolean
  /** Adjacent entries sharing a value form one superset. Written only by the link control. */
  supersetGroup: string | null
  targetSets?: number
  targetReps?: string
  targetSetReps?: string[]
  /** Target seconds for each timed set; only CARDIO and HOLD entries render this in the editor. */
  targetDurationSeconds?: number
  /** The rest the timer counts down after a set of this exercise, absent a per-set override. */
  targetRestSeconds?: number
  /** Target weight in kilograms (spec §6.5). Rendered only for STRENGTH entries in the routine editor. */
  targetWeightKg?: number
  targetSetWeightsKg?: (number | null)[]
  /** Maps to `text`; deliberately unbounded, unlike `customName` and `targetReps`. */
  note?: string
}

export type RoutineDraft = {
  name: string
  description?: string
  placeId?: string
  /**
   * Absent means active, per `ReplaceRoutineRequest`.
   *
   * Only the **edit** path can state it. `CreateRoutineRequest` does not accept the field at all —
   * "a new routine is active, and the origin is set only by `RoutineService.duplicate`. The server
   * owns both" — so the editor renders the Archived checkbox only when the routine already exists.
   * A create still carries the form's `false` here, which the server discards either way.
   */
  archived?: boolean
  exercises: RoutineExerciseDraft[]
}

/**
 * Every write goes through here, and every one of them writes the mirror and the outbox in a single
 * Dexie transaction. `enqueue` opens that transaction; Dexie joins a nested one to the parent, so
 * the mirror write below and the queue write inside `enqueue` commit or roll back together.
 */
async function write(
  db: RepriseDb,
  id: string,
  draft: RoutineDraft,
  baseVersion: number | null,
  now: string,
): Promise<void> {
  await db.transaction('rw', db.routines, db.outbox, async () => {
    await db.routines.put({
      id,
      version: baseVersion ?? 0,
      updatedAt: now,
      deletedAt: null,
      clientUpdatedAt: now,
      data: { ...draft },
    })
    await enqueue(db, {
      entityType: 'ROUTINE',
      entityId: id,
      operation: 'UPSERT',
      baseVersion,
      clientUpdatedAt: now,
      queuedAt: now,
      payload: { ...draft, perSetTargets: true },
    })
  })
}

export async function createRoutine(db: RepriseDb, draft: RoutineDraft, now: string): Promise<string> {
  // Key Decision 1: the client mints the key, so the row keeps its identity across the boundary.
  const id = uuidv7()
  // baseVersion null asserts "this row is new". A 0 would claim a server version never seen.
  await write(db, id, draft, null, now)
  return id
}

export async function updateRoutine(
  db: RepriseDb,
  id: string,
  draft: RoutineDraft,
  now: string,
  baseVersion: number,
): Promise<void> {
  const existing = await db.routines.get(id)
  // An edit to a row that is not there means the caller is confused, not that the row is gone on
  // purpose — unlike a delete, there is no idempotent reading of "update something absent".
  if (!existing) throw new Error(`No local routine ${id}`)
  // The version an edit asserts is the one the form was populated from, which only the caller
  // knows. Reading the row's current version here would assert the user based their edit on data
  // they were never shown, and a pull landing between mount and submit would make that assertion
  // false in exactly the way that overwrites the pulled change without ever raising a conflict.
  // The never-synced case is still handled by Task 6's merge, which keeps the pending create's
  // `baseVersion: null` regardless of what is passed here.
  await write(db, id, draft, baseVersion, now)
}

/**
 * Removes the local row outright and queues the delete.
 *
 * The row is not tombstoned locally, and that is deliberate. Tombstones are how the *server*
 * propagates a delete to other devices; the client's mirror is a cache, and `pull` already
 * hard-deletes the rows the feed reports as deleted. Tombstoning here would give the client two
 * different behaviours for one event depending on whether the delete started on this device or
 * arrived from the server. `MirroredRow.deletedAt` mirrors the server's column and is never set by
 * the client.
 *
 * The user's copy is not unrecoverable: a delete the server refuses comes back as a conflict
 * carrying `serverPayload`, which is what a restore would be built from.
 */
export async function deleteRoutine(db: RepriseDb, id: string, now: string): Promise<void> {
  // Unlike updateRoutine, this reads the version off the row rather than taking it as a parameter.
  // A delete is a whole-object act — it does not assert anything about the field values the user
  // was shown, so there is no "version the form was based on" for it to go stale against.
  const existing = await db.routines.get(id)
  // A delete against a missing row is a no-op on purpose: the delete may simply have already been
  // applied, so there is nothing confused about it the way there would be for an update.
  if (!existing) return

  await db.transaction('rw', db.routines, db.outbox, async () => {
    await db.routines.delete(id)
    await enqueue(db, {
      entityType: 'ROUTINE',
      entityId: id,
      operation: 'DELETE',
      // Read the version off the row and send it, same as `updateRoutine`. A DELETE that carries
      // no baseVersion is MALFORMED (docs/reprise-api-endpoints.md:2286) and therefore never
      // retried — getting this wrong loses the delete permanently rather than surfacing a
      // conflict. The never-synced case is still handled by Task 6's merge, not by a sentinel here.
      baseVersion: existing.version,
      clientUpdatedAt: now,
      queuedAt: now,
    })
  })
}

/** `routines.name` is `@Size(max = 120)`; the bound is on the whole value, suffix included. */
const MAX_NAME_LENGTH = 120
const COPY_SUFFIX = ' (copy)'

/**
 * The copy's name. The base is trimmed rather than the suffix, because a name cut mid-word still
 * reads as a copy of something, where one cut to "Push Day (co" reads as corruption.
 */
export function copyName(name: string): string {
  return `${name.slice(0, MAX_NAME_LENGTH - COPY_SUFFIX.length)}${COPY_SUFFIX}`
}

/**
 * Copy a routine into a new local row, offline.
 *
 * Deliberately **not** `POST /routines/{id}/duplicate`. That route sets `originRoutineId`, which no
 * other route accepts, so provenance and offline capability are exclusive here. Offline wins: the
 * gym is the primary environment, and `originRoutineId` has no reader until F-18 in v4. The server
 * route stays correct and stays uncalled.
 *
 * **The source's fields are picked explicitly, never spread.** `db/sync.ts`'s `toRow` stores
 * `data: payload` — the whole server response — so a pulled routine's row carries `id`, `version`,
 * `createdAt`, `updatedAt`, `clientUpdatedAt` and `originRoutineId` beside the authored fields.
 * `...data` copied every one of them onto a routine that is supposed to be new: the copy's outbox
 * payload named the *source's* id, and its mirror row ended up with `row.id !== row.data.id`. It
 * did not break only because `RoutineSyncHandler.applyEnvelope` substitutes `mutation.entityId()`
 * and Boot leaves `FAIL_ON_UNKNOWN_PROPERTIES` off — server leniency this client should not be
 * built on. Picking the fields means a new field on `RoutineDraft` has to be added here to be
 * copied, which is the right failure: a forgotten field loses data visibly, where a spread
 * silently smuggles server-owned state into a create.
 */
export async function duplicateRoutine(db: RepriseDb, sourceId: string, now: string): Promise<string> {
  const source = await db.routines.get(sourceId)
  if (!source) throw new Error(`No local routine ${sourceId}`)

  const data = source.data as unknown as RoutineDraft
  return createRoutine(
    db,
    duplicateDraft(data, uuidv7),
    now,
  )
}

/** Pure authored-field copy; the caller supplies fresh entry ids. */
export function duplicateDraft(data: RoutineDraft, mint: () => string): RoutineDraft {
  return {
    name: copyName(data.name ?? ''),
    description: data.description,
    placeId: data.placeId,
    // A copy is made to be used, whatever state the source was left in.
    archived: false,
    // A fresh id per entry: `routine_exercises.id` is a primary key and the source's rows still
    // hold the old values. Superset keys copy verbatim — they are scoped to one parent, and this
    // is what the server's own duplicate route does. The entry's own fields are the authored ones
    // only; `routine_exercises` has no server-owned columns in its response beyond `id`, so a
    // spread with a fresh id is honest here in a way the routine-level one was not.
    exercises: (data.exercises ?? []).map((entry) => ({ ...entry, id: mint() })),
  }
}
