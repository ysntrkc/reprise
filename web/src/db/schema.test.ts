import Dexie from 'dexie'
import { beforeEach, describe, expect, it } from 'vitest'
import { RepriseDb, SYNC_META_KEY, type SyncEntityType } from './schema'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

describe('RepriseDb', () => {
  it('should_storeARoutineWithItsExercisesEmbedded_when_written', async () => {
    // given: the aggregate is the unit — children live inside the row, not in a second table
    await db.routines.put({
      id: 'r1',
      version: 3,
      updatedAt: '2026-08-26T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: '2026-08-26T09:59:00Z',
      data: { name: 'Push Day', exercises: [{ id: 'e1', exerciseId: 'x1', orderIndex: 0 }] },
    })

    // when
    const stored = await db.routines.get('r1')

    // then
    expect(stored?.data.exercises).toHaveLength(1)
  })

  it('should_holdOneOutboxRowPerEntity_when_theSameEntityIsQueuedTwice', async () => {
    // given: the compound key is the invariant. A second put for the same entity replaces the
    // first rather than queueing beside it — enforced here so the merge logic cannot forget it.
    const base = {
      entityType: 'ROUTINE' as const,
      entityId: 'r1',
      operation: 'UPSERT' as const,
      baseVersion: 1,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      queuedAt: '2026-08-26T10:00:00Z',
      payload: { name: 'first' },
    }

    // when
    await db.outbox.put(base)
    await db.outbox.put({ ...base, payload: { name: 'second' } })

    // then
    const all = await db.outbox.toArray()
    expect(all).toHaveLength(1)
    expect(all[0]?.payload).toEqual({ name: 'second' })
  })

  it('should_separateOutboxRowsOfDifferentTypes_when_theIdsCollide', async () => {
    // given: an id is unique per type, not globally — the key must be the pair
    const shared = {
      entityId: 'same',
      operation: 'UPSERT' as const,
      baseVersion: null,
      clientUpdatedAt: 'x',
      queuedAt: 'x',
    }

    // when
    await db.outbox.put({ ...shared, entityType: 'ROUTINE' })
    await db.outbox.put({ ...shared, entityType: 'WORKOUT_SESSION' })

    // then
    expect(await db.outbox.count()).toBe(2)
  })

  it('should_removeOnlyTheAddressedRow_when_deletingByCompoundKey', async () => {
    // given: two queued mutations differing only in entity type — the pair a compound key exists
    // to keep apart
    const base = {
      operation: 'UPSERT' as const,
      baseVersion: null,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      queuedAt: '2026-08-26T10:00:00Z',
    }
    await db.outbox.put({ ...base, entityType: 'ROUTINE', entityId: 'e1' })
    await db.outbox.put({ ...base, entityType: 'WORKOUT_SESSION', entityId: 'e1' })

    // when: addressed by the tuple. This is the call Tasks 6, 7 and 9 make, and it did not
    // compile until the table stopped being typed with a `never` key.
    await db.outbox.delete(['ROUTINE', 'e1'])

    // then
    const remaining = await db.outbox.toArray()
    expect(remaining).toHaveLength(1)
    expect(remaining[0]?.entityType).toBe('WORKOUT_SESSION')
    expect(await db.outbox.get(['ROUTINE', 'e1'])).toBeUndefined()
  })

  it('should_startWithNoCursor_when_theDatabaseIsNew', async () => {
    // given / when
    const meta = await db.meta.get(SYNC_META_KEY)

    // then: absence, not a fabricated cursor — a made-up one would skip the feed's history
    expect(meta).toBeUndefined()
  })

  it('should_resolveEachSyncEntityTypeToItsOwnMirrorTable_when_addressedByWireName', () => {
    // given / when / then: the wire name is the only address a caller has for a mirror table,
    // so every SyncEntityType must route to the table that actually holds it
    expect(db.tableFor('ROUTINE')).toBe(db.routines)
    expect(db.tableFor('WORKOUT_SESSION')).toBe(db.workoutSessions)
    expect(db.tableFor('EXERCISE')).toBe(db.exercises)
    expect(db.tableFor('PLACE')).toBe(db.places)
  })

  it('should_routeBothSymptomTypesToDistinctStores_when_addressedByWireName', () => {
    // Given / When
    const entries = db.tableFor('SYMPTOM_ENTRY')
    const issues = db.tableFor('SYMPTOM_ISSUE')

    // Then
    expect(entries).toBe(db.symptomEntries)
    expect(issues).toBe(db.symptomIssues)
    expect(entries).not.toBe(issues)
  })

  it('should_keepExistingRowsAndGainThePlacesStore_when_aVersion1DatabaseIsUpgraded', async () => {
    // given: a database as a user who installed before places already has it — version 1, with a
    // row in it. This is the claim the `version(2)` comment makes ("Dexie applies stores
    // additively ... no data migration is needed"), and a claim about a migration is worth
    // exactly as much as the upgrade that was actually run.
    const name = `test-upgrade-${crypto.randomUUID()}`
    const v1 = new Dexie(name)
    v1.version(1).stores({
      routines: 'id, updatedAt, deletedAt',
      workoutSessions: 'id, updatedAt, deletedAt',
      exercises: 'id, updatedAt, deletedAt',
      outbox: '[entityType+entityId], queuedAt',
      conflicts: '[entityType+entityId], raisedAt',
      deadLetters: '++id, raisedAt',
      meta: 'key',
      session: 'key',
    })
    await v1.open()
    await v1.table('routines').put({
      id: 'r1',
      version: 1,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Push Day' },
    })
    v1.close()

    // when: the same database is reopened by the current schema
    const upgraded = new RepriseDb(name)
    await upgraded.open()

    // then: the upgrade ran, the pre-existing row survived it, and the new store is usable.
    // Without the version(2) block `places` is undefined and every other assertion in this file
    // still passes — `tableFor('PLACE')` would compare undefined to undefined.
    expect(upgraded.verno).toBe(3)
    expect(await upgraded.routines.count()).toBe(1)
    await upgraded.places.put({
      id: 'p1',
      version: 0,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Iron Vault' },
    })
    expect((await upgraded.places.get('p1'))?.data).toMatchObject({ name: 'Iron Vault' })
    upgraded.close()
  })

  it('should_preserveVersion2Rows_when_theSymptomStoresAreAdded', async () => {
    // Given: a real version-2 database, before either symptom store existed.
    const name = `symptom-upgrade-${crypto.randomUUID()}`
    const previous = new Dexie(name)
    previous.version(2).stores({
      routines: 'id, updatedAt, deletedAt',
      workoutSessions: 'id, updatedAt, deletedAt',
      exercises: 'id, updatedAt, deletedAt',
      places: 'id, updatedAt, deletedAt',
      outbox: '[entityType+entityId], queuedAt',
      conflicts: '[entityType+entityId], raisedAt',
      deadLetters: '++id, raisedAt',
      meta: 'key',
      session: 'key',
    })
    await previous.open()
    await previous.table('places').put({ id: 'p1', data: { name: 'Home' } })
    previous.close()

    // When
    const upgraded = new RepriseDb(name)
    await upgraded.open()

    // Then
    expect(upgraded.verno).toBe(3)
    expect((await upgraded.places.get('p1'))?.data.name).toBe('Home')
    await upgraded.symptomEntries.put({
      id: 'e1',
      version: 0,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { occurredOn: '2026-09-23' },
    })
    expect(await upgraded.symptomEntries.count()).toBe(1)
    upgraded.close()
  })

  it('should_throwRatherThanReturnUndefined_when_tableForMeetsAnUnknownType', () => {
    // given: what untrusted wire data looks like once it has been cast into the union without
    // being validated first — the only way this branch is reachable
    const fromTheWire = 'MEASUREMENT' as SyncEntityType

    // when / then: fail loudly at the boundary rather than hand back an undefined that would
    // fail somewhere far from its cause
    expect(() => db.tableFor(fromTheWire)).toThrow(/Unknown sync entity type: MEASUREMENT/)
  })
})
