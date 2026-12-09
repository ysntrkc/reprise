import type { ApiClient } from '../api/client'
import { applyConflict, type PushConflict } from './conflicts'
import { pendingFor, takeBatch } from './outbox'
import {
  SYNC_META_KEY,
  type MirroredRow,
  type RepriseDb,
  type SyncEntityType,
  type SyncMeta,
} from './schema'

/** The feed's page size default is 50 and its maximum 200; out-of-range is a 400, never a clamp. */
const PAGE_LIMIT = 200

export type Deletion = { entityType: SyncEntityType; entityId: string; deletedAt: string }

export type PullPage = {
  changes: unknown[]
  deletions: Deletion[]
  nextCursor: string
  hasMore: boolean
  serverTime: string
  /**
   * Types the server serves that this bundle did not ask for. `unknown` on purpose: a server old
   * enough to predate the negotiation omits it, so it is read through {@link omittedTypesOf} rather
   * than trusted for its declared shape.
   */
  omittedTypes?: unknown
}

/**
 * Recover the entity type from a change payload's shape.
 *
 * This is the fallback the feed used before it started tagging each change with `entityType`
 * (see `declaredType` below), and it stays deliberately strict: an unrecognised shape returns
 * null and is skipped rather than guessed into a table, because writing a session into
 * `routines` corrupts the mirror in a way nothing downstream would notice. It tells apart three
 * of the four synced types and never `PLACE`, deliberately: an untagged change can only come from
 * a **server** old enough to predate the tag (`ce7d0da`), and that commit precedes the one that
 * creates the `places` table (`ab734a6`), so such a server has no place to serve. A fourth rule
 * here would have to discriminate on `name` *without* `exercises` — an absence-based test, and
 * `deadLetterUnclassified`'s javadoc below warns about exactly these discriminators: a DTO gaining
 * a field could make one ambiguous and silently stop a whole entity type mirroring while the suite
 * stayed green. (`archived` is no better a discriminator than `name`: a routine carries it too.)
 */
export function classifyChange(payload: Record<string, unknown>): SyncEntityType | null {
  if ('performedOn' in payload) return 'WORKOUT_SESSION'
  if ('primaryMuscles' in payload || 'equipment' in payload) return 'EXERCISE'
  if ('exercises' in payload && 'name' in payload) return 'ROUTINE'
  return null
}

/**
 * Every type this bundle can mirror.
 *
 * A `Record` keyed by the union, not `readonly SyncEntityType[]`. An array of the union accepts a
 * **subset** — widening `SyncEntityType` left this list three entries long, `tsc --noEmit` stayed
 * clean, and every pulled place was dropped in production. A missing key here is now a compile
 * error, which is the only form of this list that cannot silently fall behind the union again.
 */
const KNOWN_TYPES: Record<SyncEntityType, true> = {
  WORKOUT_SESSION: true,
  ROUTINE: true,
  EXERCISE: true,
  PLACE: true,
  SYMPTOM_ENTRY: true,
  SYMPTOM_ISSUE: true,
}

/** Whether the wire named a type this bundle can actually route to a table. */
function isKnownType(value: unknown): value is SyncEntityType {
  return typeof value === 'string' && Object.hasOwn(KNOWN_TYPES, value)
}

/**
 * What this bundle tells the server it can read, sent as `?types=` on every pull.
 *
 * `readonly SyncEntityType[]` is the very type the comment above rejects — but *derived* from
 * `KNOWN_TYPES` rather than written out, so it cannot fall behind the union the way a hand-listed
 * array silently did. The keys of that record are exactly the types `applyChange` can route, which
 * is precisely the promise this list makes to the server.
 */
export const READABLE_TYPES: readonly SyncEntityType[] = Object.keys(
  KNOWN_TYPES,
) as SyncEntityType[]

