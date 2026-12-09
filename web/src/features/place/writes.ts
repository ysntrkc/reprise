import { uuidv7 } from '../../lib/uuidv7'
import { enqueue } from '../../db/outbox'
import type { RepriseDb } from '../../db/schema'
import { identityOf, mergeRack, parseRack, type RackEntry } from '../equipment/model'

/**
 * Place writes go through the outbox, because `SyncEntityType.PLACE` is pushable.
 *
 * This is the opposite of `features/exercise/writes.ts`, which calls REST directly precisely
 * because EXERCISE is `pushable = false` and a queued mutation would be refused FORBIDDEN and
 * dead-lettered. The two files look identical from a call site; the difference is which side of
 * that flag their type sits on. A new gym is named while standing in it with no signal, so this
 * one must survive being offline.
 *
 * No `runSync` here, unlike `features/exercise/writes.ts`'s call sites. That path writes only to
 * REST and never touches the mirror, so without a pull the row it just created is invisible on a
 * screen that reads Dexie. This path writes the mirror row itself, in the same transaction as the
 * outbox entry below — `useLiveQuery` shows the place the instant the write commits, and
 * `useSyncLoop` already owns pushing the queue on its poll and on reconnect.
 */

/**
 * The shape both the mirror row's `data` and the outbox payload carry — see `write` below.
 *
 * `mode`/`equipment` joined `name`/`archived` here in Task 13 (R26/R27). Before that, `PlaceDraft`
 * was `{ name, archived }` and `write`'s `data: { ...draft }` was a FULL REPLACE of the mirror row's
 * `data` — so `renamePlace`/`setArchived`, which only ever built a two-field draft, silently wiped
 * whatever `mode`/`equipment` V17 had added. It self-healed on the next pull (`UpdatePlaceRequest`
 * is tri-state, so the two omitted fields left the server copy untouched), but until then a
 * described rack vanished from the screen that just worked. Every writer below now reads and
 * resends all four fields, the same rule `renamePlace` already applied to `archived`.
 */
export type PlaceDraft = {
  name: string
  archived: boolean
  mode: 'INFERRED' | 'DESCRIBED'
  /**
   * The stored document, not parsed entries: rename/archive pass it through untouched and the rack
   * editor builds it with `mergeRack`, so an entry this client cannot read (a native-unit one,
   * sub-project 46) is never dropped by a write that did not edit it.
   */
  equipment: unknown[]
}

/** A native (kind, unit) the user explicitly removed — the wire shape of `removeNativeEquipment`. */
export type NativeRemoval = { kind: string; unit: 'kg' | 'lb' }

/**
 * D7 write-only commands. They live in the queued payload alone, never in the mirror row, and
 * `nativeEquipmentVersion` is local until the generated request type carries it (lead reconciles).
 */
type QueuedCommands = { nativeEquipmentVersion: 1; removeNativeEquipment?: NativeRemoval[] }

const keyOf = (r: NativeRemoval): string => `${r.kind}|${r.unit}`

/** The stored rack document exactly as the mirror holds it; absent means never described. */
function storedEquipment(data: Record<string, unknown>): unknown[] {
  return Array.isArray(data.equipment) ? (data.equipment as unknown[]) : []
}

/** `data.mode` on a row written before V17, or before this task, has no key at all — active. */
function modeFromRow(data: Record<string, unknown>): 'INFERRED' | 'DESCRIBED' {
  return data.mode === 'DESCRIBED' ? 'DESCRIBED' : 'INFERRED'
}

/**
 * Every write goes through here, and every one of them writes the mirror and the outbox in a
 * single Dexie transaction. `enqueue` opens that transaction; Dexie joins a nested one to the
 * parent, so the mirror write below and the queue write inside `enqueue` commit or roll back
 * together — exactly as `features/routine/writes.ts:63-89` does for the pushable neighbour this
 * file is modelled on.
 */
async function write(
  db: RepriseDb,
  id: string,
  draft: PlaceDraft,
  baseVersion: number | null,
  now: string,
  removals: NativeRemoval[] = [],
): Promise<void> {
  await db.transaction('rw', db.places, db.outbox, async () => {
    // PLACE composition: removals still pending for this place survive a later write; a key the
    // final equipment holds again is cancelled, so commands and entries stay disjoint.
    const pendingRow = await db.outbox.get(['PLACE', id])
    const pending = pendingRow?.payload as { removeNativeEquipment?: NativeRemoval[] } | undefined
    // A create still waiting to push (baseVersion null, kept by mergeMutation) has no stored rack to
    // remove from, and the server refuses removals on create: the mirror merge alone is the removal.
    const creating = baseVersion === null || (pendingRow !== undefined && pendingRow.baseVersion === null)
    const held = new Set(parseRack(draft.equipment).map(identityOf))
    const all = new Map<string, NativeRemoval>()
    for (const r of [...(pending?.removeNativeEquipment ?? []), ...removals]) all.set(keyOf(r), r)
    const removeNativeEquipment = creating ? [] : [...all.values()].filter((r) => !held.has(keyOf(r)))
    const commands: QueuedCommands = {
      nativeEquipmentVersion: 1,
      ...(removeNativeEquipment.length > 0 ? { removeNativeEquipment } : {}),
    }
    await db.places.put({
      id,
      version: baseVersion ?? 0,
      updatedAt: now,
      deletedAt: null,
      clientUpdatedAt: now,
      data: { ...draft },
    })
    await enqueue(db, {
      entityType: 'PLACE',
      entityId: id,
      operation: 'UPSERT',
      baseVersion,
      clientUpdatedAt: now,
      queuedAt: now,
      payload: { ...draft, ...commands },
    })
  })
}

