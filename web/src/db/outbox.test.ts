import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeEach, describe, expect, it } from 'vitest'
import { RepriseDb, type OutboxMutation } from './schema'
import { enqueue, mergeMutation, pendingFor, takeBatch } from './outbox'

let db: RepriseDb

/** Stands in for the push's `now`; `takeBatch` mints no time of its own. */
const PUSH_TOKEN = '2026-08-26T10:30:00Z'

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

function mutation(overrides: Partial<OutboxMutation> = {}): OutboxMutation {
  return {
    entityType: 'ROUTINE',
    entityId: 'r1',
    operation: 'UPSERT',
    baseVersion: 2,
    clientUpdatedAt: '2026-08-26T10:00:00Z',
    queuedAt: '2026-08-26T10:00:00Z',
    payload: { name: 'first' },
    ...overrides,
  }
}

describe('mergeMutation', () => {
  it('should_storeTheIncomingUnchanged_when_nothingIsPending', () => {
    // given / when
    const result = mergeMutation(undefined, mutation())

    // then
    expect(result).toEqual({ action: 'store', mutation: { ...mutation(), inFlightSince: null } })
  })

  it('should_clearTheInFlightMarker_when_aUserWriteReplacesARecordThatIsOnTheWire', () => {
    // given: the pending record was stamped by `takeBatch` and is currently being pushed. This
    // edit replaces it, so the record in the queue is no longer the one the server will
    // acknowledge — and `push` must not delete it when the acknowledgement lands.
    const pending = mutation({ inFlightSince: '2026-08-26T10:30:00Z' })
    const incoming = mutation({ payload: { name: 'second' } })

    // when
    const result = mergeMutation(pending, incoming)

    // then
    expect(result).toEqual({
      action: 'store',
      mutation: { ...incoming, baseVersion: pending.baseVersion, inFlightSince: null },
    })
  })

  it('should_clearWaitingState_when_aUserEditMergesIntoTheMutation', () => {
    // Given
    const pending = mutation({
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: '2026-09-23T10:05:00Z',
      inFlightSince: PUSH_TOKEN,
    })

    // When
    const result = mergeMutation(pending, mutation({ payload: { issueId: null } }))

    // Then
    expect(result.action).toBe('store')
    if (result.action === 'store') {
      expect(result.mutation.waitingOn).toBeUndefined()
      expect(result.mutation.waitingSince).toBeUndefined()
      expect(result.mutation.inFlightSince).toBeNull()
    }
  })

  it('should_storeTheDelete_when_theCreateItWouldDropIsAlreadyInFlight', () => {
    // given: the create is on the wire, so the server may already hold the row. Dropping both
    // would leave it there with nothing queued to remove it.
    const pending = mutation({ baseVersion: null, inFlightSince: '2026-08-26T10:30:00Z' })
    const incoming = mutation({ operation: 'DELETE', baseVersion: null, payload: undefined })

    // when
    const result = mergeMutation(pending, incoming)

    // then: queued rather than dropped. It carries baseVersion null, which the server refuses as
    // MALFORMED and the client dead-letters — wrong but loud, instead of silently lost.
    expect(result).toEqual({
      action: 'store',
      mutation: { ...incoming, baseVersion: null, inFlightSince: null },
    })
  })

  it('should_keepTheOriginalBaseVersion_when_twoUpsertsMerge', () => {
    // given: baseVersion asserts what the client last saw the server at. Advancing it to a
    // version the client invented turns a real conflict into a silent overwrite.
    const pending = mutation({ baseVersion: 2, payload: { name: 'first' } })
    const incoming = mutation({
      baseVersion: 7,
      payload: { name: 'second' },
      clientUpdatedAt: '2026-08-26T11:00:00Z',
    })

    // when
    const result = mergeMutation(pending, incoming)

    // then
    expect(result).toEqual({
      action: 'store',
      mutation: { ...incoming, baseVersion: 2, inFlightSince: null },
    })
  })

  it('should_keepTheOriginalQueuedAt_when_twoUpsertsMerge', () => {
    // given: two stamps that actually differ, which is what the older merge tests never had
    const pending = mutation({ queuedAt: '2026-08-26T10:00:00Z' })
    const incoming = mutation({ queuedAt: '2026-08-26T10:05:00Z', payload: { name: 'second' } })

    // when
    const result = mergeMutation(pending, incoming)

    // then: the later edit's content, the earlier record's place in the queue
    expect(result).toEqual({
      action: 'store',
      mutation: {
        ...incoming,
        baseVersion: pending.baseVersion,
        queuedAt: '2026-08-26T10:00:00Z',
        inFlightSince: null,
      },
    })
  })

  it('should_dropBoth_when_aRowCreatedOfflineIsDeletedBeforeItEverSynced', () => {
    // given: baseVersion null means "this row is new". The server has never heard of it, so
    // pushing its DELETE would earn NOT_FOUND for a row that was never anyone's.
    const pending = mutation({ baseVersion: null })
    const incoming = mutation({ operation: 'DELETE', baseVersion: null, payload: undefined })

    // when
    const result = mergeMutation(pending, incoming)

    // then
    expect(result).toEqual({ action: 'drop' })
  })

  it('should_deleteAtTheOriginalBaseVersion_when_anExistingRowIsEditedThenDeleted', () => {
    // given: the row does exist server-side, so the DELETE must go — carrying the version the
    // client last saw, not the one the edit invented
    const pending = mutation({ baseVersion: 4, payload: { name: 'edited' } })
    const incoming = mutation({ operation: 'DELETE', baseVersion: 99, payload: undefined })

    // when
    const result = mergeMutation(pending, incoming)

    // then
    expect(result).toEqual({
      action: 'store',
      mutation: { ...incoming, baseVersion: 4, inFlightSince: null },
    })
  })

  it('should_dropBoth_when_thePendingCreateIsNewEvenThoughTheDeleteCarriesAVersion', () => {
    // given: the pending mutation asserts the row is new; the delete arrives carrying a version
    // anyway — a caller that read it from a stale local copy. The rule must key on what the
    // *pending* record asserts, because that is the one the server has never seen.
    const pending = mutation({ baseVersion: null })
    const incoming = mutation({ operation: 'DELETE', baseVersion: 5, payload: undefined })

    // when
    const result = mergeMutation(pending, incoming)

    // then: still dropped. Reading the incoming version here would push a DELETE for a row the
    // server cannot find, and earn a NOT_FOUND for a row that was never anyone's.
    expect(result).toEqual({ action: 'drop' })
  })

  it('should_storeTheDelete_when_thePendingEditHasAVersionEvenThoughTheDeleteDoesNot', () => {
    // given: the mirror image of the case above. The pending edit knows the server holds this
    // row, so the delete must travel even though it arrives asserting the row is new.
    const pending = mutation({ baseVersion: 3, payload: { name: 'edited' } })
    const incoming = mutation({ operation: 'DELETE', baseVersion: null, payload: undefined })

    // when
    const result = mergeMutation(pending, incoming)

    // then: stored, carrying the pending record's version rather than the incoming null
    expect(result).toEqual({
      action: 'store',
      mutation: { ...incoming, baseVersion: 3, inFlightSince: null },
    })
  })

  it('should_notMutateThePendingRecord_when_merging', () => {
    // given
    const pending = mutation({ baseVersion: 2, payload: { name: 'first' } })
    const snapshot = structuredClone(pending)

    // when
    mergeMutation(pending, mutation({ payload: { name: 'second' } }))

    // then
    expect(pending).toEqual(snapshot)
  })
})