/**
 * What the server says it withheld, validated at the boundary.
 *
 * Not narrowed to `SyncEntityType`: the whole point of the field is to name types this bundle does
 * *not* know, so filtering it against `KNOWN_TYPES` would empty it exactly when it matters. It is
 * only ever counted and reported, never routed to a table.
 */
function omittedTypesOf(page: PullPage): string[] {
  const raw = page.omittedTypes
  if (!Array.isArray(raw)) return []
  return raw.filter((type): type is string => typeof type === 'string')
}

/**
 * Thrown when the server sent something this bundle is too old to read.
 *
 * Distinct from every other sync failure because the remedy is the user's, not the network's, and
 * because it must never be confused with a dead letter: the row is safe on the server and will
 * mirror itself once the service worker swaps in a newer bundle.
 */
export class StaleBundleError extends Error {
  constructor() {
    super(
      'This version of the app is too old to read some changes from the server. ' +
        'Reload to update — nothing has been lost, and those changes will arrive once it does.',
    )
    this.name = 'StaleBundleError'
  }
}

/**
 * What the server said this change is.
 *
 * Three outcomes, and the difference between the last two is the difference between a bug report
 * and data loss:
 *
 *  - `known` — a type this bundle routes to a table.
 *  - `unsupported` — the server **declared** a type, and this bundle does not have it. That is a
 *    stale client, which is transient: the next bundle understands it. It must not be dead-lettered
 *    and the cursor must not step past it, or a row the server holds is lost to this device
 *    permanently. This is the case the previous version of this comment claimed "could not be
 *    protected by anything written here" — true of the shape fallback below, false of the cursor.
 *  - `unclassified` — no usable type declared **and** no shape rule matched. Only an old server
 *    omits the tag, so this is the genuine end of the road: dead-letter it.
 *
 * A declared type that is not even a string takes the `unclassified` path, not `unsupported`. It is
 * a malformed response rather than a newer protocol, so no reload can resolve it — and `unsupported`
 * stalls the feed until one does, which would wedge sync permanently on a server bug while telling
 * the user to do the one thing that cannot help.
 *
 * DELETE THE FALLBACK, and `classifyChange` with it, in the release that drops the `place` varchar
 * (V17). Not before: a server that has not updated is what it protects.
 */
type TypeResolution =
  | { kind: 'known'; type: SyncEntityType }
  | { kind: 'unsupported' }
  | { kind: 'unclassified' }

function resolveType(payload: Record<string, unknown>): TypeResolution {
  const declared = payload.entityType
  if (isKnownType(declared)) return { kind: 'known', type: declared }
  if (typeof declared === 'string') return { kind: 'unsupported' }
  if (declared !== undefined) return { kind: 'unclassified' }
  const inferred = classifyChange(payload)
  return inferred ? { kind: 'known', type: inferred } : { kind: 'unclassified' }
}

function toRow(payload: Record<string, unknown>): MirroredRow {
  // `entityType` is envelope, not content. `data` is replayed verbatim on push and the draft
  // schemas are `.strict()`, so a protocol key left in here fails validation on the way back out.
  const data = Object.fromEntries(Object.entries(payload).filter(([key]) => key !== 'entityType'))
  return {
    id: String(payload.id),
    version: Number(payload.version ?? 0),
    updatedAt: typeof payload.updatedAt === 'string' ? payload.updatedAt : '',
    deletedAt: null,
    clientUpdatedAt: typeof payload.clientUpdatedAt === 'string' ? payload.clientUpdatedAt : null,
    data,
  }
}

export type ApplyOutcome =
  | 'applied'
  | 'skipped-stale'
  | 'skipped-pending'
  | 'unclassified'
  | 'unsupported'