export async function createPlace(db: RepriseDb, name: string, now: string): Promise<string> {
  // Key Decision 1: the client mints the key, so the row keeps its identity across the boundary.
  const id = uuidv7()
  // baseVersion null asserts "this row is new". A 0 would claim a server version never seen.
  // A place created here is always active — `CreatePlaceRequest` has no `archived` field, and
  // `PlaceController`'s own POST always starts a place active.
  await write(db, id, { name, archived: false, mode: 'INFERRED', equipment: [] }, null, now)
  return id
}

/**
 * `baseVersion` is taken from the caller rather than read off the row for the reason
 * `updateRoutine` gives at length (`features/routine/writes.ts:110-115`): the version an edit
 * asserts is the one the form was populated from, and reading the row's current version here would
 * assert the user based their edit on data they were never shown.
 *
 * The row's current `archived` value is read and resent rather than omitted. `UpdatePlaceRequest`
 * (`api/.../place/dto/request/UpdatePlaceRequest.java`) makes `archived` a boxed `Boolean` so an
 * absent field means "no change" — but resending the value already on the row is equivalent to
 * that and keeps this writer to one shape (`PlaceDraft`) shared with `archivePlace` and `write`,
 * rather than a second payload shape that omits the field.
 */
export async function renamePlace(
  db: RepriseDb,
  id: string,
  name: string,
  now: string,
  baseVersion: number,
): Promise<void> {
  const existing = await db.places.get(id)
  if (!existing) throw new Error(`No local place ${id}`)
  const archived = existing.data.archived === true
  const mode = modeFromRow(existing.data)
  const equipment = storedEquipment(existing.data)
  await write(db, id, { name, archived, mode, equipment }, baseVersion, now)
}

/**
 * The shared implementation behind `archivePlace` and `unarchivePlace`. Both toggle exactly one
 * field and resend the other unchanged; a single `setArchived(id, boolean)` at a call site would
 * read as a toggle when the button pressing it is not one, which is why this stays private and the
 * two exported names each fix the boolean they mean.
 *
 * `name` is resent even though only `archived` is changing: `UpdatePlaceRequest.name` is
 * `@NotBlank` on every PATCH, unlike `PatchRoutineRequest`'s optional one — a place has exactly two
 * fields, and the request's own javadoc records that a caller changing one is expected to resend
 * the other. Reading it off the row rather than taking it as a parameter keeps both call sites to
 * "archive this id" / "unarchive this id", which is all the callers this task's brief describes
 * ever need to say.
 */
async function setArchived(
  db: RepriseDb,
  id: string,
  archived: boolean,
  now: string,
  baseVersion: number,
): Promise<void> {
  const existing = await db.places.get(id)
  if (!existing) throw new Error(`No local place ${id}`)
  const name = String(existing.data.name)
  const mode = modeFromRow(existing.data)
  const equipment = storedEquipment(existing.data)
  await write(db, id, { name, archived, mode, equipment }, baseVersion, now)
}

/** The only removal affordance a place had before RULING 1 — see `unarchivePlace` below it. */
export async function archivePlace(
  db: RepriseDb,
  id: string,
  now: string,
  baseVersion: number,
): Promise<void> {
  await setArchived(db, id, true, now, baseVersion)
}

/**
 * RULING 1 (Task 12 brief, decided by the user 2026-09-08): archiving is reversible. The server has
 * always accepted an explicit `archived: false` against an archived row as a genuine un-archive —
 * Task 7b built and tested it — but until the Places settings page, no client surface reached it,
 * so archiving a place by mistake was unrecoverable inside the app even though every routine and
 * session kept its foreign key to it.
 */
export async function unarchivePlace(
  db: RepriseDb,
  id: string,
  now: string,
  baseVersion: number,
): Promise<void> {
  await setArchived(db, id, false, now, baseVersion)
}

/**
 * R26: the rack editor's writer, in place of the brief's `updatePlace` — that name was never
 * written by any task.
 *
 * Unlike `renamePlace`/`setArchived`, `mode` and `equipment` arrive as parameters rather than being
 * read off the row: they are the fields THIS caller is changing. `name` and `archived` are read and
 * resent unchanged, the same rule the other two writers apply to the fields they are not touching.
 */
export async function describePlace(
  db: RepriseDb,
  id: string,
  _requestedMode: 'INFERRED' | 'DESCRIBED',
  equipment: RackEntry[],
  now: string,
  baseVersion: number,
  removals: NativeRemoval[] = [],
): Promise<void> {
  const existing = await db.places.get(id)
  if (!existing) throw new Error(`No local place ${id}`)
  const name = String(existing.data.name)
  const archived = existing.data.archived === true
  const merged = mergeRack(existing.data.equipment, equipment, removals.map(keyOf))
  // The merged list decides the mode: carried or unread entries are described equipment, and a
  // caller's stale INFERRED must not hide them.
  const kept = merged.length > 0 ? 'DESCRIBED' : 'INFERRED'
  await write(db, id, { name, archived, mode: kept, equipment: merged }, baseVersion, now, removals)
}