describe('enqueue', () => {
  it('should_leaveOneRow_when_theSameEntityIsQueuedRepeatedly', async () => {
    // given / when
    await enqueue(db, mutation({ baseVersion: 1, payload: { name: 'a' } }))
    await enqueue(db, mutation({ baseVersion: null, payload: { name: 'b' } }))
    await enqueue(db, mutation({ baseVersion: null, payload: { name: 'c' } }))

    // then
    const all = await db.outbox.toArray()
    expect(all).toHaveLength(1)
    expect(all[0]?.baseVersion).toBe(1)
    expect(all[0]?.payload).toEqual({ name: 'c' })
  })

  it('should_removeTheLocalRowAndTheQueueEntry_when_theMergeDrops', async () => {
    // given: created and deleted offline, never synced
    await db.routines.put({
      id: 'r1',
      version: 0,
      updatedAt: '2026-08-26T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'ghost' },
    })
    await enqueue(db, mutation({ baseVersion: null }))

    // when
    await enqueue(db, mutation({ operation: 'DELETE', baseVersion: null, payload: undefined }))

    // then: no queue entry, and no local row pretending to exist
    expect(await db.outbox.count()).toBe(0)
    expect(await db.routines.get('r1')).toBeUndefined()
  })
})

describe('takeBatch', () => {
  it('should_returnOldestFirstAndRespectTheCap_when_theQueueIsLargerThanTheBatch', async () => {
    // given: the push cap is 500 (docs/reprise-api-endpoints.md:2258)
    for (let i = 0; i < 5; i += 1) {
      await enqueue(db, mutation({ entityId: `r${i}`, queuedAt: `2026-08-26T10:0${i}:00Z` }))
    }

    // when
    const batch = await takeBatch(db, 3, PUSH_TOKEN)

    // then
    expect(batch.map((m) => m.entityId)).toEqual(['r0', 'r1', 'r2'])
  })

  it('should_stampTheBatchWithThePushToken_when_itIsTaken', async () => {
    // given: `push` deletes an acknowledged row only while it still carries the token of the push
    // that sent it, so the token has to be persisted, not just returned.
    await enqueue(db, mutation({ entityId: 'r1' }))

    // when
    const batch = await takeBatch(db, 10, PUSH_TOKEN)

    // then: the returned records and the stored ones agree
    expect(batch[0]?.inFlightSince).toBe(PUSH_TOKEN)
    expect((await pendingFor(db, 'ROUTINE', 'r1'))?.inFlightSince).toBe(PUSH_TOKEN)
  })

  it('should_rememberEveryStampItHasSent_when_aRowIsTakenAgainAfterAnEdit', async () => {
    // given: a first push carries the row, and its answer never arrives
    await enqueue(db, mutation({ entityId: 'r1', clientUpdatedAt: '2026-08-26T10:00:00.000Z' }))
    await takeBatch(db, 10, PUSH_TOKEN)

    // when: the user edits it, and the next push takes it again
    await enqueue(db, mutation({ entityId: 'r1', clientUpdatedAt: '2026-08-26T10:02:00.000Z' }))
    const [second] = await takeBatch(db, 10, '2026-08-26T10:31:00Z')

    // then: the row knows both stamps the server may now hold, which is what lets a refusal be
    // recognised as the device meeting its own earlier write
    expect(second?.sentStamps).toEqual(['2026-08-26T10:00:00.000Z', '2026-08-26T10:02:00.000Z'])
    expect((await pendingFor(db, 'ROUTINE', 'r1'))?.sentStamps).toEqual(second?.sentStamps)
  })

  it('should_notRepeatAStamp_when_theSameRecordIsTakenTwice', async () => {
    // given / when: a retry of an unedited row
    await enqueue(db, mutation({ entityId: 'r1', clientUpdatedAt: '2026-08-26T10:00:00.000Z' }))
    await takeBatch(db, 10, PUSH_TOKEN)
    const [again] = await takeBatch(db, 10, '2026-08-26T10:31:00Z')

    // then
    expect(again?.sentStamps).toEqual(['2026-08-26T10:00:00.000Z'])
  })

  it('should_changeTheIdOnlyForTheNewPayload_when_theUserEditsAtTheSameStamp', async () => {
    // given: a sent row is edited at the same client time
    await enqueue(db, mutation({ payload: { name: 'first' } }))
    const [first] = await takeBatch(db, 10, PUSH_TOKEN)
    await enqueue(db, mutation({ payload: { name: 'newer' } }))

    // when: both the new send and its retry take the row from storage
    const [second] = await takeBatch(db, 10, '2026-08-26T10:31:00Z')
    const [retry] = await takeBatch(db, 10, '2026-08-26T10:32:00Z')

    // then
    expect(first?.mutationId).toBeDefined()
    expect(second?.mutationId).toBeDefined()
    expect(second?.mutationId).not.toBe(first?.mutationId)
    expect(retry?.mutationId).toBe(second?.mutationId)
    expect(retry?.sentMutationIds).toEqual([first?.mutationId, second?.mutationId])
  })

  it('should_startWithNoSentStamps_when_aFreshRowIsQueuedOverNothing', async () => {
    // given / when: a caller cannot smuggle history in; only `takeBatch` writes it
    await enqueue(db, mutation({ entityId: 'r1', sentStamps: ['2020-01-01T00:00:00.000Z'] }))

    // then
    expect((await pendingFor(db, 'ROUTINE', 'r1'))?.sentStamps).toBeUndefined()
  })

  it('should_keepTheEarlierEntityFirst_when_itIsEditedAgainAfterALaterOne', async () => {
    // given: a routine, then a session that references it — `workout_sessions.routine_id` is a
    // real FK, so the routine has to reach the server first
    await enqueue(
      db,
      mutation({ entityType: 'ROUTINE', entityId: 'r1', queuedAt: '2026-08-26T10:00:00Z' }),
    )
    await enqueue(
      db,
      mutation({ entityType: 'WORKOUT_SESSION', entityId: 's1', queuedAt: '2026-08-26T10:01:00Z' }),
    )

    // when: the routine is edited again, after the session was queued
    await enqueue(
      db,
      mutation({
        entityType: 'ROUTINE',
        entityId: 'r1',
        queuedAt: '2026-08-26T10:02:00Z',
        payload: { name: 'edited' },
      }),
    )

    // then: the routine still goes first. Its content is the later edit; only its queue position
    // is the earlier one.
    const batch = await takeBatch(db, 10, PUSH_TOKEN)
    expect(batch.map((m) => m.entityId)).toEqual(['r1', 's1'])
    expect(batch[0]?.payload).toEqual({ name: 'edited' })
  })

  it('should_sendAParentBehindAFullBatchOfWaitingChildren_when_theQueueIsTaken', async () => {
    // Given: as many earlier waiting rows as the cap, which would fill it under FIFO. The cap is
    // takeBatch's argument, so 50 proves what 500 did; 500 rows timed out under a loaded machine.
    const waiting = Array.from({ length: 50 }, (_, index) => mutation({
      entityType: 'SYMPTOM_ENTRY',
      entityId: `e${index}`,
      queuedAt: new Date(Date.parse('2026-09-23T10:00:00Z') + index).toISOString(),
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: '2026-09-23T10:05:00Z',
    }))
    await db.outbox.bulkPut(waiting)
    await db.outbox.put(mutation({
      entityType: 'SYMPTOM_ISSUE',
      entityId: 'parent',
      queuedAt: '2026-09-23T11:00:00Z',
    }))

    // When
    const batch = await takeBatch(db, 50, PUSH_TOKEN)

    // Then: the parent has a place in this push, and exactly one waiting row remains.
    expect(batch[0]?.entityId).toBe('parent')
    expect(batch).toHaveLength(50)
    expect(batch.slice(1).every((row) => row.waitingOn === 'UNRESOLVED_REFERENCE')).toBe(true)
    expect(batch[1]?.entityId).toBe('e0')
    expect(batch[49]?.entityId).toBe('e48')
  })
})