export async function applyChange(db: RepriseDb, payload: unknown): Promise<ApplyOutcome> {
  if (typeof payload !== 'object' || payload === null) return 'unclassified'
  const document = payload as Record<string, unknown>

  const resolution = resolveType(document)
  if (resolution.kind !== 'known') return resolution.kind
  const entityType = resolution.type

  const table = db.tableFor(entityType)
  const incoming = toRow(document)

  return db.transaction('rw', table, db.outbox, async () => {
    // TRAP 3: never overwrite unsent local work. The push that will surface the disagreement has
    // not run yet; overwriting here destroys the edit and then reports success.
    if (entityType !== 'EXERCISE') {
      const pending = await pendingFor(db, entityType, incoming.id)
      if (pending) return 'skipped-pending'
    }

    // TRAP 2: the five-second lag re-delivers rows, and a dropped connection duplicates them
    // again. Idempotent on (id, version).
    const existing = await table.get(incoming.id)
    if (existing && existing.version >= incoming.version) return 'skipped-stale'

    await table.put(incoming)
    return 'applied'
  })
}

async function readCursor(db: RepriseDb): Promise<string | null> {
  return (await db.meta.get(SYNC_META_KEY))?.cursor ?? null
}

/**
 * Advance the feed position, preserving every field this function does not own.
 *
 * The record is read first and spread. A whole-record `put` listing only the three fields the
 * cursor cares about erased `clientId` on every successful pull — it is optional on `SyncMeta`, so
 * nothing type-errored — and the next push minted a fresh device id, which is exactly what the
 * server's replay detection needs to stay stable.
 */
async function writeCursor(
  db: RepriseDb,
  cursor: string,
  serverTime: string,
  now: string,
): Promise<void> {
  await db.transaction('rw', db.meta, async () => {
    const existing = await db.meta.get(SYNC_META_KEY)
    await db.meta.put({
      ...existing,
      key: SYNC_META_KEY,
      cursor,
      // Written with the cursor, in the same transaction, because they are one fact: this position
      // is only meaningful as "how far the feed was read *while filtering to these types*". Stored
      // apart, a run that dies mid-walk would leave a cursor advanced under a set the meta row does
      // not describe, and the repair below would either fire forever or never.
      syncedTypes: [...READABLE_TYPES],
      lastPulledAt: now,
      serverTimeOffsetMs: Date.parse(serverTime) - Date.parse(now),
    })
  })
}

/**
 * Whether this bundle can now read a type the stored cursor was never advanced under.
 *
 * The one case an incremental pull cannot recover from. `?types=` makes the server withhold rows,
 * but `nextCursor` is computed from the rows a page actually served — so those withheld rows end up
 * behind this device's own watermark, and no incremental pull revisits a position it has passed.
 * One `full` walk is the only way back, and it is owed exactly once: `writeCursor` records the new
 * set on the first page, so the next run sees no growth.
 *
 * A device with no recorded set is not owed one. Its cursor advanced before the negotiation
 * existed, with nothing filtered out and therefore nothing skipped — reading "never recorded" as
 * growth would put every existing install through a full walk on the deploy that ships this.
 */
async function readableTypesGrew(db: RepriseDb): Promise<boolean> {
  const recorded = (await db.meta.get(SYNC_META_KEY))?.syncedTypes
  if (recorded === undefined) return false
  return READABLE_TYPES.some((type) => !recorded.includes(type))
}

/**
 * A change that named no type this bundle knows and matched no known shape either.
 *
 * Recorded rather than discarded. The feed now tags every change with `entityType` (a sibling of
 * the payload's own fields, not a wrapper around them), so this fires only for an entity type
 * this bundle predates, or — for a bundle that itself predates the tag — a payload shape the
 * fallback in `declaredType`/`classifyChange` cannot recognise; today those discriminators are
 * unambiguous, but if a DTO ever gains a field that makes one ambiguous, discarding here would
 * silently stop the client mirroring an entire entity type while the suite stayed green.
 */
