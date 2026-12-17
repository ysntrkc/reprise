import Dexie, { type EntityTable, type Table } from 'dexie'

export type PushableEntityType =
  | 'WORKOUT_SESSION'
  | 'ROUTINE'
  | 'PLACE'
  | 'SYMPTOM_ENTRY'
  | 'SYMPTOM_ISSUE'
export type SyncEntityType = PushableEntityType | 'EXERCISE'
export type SyncOperation = 'UPSERT' | 'DELETE'

export type ConflictReason =
  | 'VERSION_MISMATCH'
  | 'DELETED'
  | 'NOT_FOUND'
  | 'FORBIDDEN'
  | 'MALFORMED'
  | 'APPLY_FAILED'
  | 'UNRESOLVED_REFERENCE'
  | 'REOPEN_WINDOW_CLOSED'

/**
 * One mirrored aggregate. `data` is the detail body that type's own `GET /{id}` returns, stored
 * whole: the push protocol's unit is the aggregate, so normalising the children out would only mean
 * reassembling this exact shape on every push.
 */
export type MirroredRow = {
  id: string
  version: number
  updatedAt: string
  deletedAt: string | null
  /**
   * The client's own mutation time. Only `routines`, `workout_sessions`, `places`,
   * `symptom_entries`, and `symptom_issues` carry one server-side, so rows in `exercises` always
   * hold null here — `exercises` is pull-only and the client never mutates it. Kept on the shared
   * row shape so all six mirrors stay one type.
   */
  clientUpdatedAt: string | null
  data: Record<string, unknown> & { exercises?: unknown[] }
}

export type OutboxMutation = {
  entityType: PushableEntityType
  entityId: string
  operation: SyncOperation
  /** What the client last saw the server at. `null` asserts the row is new. */
  baseVersion: number | null
  clientUpdatedAt: string
  payload?: unknown
  queuedAt: string
  /**
   * Set by `takeBatch` to the token of the push carrying this record, and cleared by any write
   * that replaces it. `push` deletes an acknowledged row only while the token still matches, so an
   * edit made during the network round trip is never mistaken for the edit that was sent.
   *
   * Optional so existing fixtures keep compiling, and deliberately not an index — no `version()`
   * bump and no migration.
   */
  inFlightSince?: string | null
  /**
   * Every `clientUpdatedAt` a push has carried for this record, oldest first, written only by
   * `takeBatch`. A push can be applied and its answer lost; the retry then meets a server copy
   * that is this device's own earlier write. `applyConflict` recognises it by `sentMutationIds`;
   * these stamps are the fallback only for attempts sent before mutation ids existed. Kept across
   * merges, gone with the row once a push is acknowledged.
   *
   * Optional and unindexed, for the same reason as `inFlightSince`: no `version()` bump, no
   * migration.
   */
  sentStamps?: string[]
  /** UUIDv7 of this payload; absent on legacy rows. Unindexed, so no Dexie schema bump. */
  mutationId?: string
  /** Ids sent against this base, retained across merges and cleared on rebase. */
  sentMutationIds?: string[]
  waitingOn?: 'UNRESOLVED_REFERENCE'
  waitingSince?: string
}

export type ConflictRecord = {
  entityType: PushableEntityType
  entityId: string
  reason: ConflictReason
  /**
   * The operation that was refused. `ask-user` covers both, and the two need opposite resolutions:
   * keeping your own copy of an edit re-queues an UPSERT, while keeping your own copy of a delete
   * re-queues a DELETE. Without this the resolution would resurrect a row the user destroyed.
   */
  operation: SyncOperation
  /**
   * The version the server holds, which the user's resolution re-fetches at. Nullable because 0
   * is a real version (`docs/reprise-database-schema.md:43`) and so cannot double as "unknown".
   * Every ask-user reason is contracted to carry one, so null here means the server sent a
   * malformed refusal — worth showing as unknown rather than papering over with a live value.
   */
  serverVersion: number | null
  serverPayload: unknown
  localPayload: unknown
  raisedAt: string
}

export type DeadLetter = {
  id?: number
  /**
   * `'UNKNOWN'` is for a pulled change whose shape matched no known type. The feed drops
   * `entityType` from `changes`, so the client infers it — and when the inference fails there is
   * genuinely no type to record. Naming that honestly beats picking one at random, and it makes
   * any exhaustive handling of this field fail to compile rather than fail silently.
   */
  entityType: PushableEntityType | 'UNKNOWN'
  entityId: string
  reason: ConflictReason
  detail: string
  raisedAt: string
}