describe('pendingFor', () => {
  it('should_returnOnlyTheMutationForTheAddressedEntity_when_severalArePending', async () => {
    // given: two entities queued under the same type, which is what the compound key exists to
    // keep apart
    await enqueue(db, mutation({ entityId: 'r1', baseVersion: 1 }))
    await enqueue(db, mutation({ entityId: 'r2', baseVersion: 2 }))

    // when
    const found = await pendingFor(db, 'ROUTINE', 'r2')

    // then
    expect(found?.entityId).toBe('r2')
    expect(found?.baseVersion).toBe(2)
    expect(await pendingFor(db, 'ROUTINE', 'absent')).toBeUndefined()
  })
})

// The Android app runs these same files (contract/README.md): a rule changed here is changed there.
const mergeCases = (
  JSON.parse(readFileSync(join(import.meta.dirname, '../../../contract/outbox-merge.json'), 'utf8')) as {
    mergeMutation: { name: string; pending: OutboxMutation | null; incoming: OutboxMutation; expected: unknown }[]
  }
).mergeMutation

describe('contract/outbox-merge.json', () => {
  it.each(mergeCases)('should_merge_when_$name', ({ pending, incoming, expected }) => {
    // given / when: through JSON, so an `undefined` the merge leaves behind reads as absent
    const result: unknown = JSON.parse(JSON.stringify(mergeMutation(pending ?? undefined, incoming)))

    // then
    expect(result).toEqual(expected)
  })
})