async function deadLetterUnclassified(db: RepriseDb, payload: unknown, now: string): Promise<void> {
  const id =
    typeof payload === 'object' && payload !== null && 'id' in payload
      ? String(payload.id)
      : 'unknown'

  await db.deadLetters.add({
    entityType: 'UNKNOWN',
    entityId: id,
    reason: 'MALFORMED',
    detail: 'A pulled change matched no known entity shape and was not mirrored.',
    raisedAt: now,
  })
}

/**
 * Walk the feed to its end.
 *
 * `tombstoneHorizon` is deliberately never consulted here. It is a reading of the table and not a
 * purge boundary (`docs/reprise-api-endpoints.md:2440`), and the number that decision needs will be
 * defined when retention lands.
 */
export async function pull(
  db: RepriseDb,
  api: ApiClient,
  now: string,
  options: { full?: boolean } = {},
): Promise<{
  pages: number
  applied: number
  unclassified: number
  omittedTypes: string[]
}> {
  // Forced, not requested: a bundle that has learned a type since the last walk is looking at a
  // cursor that stepped over that type's rows, and only a walk from the start reaches them.
  let full = (options.full ?? false) || (await readableTypesGrew(db))
  let cursor = full ? null : await readCursor(db)
  let pages = 0
  let applied = 0
  let unclassified = 0
  const omitted = new Set<string>()

  for (;;) {
    const params = new URLSearchParams({
      limit: String(PAGE_LIMIT),
      // Every page, not only the first. A pull is stateless on the server, so a page that omitted
      // the filter would serve the types this bundle just said it cannot read.
      types: READABLE_TYPES.join(','),
    })
    if (full) params.set('full', 'true')
    else if (cursor) params.set('cursor', cursor)

    const page = await api.request<PullPage>(`/sync/pull?${params.toString()}`)
    pages += 1
    for (const type of omittedTypesOf(page)) omitted.add(type)

    // Counted per page, not per run: the throw below happens before this page's cursor is written,
    // so a stalled page is retried whole rather than resumed.
    let unsupported = 0

    for (const change of page.changes) {
      const outcome = await applyChange(db, change)
      if (outcome === 'applied') applied += 1
      if (outcome === 'unsupported') unsupported += 1
      if (outcome === 'unclassified') {
        unclassified += 1
        await deadLetterUnclassified(db, change, now)
      }
    }

    for (const deletion of page.deletions) {
      // TRAP 3 again, on the path the other four do not cover. A tombstone must not remove a row
      // whose edit is still queued: the mirror row is the only visible trace of that edit, and
      // the push will raise a DELETED conflict for the user to resolve. Deleting it here makes
      // their work vanish from the screen before they are ever asked about it.
      //
      // EXERCISE is excluded because it is pull-only — the outbox never holds one, and
      // `pendingFor` takes a pushable type.
      // The same staleness, on the half of the page the loop above does not cover. `tableFor`
      // throws for a type it does not know, so an unrecognised tombstone used to kill the run with
      // "Unknown sync entity type" — a crash rather than a diagnosis, and one that left whether the
      // cursor advanced to whichever statement happened to run first.
      if (!isKnownType(deletion.entityType)) {
        // A *string* we do not know is a newer protocol: stall, and the next bundle applies it.
        // Anything else is malformed, and no reload fixes that — record it and move on, for the
        // same reason `resolveType` splits the two. Skipping it silently would leave a row on
        // screen that the server has deleted.
        if (typeof deletion.entityType === 'string') {
          unsupported += 1
        } else {
          unclassified += 1
          await deadLetterUnclassified(db, { id: deletion.entityId }, now)
        }
        continue
      }

      if (deletion.entityType !== 'EXERCISE') {
        const pending = await pendingFor(db, deletion.entityType, deletion.entityId)
        if (pending) continue
      }

      await db.tableFor(deletion.entityType).delete(deletion.entityId)
    }

    // Before `writeCursor`, deliberately. Everything this bundle *could* read from the page has
    // been applied and is idempotent on (id, version), so the retry costs a re-apply and nothing
    // else — while advancing the cursor here would step the feed past rows the server still holds
    // and this bundle will understand after one reload.
    if (unsupported > 0) throw new StaleBundleError()

    await writeCursor(db, page.nextCursor, page.serverTime, now)
    cursor = page.nextCursor

    // TRAP 4: full=true ignores cursor on EVERY page. Page one has already replaced local state
    // wholesale, so from page two the walk continues incrementally — re-sending full=true would
    // restart it forever.
    full = false

    // TRAP 1: hasMore is the only end-of-feed signal. nextCursor is never null, so it cannot be
    // used to detect the end, and serverTime would step over transactions still in flight.
    if (!page.hasMore) {
      await db.meta.update(SYNC_META_KEY, { lastCompletedPullAt: now })
      break
    }
  }

  return { pages, applied, unclassified, omittedTypes: [...omitted] }
}

