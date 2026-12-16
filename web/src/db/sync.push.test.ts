import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { RepriseDb } from './schema'
import { enqueue } from './outbox'
import { push, runSync } from './sync'
import type { ApiClient } from '../api/client'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

afterEach(async () => { await db.delete() })

async function queueRoutine(id: string, baseVersion: number | null = 1) {
  await enqueue(db, {
    entityType: 'ROUTINE',
    entityId: id,
    operation: 'UPSERT',
    baseVersion,
    clientUpdatedAt: '2026-08-26T10:00:00Z',
    queuedAt: `2026-08-26T10:00:0${id.slice(-1)}Z`,
    payload: { name: `routine ${id}` },
  })
}

/** A promise and its resolver, so a test can drive an interleaving without reaching for timers. */
function deferred(): { promise: Promise<void>; resolve: () => void } {
  let resolve: () => void = () => {}
  const promise = new Promise<void>((settle) => {
    resolve = settle
  })
  return { promise, resolve }
}

/**
 * An api whose push response lands only when the test releases it. `entered` settles once the
 * request is genuinely in flight, which is the only point at which the batch has been taken and a
 * concurrent user write is genuinely concurrent.
 */
function gatedPushApi(response: unknown): {
  api: ApiClient
  entered: Promise<void>
  release: () => void
} {
  const entry = deferred()
  const gate = deferred()
  const api = {
    request: vi.fn(async () => {
      entry.resolve()
      await gate.promise
      return response
    }),
  } as unknown as ApiClient
  return { api, entered: entry.promise, release: gate.resolve }
}