export type SyncMeta = {
  key: string
  cursor: string | null
  lastPulledAt: string | null
  /** A whole pull reached the end; lastPulledAt also advances on partial walks. */
  lastCompletedPullAt?: string | null
  /** `serverTime - Date.now()`, used to display dates honestly. Never to rewrite a sent stamp. */
  serverTimeOffsetMs: number
  /** Minted once per device; the push envelope requires one. */
  clientId?: string
  /**
   * When the last sync attempt failed, and why.
   *
   * Optional, and neither is indexed, so no `version()` bump and no migration — the same reasoning
   * recorded on `OutboxMutation.inFlightSince`. Cleared by the next successful run: a stale error
   * beside a fresh `lastPulledAt` would mislead about freshness in exactly the way this exists to
   * prevent.
   */
  lastSyncFailedAt?: string | null
  lastSyncError?: string | null
  /**
   * The entity types the stored `cursor` was advanced under.
   *
   * The feed filters by what the client says it can read, and `nextCursor` is computed from the
   * rows a page actually served — so a filtered page moves this device's watermark *past* the rows
   * it withheld, and no incremental pull revisits a position it has passed. When this bundle knows
   * a type this list does not, those rows are unreachable until the feed is walked from the start,
   * and `pull` forces exactly one `full` walk to fetch them.
   *
   * Absent means the cursor predates the negotiation entirely: it advanced with nothing filtered
   * out, so nothing was skipped and no repair is owed. Optional and unindexed, so no `version()`
   * bump and no migration — the same reasoning recorded on `lastSyncFailedAt`.
   */
  syncedTypes?: string[]
  /**
   * The last user to hold a session on this device.
   *
   * Kept out of the session row on purpose. `TokenStore.clear()` deletes that row whole when a
   * refresh is rejected — the only path in this app that ends a session — and the identity check on
   * the next sign-in has to outlive it. Otherwise the wipe that protects one user from another
   * fires on the same user coming back, and takes their unsent work with it.
   *
   * `signOut` clears `meta`, so this is destroyed exactly when the data it guards is.
   */
  lastUserId?: string
}

export type SessionRecord = {
  key: string
  user: Record<string, unknown>
  accessToken: string
  refreshToken: string
}

export const SYNC_META_KEY = 'sync'
export const SESSION_KEY = 'session'

export class RepriseDb extends Dexie {
  routines!: EntityTable<MirroredRow, 'id'>
  workoutSessions!: EntityTable<MirroredRow, 'id'>
  exercises!: EntityTable<MirroredRow, 'id'>
  places!: EntityTable<MirroredRow, 'id'>
  symptomEntries!: EntityTable<MirroredRow, 'id'>
  symptomIssues!: EntityTable<MirroredRow, 'id'>
  outbox!: Table<OutboxMutation, [PushableEntityType, string]>
  conflicts!: Table<ConflictRecord, [PushableEntityType, string]>
  deadLetters!: EntityTable<DeadLetter, 'id'>
  meta!: EntityTable<SyncMeta, 'key'>
  session!: EntityTable<SessionRecord, 'key'>

  constructor(name = 'reprise') {
    super(name)
    this.version(1).stores({
      routines: 'id, updatedAt, deletedAt',
      workoutSessions: 'id, updatedAt, deletedAt',
      exercises: 'id, updatedAt, deletedAt',
      // Compound primary key: at most one pending mutation per entity, by construction.
      outbox: '[entityType+entityId], queuedAt',
      conflicts: '[entityType+entityId], raisedAt',
      deadLetters: '++id, raisedAt',
      meta: 'key',
      session: 'key',
    })
    // A new store needs its own version. Dexie applies stores additively, so existing rows in
    // routines/workoutSessions/exercises are untouched and no data migration is needed.
    this.version(2).stores({
      places: 'id, updatedAt, deletedAt',
    })
    this.version(3).stores({
      symptomEntries: 'id, updatedAt, deletedAt, data.occurredOn, data.issueId',
      symptomIssues: 'id, updatedAt, deletedAt',
    })
  }

  /** The mirror table for a synced type, addressed by the wire name of that type. */
  tableFor(entityType: SyncEntityType): EntityTable<MirroredRow, 'id'> {
    switch (entityType) {
      case 'ROUTINE':
        return this.routines
      case 'WORKOUT_SESSION':
        return this.workoutSessions
      case 'EXERCISE':
        return this.exercises
      case 'PLACE':
        return this.places
      case 'SYMPTOM_ENTRY':
        return this.symptomEntries
      case 'SYMPTOM_ISSUE':
        return this.symptomIssues
      default: {
        // Unreachable while the argument is genuinely a SyncEntityType. It stops being
        // unreachable the moment a caller casts an unvalidated wire string into that union,
        // and returning undefined-typed-as-a-table would surface far from the cause.
        const unknownType: never = entityType
        throw new Error(`Unknown sync entity type: ${String(unknownType)}`)
      }
    }
  }
}

export const db = new RepriseDb()