/** docs/reprise-api-endpoints.md:2258 — a push carries at most 500 mutations. */
export const PUSH_BATCH_LIMIT = 500

type PushResponse = {
  applied: string[]
  conflicts: PushConflict[]
  serverTime: string
}

export async function push(
  db: RepriseDb,
  api: ApiClient,
  now: string,
): Promise<{ applied: number; conflicts: number }> {
  // `now` doubles as this push's in-flight token. `runSync` is a mutex, so only one push is ever
  // on the wire and a token cannot collide with another push's; the only thing it has to tell
  // apart is "the record I sent" from "a record a user write put here since".
  const batch = await takeBatch(db, PUSH_BATCH_LIMIT, now)
  // An empty `mutations` array is itself a 400, so an empty queue must not produce a request.
  if (batch.length === 0) return { applied: 0, conflicts: 0 }

  const response = await api.request<PushResponse>('/sync/push', {
    method: 'POST',
    body: JSON.stringify({
      clientId: await clientId(db),
      mutations: batch.map((mutation) => ({
        entityType: mutation.entityType,
        operation: mutation.operation,
        entityId: mutation.entityId,
        baseVersion: mutation.baseVersion,
        clientUpdatedAt: mutation.clientUpdatedAt,
        ...(mutation.operation === 'UPSERT' ? { payload: mutation.payload } : {}),
      })),
    }),
  })

  // One transaction, not N. Deleting these one await at a time leaves an interrupted push with an
  // arbitrary subset still queued, and every one of those resends a stale baseVersion and earns a
  // VERSION_MISMATCH — asking the user to resolve their own edit against their own already-applied
  // edit. Committing once shrinks that window to a single write and makes the interrupted state
  // defined rather than arbitrary.
  //
  // It does not eliminate the window: the gap between the server applying a mutation and this
  // client recording that it did is inherent to at-least-once delivery. What narrows it is on the
  // other side of the retry: `takeBatch` remembers every stamp a row has sent, and `applyConflict`
  // recognises a mismatch against this row's own earlier push instead of asking the user — for a
  // create today, not yet for an update (`ownEarlierPush` in conflicts.ts says why).
  //
  // Each row is re-read and deleted only while it still carries this push's token. The queue holds
  // at most one mutation per entity, so a save made during the round trip MERGES into the row that
  // was sent; deleting by key alone would delete that newer edit unsent, and the next pull would
  // then overwrite the mirror with the server's copy and erase it from the screen too. Anything
  // whose token no longer matches is a newer edit and belongs to the next push.
  const appliedIds = new Set(response.applied)
  await db.transaction('rw', db.outbox, async () => {
    for (const mutation of batch) {
      if (!appliedIds.has(mutation.entityId)) continue

      const key: [typeof mutation.entityType, string] = [mutation.entityType, mutation.entityId]
      const queued = await db.outbox.get(key)
      if (queued?.inFlightSince === mutation.inFlightSince) await db.outbox.delete(key)
    }
  })

  for (const conflict of response.conflicts) {
    const mutation = batch.find(
      (m) => m.entityId === conflict.entityId && m.entityType === conflict.entityType,
    )
    // `now` twice, and they are not the same argument: the first stamps the record, the second is
    // this push's in-flight token — the same value `takeBatch` was given above, because `runSync`
    // mints one `now` per run and that is what makes the token identify the push.
    if (mutation) await applyConflict(db, conflict, mutation, now, now)
  }

  return { applied: appliedIds.size, conflicts: response.conflicts.length }
}