describe('push', () => {
  it('should_keepBothCopies_when_twoDevicesPushDifferentWritesInTheSameMillisecond', async () => {
    // given: two persistent queues that edited the same base version at the same instant
    const other = new RepriseDb(`test-${crypto.randomUUID()}`)
    try {
      const common = {
        entityType: 'ROUTINE' as const, entityId: 'r1', operation: 'UPSERT' as const,
        baseVersion: 1, clientUpdatedAt: '2026-08-26T10:00:00Z', queuedAt: '2026-08-26T10:00:00Z',
      }
      await enqueue(db, { ...common, payload: { name: 'first device' } })
      await enqueue(other, { ...common, payload: { name: 'second device' } })

      type Sent = typeof common & { mutationId?: string; payload: { name: string } }
      let applied: Sent | undefined
      const api = { request: vi.fn((_path: string, init: RequestInit) => {
        const [sent] = (JSON.parse(init.body as string) as { mutations: [Sent] }).mutations
        const serverTime = '2026-08-26T10:01:00Z'
        if (!applied) {
          applied = sent
          return { applied: ['r1'], conflicts: [], serverTime }
        }
        return { applied: [], serverTime, conflicts: [{
          entityType: 'ROUTINE', entityId: 'r1', reason: 'VERSION_MISMATCH',
          serverVersion: 2, stampVersion: 2, stampMutationId: applied.mutationId,
          serverPayload: { ...applied.payload, clientUpdatedAt: applied.clientUpdatedAt },
        }] }
      }) } as unknown as ApiClient

      // when: the second push sees the first device's server copy
      await push(db, api, '2026-08-26T10:01:00Z')
      await push(other, api, '2026-08-26T10:01:01Z')

      // then: matching timestamps and versions cannot silently acknowledge the losing edit
      expect(applied?.mutationId).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
      expect(await other.conflicts.get(['ROUTINE', 'r1'])).toMatchObject({
        localPayload: { name: 'second device' }, serverPayload: { name: 'first device' },
      })
    } finally {
      await other.delete()
    }
  })

  it('should_keepTheLegacyRetryRecognisable_when_upgradingAnAlreadySentRow', async () => {
    // given: an old build sent a create, but never received the response
    const stamp = '2026-08-26T10:00:00Z'
    await db.outbox.put({
      entityType: 'ROUTINE', entityId: 'r1', operation: 'UPSERT', baseVersion: null,
      clientUpdatedAt: stamp, queuedAt: stamp, sentStamps: [stamp], payload: { name: 'mine' },
    })
    const api = { request: vi.fn((_path: string, init: RequestInit) => {
      const body = JSON.parse(init.body as string) as { mutations: unknown[] }
      expect(body.mutations[0]).not.toHaveProperty('mutationId')
      return { applied: [], serverTime: stamp, conflicts: [{
        entityType: 'ROUTINE', entityId: 'r1', reason: 'VERSION_MISMATCH', serverVersion: 0,
        stampMutationId: null, serverPayload: { name: 'mine', clientUpdatedAt: stamp },
      }] }
    }) } as unknown as ApiClient

    // when / then: this is the one kind of retry that can still use the legacy timestamp rule
    await push(db, api, '2026-08-26T10:01:00Z')
    expect(await db.outbox.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_clearTheQueue_when_everyMutationIsApplied', async () => {
    // given
    await queueRoutine('r1')
    await queueRoutine('r2')
    const api: ApiClient = {
      request: vi.fn(() => ({ applied: ['r1', 'r2'], conflicts: [], serverTime: '2026-08-26T10:01:00Z' })),
    } as unknown as ApiClient

    // when
    const outcome = await push(db, api, '2026-08-26T10:01:00Z')

    // then
    expect(outcome.applied).toBe(2)
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_raiseAConflictAndStopResending_when_theServerReportsAVersionMismatch', async () => {
    // given
    await queueRoutine('r1')
    const api: ApiClient = {
      request: vi.fn(() => ({
        applied: [],
        conflicts: [
          {
            entityType: 'ROUTINE',
            entityId: 'r1',
            reason: 'VERSION_MISMATCH',
            serverVersion: 5,
            serverPayload: { name: 'theirs' },
          },
        ],
        serverTime: '2026-08-26T10:01:00Z',
      })),
    } as unknown as ApiClient

    // when
    const outcome = await push(db, api, '2026-08-26T10:01:00Z')

    // then
    expect(outcome.conflicts).toBe(1)
    expect(await db.conflicts.count()).toBe(1)
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_clearAppliedRowsAndCreateConflicts_when_someMutationsApplyAndSomeFail', async () => {
    // given: a batch with three mutations where two apply and one conflicts
    await queueRoutine('r1')
    await queueRoutine('r2')
    await queueRoutine('r3')
    const api: ApiClient = {
      request: vi.fn(() => ({
        applied: ['r1', 'r2'],
        conflicts: [
          {
            entityType: 'ROUTINE',
            entityId: 'r3',
            reason: 'VERSION_MISMATCH',
            serverVersion: 5,
            serverPayload: { name: 'theirs' },
          },
        ],
        serverTime: '2026-08-26T10:01:00Z',
      })),
    } as unknown as ApiClient

    // when
    const outcome = await push(db, api, '2026-08-26T10:01:00Z')

    // then: two rows are applied and removed from the outbox; the conflicted one is also removed from
    // the outbox and recorded as a conflict for the user to resolve
    expect(outcome.applied).toBe(2)
    expect(outcome.conflicts).toBe(1)
    expect(await db.outbox.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(1)
  })

  // 20s, not the 5s default. The fixture below opens 501 real Dexie transactions — `enqueue` opens
  // one per mutation — and that is a fixed quantity of genuinely slow work, not a race: it timed
  // out twice in sixteen full-suite runs at 5s while passing in isolation every time, because a
  // full run has the other 81 files competing for the same event loop. Raising the budget is the
  // honest fix; the assertion is about the cap `push` applies, and nothing here is timing-dependent.
  it('should_sendNoMoreThanTheBatchCap_when_theQueueIsLarger', async () => {
    // given: the push cap is 500 (docs/reprise-api-endpoints.md:2258); a 501st mutation makes
    // the whole batch a 400, which would strand every mutation in the queue
    for (let i = 0; i < 501; i += 1) {
      await enqueue(db, {
        entityType: 'ROUTINE',
        entityId: `r${i}`,
        operation: 'UPSERT',
        baseVersion: null,
        clientUpdatedAt: '2026-08-26T10:00:00Z',
        queuedAt: `2026-08-26T10:00:00.${String(i).padStart(4, '0')}Z`,
        payload: {},
      })
    }
    const request = vi.fn<(path: string, init?: RequestInit) => unknown>(() => ({
      applied: [],
      conflicts: [],
      serverTime: '2026-08-26T10:01:00Z',
    }))
    const api = { request } as unknown as ApiClient

    // when
    await push(db, api, '2026-08-26T10:01:00Z')

    // then
    const body = JSON.parse((request.mock.calls[0]?.[1] as RequestInit).body as string) as {
      mutations: unknown[]
    }
    expect(body.mutations).toHaveLength(500)
  }, 20_000)

  it('should_leaveTheNewerEditQueued_when_theUserSavesAgainDuringAPush', async () => {
    // given: a queued edit, and a push whose response arrives only after a second save has merged
    // into the same row. The outbox holds one mutation per entity, so the second save REPLACES the
    // first — and acknowledging the first must not delete the second.
    await queueRoutine('r1')
    const { api, entered, release } = gatedPushApi({
      applied: ['r1'],
      conflicts: [],
      serverTime: '2026-08-26T10:01:00Z',
    })

    // when: the user saves again while the first save is still on the wire
    const pushing = push(db, api, '2026-08-26T10:01:00Z')
    await entered
    await enqueue(db, {
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: '2026-08-26T10:00:30Z',
      queuedAt: '2026-08-26T10:00:30Z',
      payload: { name: 'saved again' },
    })
    release()
    await pushing

    // then: the row is still queued, carrying the second edit's payload. Deleting it here loses a
    // write the user watched succeed, and the next pull erases it from the mirror too.
    const queued = await db.outbox.toArray()
    expect(queued).toHaveLength(1)
    expect(queued[0]?.payload).toEqual({ name: 'saved again' })
  })

  it('should_keepTheDeleteQueued_when_theRowIsDeletedWhileItsCreateIsInFlight', async () => {
    // given: a create in flight, then a delete. The create may already have been applied, so the
    // drop-both rule would leave the server holding a row the user destroyed.
    await db.routines.put({
      id: 'r9',
      version: 0,
      updatedAt: '2026-08-26T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      data: { name: 'brand new' },
    })
    await enqueue(db, {
      entityType: 'ROUTINE',
      entityId: 'r9',
      operation: 'UPSERT',
      baseVersion: null,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      queuedAt: '2026-08-26T10:00:00Z',
      payload: { name: 'brand new' },
    })
    const { api, entered, release } = gatedPushApi({
      applied: ['r9'],
      conflicts: [],
      serverTime: '2026-08-26T10:01:00Z',
    })

    // when: the user deletes the row while its create is on the wire. This mirrors what
    // `deleteRoutine` does — drop the mirror row, queue the DELETE — without importing it.
    const pushing = push(db, api, '2026-08-26T10:01:00Z')
    await entered
    await db.routines.delete('r9')
    await enqueue(db, {
      entityType: 'ROUTINE',
      entityId: 'r9',
      operation: 'DELETE',
      baseVersion: 0,
      clientUpdatedAt: '2026-08-26T10:00:30Z',
      queuedAt: '2026-08-26T10:00:30Z',
    })
    release()
    await pushing

    // then: a DELETE is queued rather than both sides dropped.
    const queued = await db.outbox.toArray()
    expect(queued).toHaveLength(1)
    expect(queued[0]?.operation).toBe('DELETE')
  })

  it('should_leaveTheUnacknowledgedMutationQueued_when_theServerAppliesOnlyOneOfTwo', async () => {
    // given: two queued mutations and a server that acknowledges exactly one. Replacing the
    // applied-id deletion with a blanket clear passes every other test in this file, so nothing
    // but this one tells "delete what the server accepted" from "delete everything".
    await queueRoutine('r1')
    await queueRoutine('r2')
    const api: ApiClient = {
      request: vi.fn(() => ({
        applied: ['r1'],
        conflicts: [],
        serverTime: '2026-08-26T10:01:00Z',
      })),
    } as unknown as ApiClient

    // when
    const outcome = await push(db, api, '2026-08-26T10:01:00Z')

    // then: the unacknowledged one is still queued, payload intact, ready for the next push
    expect(outcome.applied).toBe(1)
    const queued = await db.outbox.toArray()
    expect(queued).toHaveLength(1)
    expect(queued[0]?.entityId).toBe('r2')
    expect(queued[0]?.payload).toEqual({ name: 'routine r2' })
  })

  it('should_sendNothing_when_theQueueIsEmpty', async () => {
    // given: an empty mutations array is a 400, so an empty queue must not produce a request
    const request = vi.fn()
    const api = { request } as unknown as ApiClient

    // when
    const outcome = await push(db, api, '2026-08-26T10:01:00Z')

    // then
    expect(request).not.toHaveBeenCalled()
    expect(outcome.applied).toBe(0)
  })
})

describe('runSync', () => {
  it('should_pushBeforeItPulls_when_bothHaveWorkToDo', async () => {
    // given
    await queueRoutine('r1')
    const calls: string[] = []
    const api: ApiClient = {
      request: vi.fn((path: string) => {
        calls.push(path)
        if (path.startsWith('/sync/push')) {
          return { applied: ['r1'], conflicts: [], serverTime: '2026-08-26T10:01:00Z' }
        }
        return { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: '2026-08-26T10:01:00Z' }
      }),
    } as unknown as ApiClient

    // when
    await runSync(db, api)

    // then
    expect(calls[0]).toBe('/sync/push')
    expect(calls[1]).toContain('/sync/pull')
  })

  it('should_refuseASecondRun_when_oneIsAlreadyInProgress', async () => {
    // given: overlapping runs push the same rows twice and race on the cursor
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      release = resolve
    })
    const api: ApiClient = {
      request: vi.fn(async (path: string) => {
        if (path.startsWith('/sync/pull')) {
          await gate
          return { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: '2026-08-26T10:01:00Z' }
        }
        return { applied: [], conflicts: [], serverTime: '2026-08-26T10:01:00Z' }
      }),
    } as unknown as ApiClient

    // when
    const first = runSync(db, api)
    const second = await runSync(db, api)
    release()
    await first

    // then
    expect(second).toBeNull()
  })

  it('should_letTheNextRunStart_when_aRunThrows', async () => {
    // given: a network that fails. Clearing `running` only on success would leave the flag set
    // after this, and every later run would return null forever — a worse outcome than the
    // double-push the mutex exists to prevent, because nothing recovers it but a reload.
    await queueRoutine('r1')
    const failing: ApiClient = {
      request: vi.fn(() => Promise.reject(new Error('network down'))),
      publicRequest: vi.fn(() => Promise.reject(new Error('unused public request'))),
      download: vi.fn(() => Promise.reject(new Error('unused test download'))),
    }

    // when: the first run fails
    await expect(runSync(db, failing)).rejects.toThrow('network down')

    // then: the second run actually starts. It fails the same way — which is the point: a null
    // here would mean the mutex never released, not that the run was declined for a good reason.
    const second = await runSync(db, failing).catch((thrown: unknown) => thrown)
    expect(second).toBeInstanceOf(Error)
    if (second instanceof Error) {
      expect(second.message).toBe('network down')
    }
  })

  it('should_reuseTheDeviceId_on_subsequentPushes', async () => {
    // given: a device that pushes twice; the clientId must be stable so the server sees a
    // recurring device, not a fresh one on each sync
    await queueRoutine('r1')
    const pushBodies: Array<Record<string, unknown>> = []
    const api: ApiClient = {
      request: vi.fn((path: string, init?: RequestInit) => {
        if (path.startsWith('/sync/push')) {
          const body = JSON.parse((init?.body as string) ?? '{}') as Record<string, unknown>
          pushBodies.push(body)
          return { applied: ['r1', 'r2'], conflicts: [], serverTime: '2026-08-26T10:01:00Z' }
        }
        return { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: '2026-08-26T10:01:00Z' }
      }),
    } as unknown as ApiClient

    // when: first push
    await push(db, api, '2026-08-26T10:01:00Z')

    // queue another mutation for a second push
    await queueRoutine('r2')

    // second push
    await push(db, api, '2026-08-26T10:01:00Z')

    // then: both pushes carried the same non-empty clientId
    expect(pushBodies).toHaveLength(2)
    expect(pushBodies[0]).toBeDefined()
    expect(pushBodies[1]).toBeDefined()
    if (pushBodies[0] && pushBodies[1]) {
      expect(pushBodies[0].clientId).toBeDefined()
      expect(pushBodies[0].clientId).not.toBe('')
      expect(pushBodies[1].clientId).toBe(pushBodies[0].clientId)
    }
  })
})