/**
 * Patch the sync meta row, spreading the existing record first.
 *
 * Spread first for the reason `writeCursor` gives: a whole-record `put` that re-lists only the
 * fields it knows about erases any field added to `SyncMeta` later, silently, because they are all
 * optional. The defaults cover a first write on a device that has never synced.
 */
async function patchMeta(db: RepriseDb, patch: Partial<SyncMeta>): Promise<void> {
  await db.transaction('rw', db.meta, async () => {
    const existing = await db.meta.get(SYNC_META_KEY)
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: null,
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
      ...existing,
      ...patch,
    })
  })
}

/** A stable per-device id, minted once. The push envelope requires one. */
async function clientId(db: RepriseDb): Promise<string> {
  // One transaction around read-mint-write so two pushes cannot both mint. `patchMeta` opens the
  // same 'rw' scope on `db.meta`; Dexie joins it to this parent rather than starting a second, so
  // the spread-first write it does stays inside this atomic block.
  return db.transaction('rw', db.meta, async () => {
    const existing = await db.meta.get(SYNC_META_KEY)
    if (existing?.clientId) return existing.clientId

    const minted = crypto.randomUUID()
    await patchMeta(db, { clientId: minted })
    return minted
  })
}

/**
 * Record why the last sync attempt failed, so a later screen can show it.
 *
 * A failed *push* is already visible — the outbox count stays non-zero on screen for as long as
 * pushes keep failing. A failed *pull* with an empty outbox is not: the user is shown stale data
 * with nothing to indicate it. This closes that gap.
 */
export async function recordSyncFailure(db: RepriseDb, reason: string, now: string): Promise<void> {
  await patchMeta(db, { lastSyncFailedAt: now, lastSyncError: reason })
}

/**
 * Clear a recorded failure. The failure is recorded, not retained: the next successful run wipes
 * it, because a stale error beside a fresh `lastPulledAt` would mislead about freshness in exactly
 * the way `recordSyncFailure` exists to prevent.
 */
export async function clearSyncFailure(db: RepriseDb): Promise<void> {
  await patchMeta(db, { lastSyncFailedAt: null, lastSyncError: null })
}

/** The user-facing reason for a failed sync. Shared by the poll loop and the post-write pull so
 *  the fallback wording lives in one place rather than being restated at each handler. */
export function syncFailureReason(cause: unknown): string {
  return cause instanceof Error ? cause.message : 'The last sync did not complete.'
}

/**
 * What one completed sync run did.
 *
 * `omittedTypes` is the server's own account of what it withheld from this bundle. It is reported
 * rather than acted on here: the remedy is a service-worker update check, which lives in
 * `features/sync`, and `pullAfterWrite`'s javadoc records why this layer does not reach up for it.
 */
export type SyncOutcome = { pushed: number; pulled: number; omittedTypes: string[] }

/**
 * The mutex. Not a nicety: two concurrent runs push the same outbox rows twice and race each other
 * writing the cursor, which can rewind the feed position and re-deliver a page indefinitely.
 */
let running = false
/**
 * The promise of the run that currently holds the mutex, or null when idle. `runSync` still hands
 * a concurrent caller `null` (its documented "already running" signal, which `SignOutControl`
 * depends on); `pullAfterWrite` reads this instead so it can wait the in-flight run out rather
 * than treat the `null` as "the pull happened".
 */
let activeRun: Promise<SyncOutcome> | null = null

/**
 * The run currently holding the mutex, or null when idle.
 *
 * Exposed for one caller: `reloadOnWorkerTakeover`, which must not unload the document while a
 * push is between its `POST /sync/push` and the transaction that clears the sent rows from the
 * outbox. `push`'s own comment describes what that costs — the mutations are resent with a stale
 * `baseVersion` and the user is asked to resolve their own edit against their own already-applied
 * edit. Nothing used to reload on its own, so only closing the tab could reach that window; a
 * reload on worker takeover would put every deploy in it.
 */
export function inFlightSync(): Promise<SyncOutcome> | null {
  return activeRun
}

export function runSync(
  db: RepriseDb,
  api: ApiClient,
  options: { full?: boolean } = {},
): Promise<SyncOutcome | null> {
  if (running) return Promise.resolve(null)
  running = true
  activeRun = (async () => {
    try {
      const now = new Date().toISOString()
      const pushed = await push(db, api, now)
      // `full` reaches `pull` and nothing else: the push is unconditional either way, so queued
      // work leaves the device before the feed is re-read over it. `applyChange` returns
      // `skipped-pending` for a row the outbox still holds, so a full re-read cannot overwrite an
      // edit that has not been sent yet.
      const pulled = await pull(db, api, now, options)
      // Recorded, not retained: a run that reaches here is fresh, so any prior failure is cleared.
      await clearSyncFailure(db)
      return { pushed: pushed.applied, pulled: pulled.applied, omittedTypes: pulled.omittedTypes }
    } finally {
      running = false
      activeRun = null
    }
  })()
  return activeRun
}

/** How many times `pullAfterWrite` re-tries once the mutex frees before it gives up and lets the
 *  caller navigate anyway. Polls are 60s apart, so a second collision is not realistically reachable. */
const PULL_AFTER_WRITE_ATTEMPTS = 3

/**
 * Pull the mirror right after an exercise create/edit/delete, which goes straight to REST and
 * bypasses the outbox (§4.1–4.3). The caller is about to navigate to a list that reads the mirror
 * through `useLiveQuery`; without a pull the row it just wrote (or the tombstone) is invisible
 * there until the 60-second poll, and a user who does not see their change presses save again.
 *
 * Two outcomes of `runSync` were mishandled at the call sites before this existed:
 *  - a rejection was attributed to the *write* and left the user on the form — where pressing Save
 *    again mints a fresh UUIDv7 and creates a duplicate row. It is caught here instead, recorded
 *    the way the poll loop records a failed pull (so the settings screen shows it), and swallowed:
 *    the write already succeeded, so this is never the write's failure.
 *  - a `null` return (the poll already holds the mutex) was treated as "pull done". Here we wait
 *    the in-flight run out and take our own turn — that run may have started before this write
 *    reached the server, so its pull is not guaranteed to carry the new row.
 *
 * Never rejects. Bounded, so a sync that keeps losing the race cannot block navigation forever.
 *
 * Deliberately does *not* ask for a bundle update the way `useSyncLoop` does on a
 * `StaleBundleError`. That nudge lives in `features/sync`, and this is the `db` layer — importing
 * upward to save at most one poll interval would invert the dependency for sixty seconds of
 * latency. The failure is still recorded here, and the poll that follows does the asking.
 */
export async function pullAfterWrite(db: RepriseDb, api: ApiClient): Promise<void> {
  try {
    for (let attempt = 0; attempt < PULL_AFTER_WRITE_ATTEMPTS; attempt += 1) {
      if ((await runSync(db, api)) !== null) return
      // The poll holds the mutex. Wait its run out, then loop and take our own turn.
      await activeRun
    }
  } catch (cause) {
    await recordSyncFailure(db, syncFailureReason(cause), new Date().toISOString()).catch(
      (writeError: unknown) => {
        console.error('A post-write pull failed, and recording that failure also failed:', writeError)
      },
    )
  }
}
