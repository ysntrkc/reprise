import { beforeEach, describe, expect, it } from 'vitest'
import { RepriseDb, type ConflictReason, type OutboxMutation, type PushableEntityType } from '../../db/schema'
import { resolveConflict } from './resolve'

let db: RepriseDb
const NOW = '2026-08-27T10:00:00Z'
const ID = '018f0000-0000-7000-8000-0000000000a1'
const base = {
  performedOn: '2026-08-20',
  placeId: null,
  startedAt: null,
  durationSeconds: null,
  perceivedEffort: null,
  routineId: null,
  exercises: [],
}

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
  await db.conflicts.put({
    entityType: 'WORKOUT_SESSION',
    entityId: ID,
    reason: 'REOPEN_WINDOW_CLOSED',
    operation: 'UPSERT',
    serverVersion: 4,
    serverPayload: { ...base, status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z', note: null, version: 4 },
    localPayload: { ...base, status: 'DRAFT', completedAt: null, note: 'extra set', reopenedAt: NOW },
    raisedAt: NOW,
  })
})

describe('resolveConflict — REOPEN_WINDOW_CLOSED', () => {
  it('should_queueMyChangesLeftCompleted_when_theUserKeepsTheirs', async () => {
    // given / when
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'local', NOW, {
      raisedAt: NOW,
      pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
    })

    // then: queued against the server's version as a completed edit, and the mirror agrees
    const queued = await db.outbox.get(['WORKOUT_SESSION', ID])
    expect(queued?.baseVersion).toBe(4)
    expect(queued?.payload).toMatchObject({
      status: 'COMPLETED',
      completedAt: '2026-08-20T09:00:00Z',
      reopenedAt: null,
      note: 'extra set',
    })
    const row = await db.workoutSessions.get(ID)
    expect(row?.version).toBe(4)
    expect(row?.data).toMatchObject({ status: 'COMPLETED', note: 'extra set' })
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_keepANewerQueuedEditAndRebaseIt_when_theUserEditedAfterTheRefusal', async () => {
    // given: after the refusal the user kept logging, queued at the stale base version 2
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION',
      entityId: ID,
      operation: 'UPSERT',
      baseVersion: 2,
      clientUpdatedAt: NOW,
      queuedAt: '2026-08-27T09:30:00Z',
      inFlightSince: null,
      sentStamps: [NOW],
      payload: { ...base, status: 'DRAFT', completedAt: null, note: 'two extra sets', reopenedAt: NOW },
    })

    // when
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'local', NOW, {
      raisedAt: NOW,
      pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
    })

    // then: the newer edit survives, rebased to the server's version, keeping its queue position
    const queued = await db.outbox.get(['WORKOUT_SESSION', ID])
    expect(queued?.baseVersion).toBe(4)
    expect(queued?.queuedAt).toBe('2026-08-27T09:30:00Z')
    // and: the stamps it sent belonged to the old base. Carried to the new one, a stamp could
    // later be read as proof of a write this row never made at that version.
    expect(queued?.sentStamps).toBeUndefined()
    expect(queued?.payload).toMatchObject({ status: 'COMPLETED', note: 'two extra sets' })
  })

  it('should_takeTheServerCopy_when_theUserChoosesIt', async () => {
    // given / when
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'server', NOW, {
      raisedAt: NOW,
      pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
    })

    // then: nothing queued; the mirror holds the server's completed session
    expect(await db.outbox.count()).toBe(0)
    expect((await db.workoutSessions.get(ID))?.data).toMatchObject({ status: 'COMPLETED' })
  })

  it('should_keepANewerDeleteRebased_when_theUserDeletedAfterTheRefusal_andKeepsTheirs', async () => {
    // given: after the refusal the user deleted the session
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION',
      entityId: ID,
      operation: 'DELETE',
      baseVersion: 2,
      clientUpdatedAt: NOW,
      queuedAt: '2026-08-27T09:30:00Z',
      inFlightSince: null,
      sentStamps: [NOW],
    })

    // when
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'local', NOW, {
      raisedAt: NOW,
      pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
    })

    // then: outbox holds a DELETE at baseVersion 4, mirror row is not re-created, conflict gone
    const queued = await db.outbox.get(['WORKOUT_SESSION', ID])
    expect(queued?.operation).toBe('DELETE')
    expect(queued?.baseVersion).toBe(4)
    expect(queued?.queuedAt).toBe('2026-08-27T09:30:00Z')
    // and: the stamps it sent belonged to the old base. Carried to the new one, a stamp could
    // later be read as proof of a write this row never made at that version.
    expect(queued?.sentStamps).toBeUndefined()
    expect(queued?.inFlightSince).toBeNull()
    expect(await db.workoutSessions.get(ID)).toBeUndefined()
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_keepANewerDeleteRebased_when_theUserDeletedAfterTheRefusal_andTakesTheServerCopy', async () => {
    // given: after the refusal the user deleted the session
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION',
      entityId: ID,
      operation: 'DELETE',
      baseVersion: 2,
      clientUpdatedAt: NOW,
      queuedAt: '2026-08-27T09:30:00Z',
      inFlightSince: null,
      sentStamps: [NOW],
    })

    // when
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'server', NOW, {
      raisedAt: NOW,
      pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
    })

    // then: outbox holds a DELETE at baseVersion 4, mirror row is not re-created, conflict gone
    const queued = await db.outbox.get(['WORKOUT_SESSION', ID])
    expect(queued?.operation).toBe('DELETE')
    expect(queued?.baseVersion).toBe(4)
    expect(queued?.queuedAt).toBe('2026-08-27T09:30:00Z')
    // and: the stamps it sent belonged to the old base. Carried to the new one, a stamp could
    // later be read as proof of a write this row never made at that version.
    expect(queued?.sentStamps).toBeUndefined()
    expect(queued?.inFlightSince).toBeNull()
    expect(await db.workoutSessions.get(ID)).toBeUndefined()
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_discardAQueuedReopenEdit_when_theUserTakesTheServerCopy', async () => {
    // given: after the refusal the user kept logging, queued at baseVersion 2
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION',
      entityId: ID,
      operation: 'UPSERT',
      baseVersion: 2,
      clientUpdatedAt: NOW,
      queuedAt: '2026-08-27T09:30:00Z',
      inFlightSince: null,
      sentStamps: [NOW],
      payload: { ...base, status: 'DRAFT', completedAt: null, note: 'more edits', reopenedAt: NOW },
    })

    // when
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'server', NOW, {
      raisedAt: NOW,
      pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
    })

    // then: outbox empty, mirror holds the server copy at version 4
    expect(await db.outbox.count()).toBe(0)
    const mirrored = await db.workoutSessions.get(ID)
    expect(mirrored?.version).toBe(4)
    expect(mirrored?.data).toMatchObject({ status: 'COMPLETED' })
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_clearTheFlightTokenAndSettleTheConflict_when_resolvingOverAnInFlightEdit', async () => {
    // given: an edit that was marked in flight before the conflict was resolved
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION',
      entityId: ID,
      operation: 'UPSERT',
      baseVersion: 2,
      clientUpdatedAt: NOW,
      queuedAt: '2026-08-27T09:30:00Z',
      inFlightSince: '2026-08-27T09:59:00Z',
      payload: { ...base, status: 'DRAFT', completedAt: null, note: 'in flight edit', reopenedAt: NOW },
    })

    // when
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'local', NOW, {
      raisedAt: NOW,
      pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
    })

    // then: resolving over an in-flight row clears the token and settles the conflict
    const queued = await db.outbox.get(['WORKOUT_SESSION', ID])
    expect(queued?.inFlightSince).toBeNull()
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_writeNothing_when_theServerCopyCarriesNoCompletionTime', async () => {
    // given: conflict whose server copy carries completedAt: null
    await db.conflicts.put({
      entityType: 'WORKOUT_SESSION',
      entityId: ID,
      reason: 'REOPEN_WINDOW_CLOSED',
      operation: 'UPSERT',
      serverVersion: 4,
      serverPayload: { ...base, status: 'COMPLETED', completedAt: null, note: null, version: 4 },
      localPayload: { ...base, status: 'DRAFT', completedAt: null, note: 'extra set', reopenedAt: NOW },
      raisedAt: NOW,
    })
    const outboxBefore = {
      entityType: 'WORKOUT_SESSION' as const,
      entityId: ID,
      operation: 'UPSERT' as const,
      baseVersion: 2,
      clientUpdatedAt: NOW,
      queuedAt: '2026-08-27T09:30:00Z',
      inFlightSince: null,
      sentStamps: [NOW],
      payload: { ...base, status: 'DRAFT', completedAt: null, note: 'extra set', reopenedAt: NOW },
    }
    await db.outbox.put(outboxBefore)
    const mirrorBefore = {
      id: ID,
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { ...base, status: 'DRAFT', note: 'extra set' },
    }
    await db.workoutSessions.put(mirrorBefore)

    // when / then: resolveConflict rejects
    await expect(
      resolveConflict(db, ['WORKOUT_SESSION', ID], 'local', NOW, {
        raisedAt: NOW,
        pendingClientUpdatedAt: (await db.outbox.get(['WORKOUT_SESSION', ID]))?.clientUpdatedAt ?? null,
      }),
    ).rejects.toThrow('The server copy carries no completion time')

    // and outbox, mirror and conflict are exactly as before
    expect(await db.outbox.get(['WORKOUT_SESSION', ID])).toEqual(outboxBefore)
    expect(await db.workoutSessions.get(ID)).toEqual(mirrorBefore)
    const conflictAfter = await db.conflicts.get(['WORKOUT_SESSION', ID])
    expect(conflictAfter?.reason).toBe('REOPEN_WINDOW_CLOSED')
    expect((conflictAfter?.serverPayload as { completedAt: string | null } | undefined)?.completedAt).toBeNull()
  })
})


const shapes: [PushableEntityType, Record<string, unknown>][] = [
  ['ROUTINE', { name: 'new routine', exercises: [{ id: 'child', exerciseId: 'e1' }] }],
  ['WORKOUT_SESSION', { ...base, status: 'DRAFT', note: 'new session', exercises: [{ id: 'child', sets: [{ id: 'set', reps: 8 }] }] }],
  ['PLACE', { name: 'new gym', equipment: [{ kind: 'BARBELL', barWeight: 20 }] }],
  ['SYMPTOM_ENTRY', { severity: 8, note: 'new symptom', issueId: 'issue' }],
  ['SYMPTOM_ISSUE', { name: 'new issue', resolvedOn: null }],
]
const QUEUED = '2026-08-27T09:30:00Z'
const EDITED = '2026-08-27T09:45:00Z'

async function seedLatest(
  entityType: PushableEntityType,
  payload: Record<string, unknown>,
  operation: 'UPSERT' | 'DELETE' = 'UPSERT',
  reason: ConflictReason = 'VERSION_MISMATCH',
): Promise<OutboxMutation> {
  await db.conflicts.clear()
  await db.conflicts.put({
    entityType, entityId: ID, reason, operation: 'UPSERT', serverVersion: 4,
    serverPayload: { name: 'server copy' }, localPayload: { name: 'refused old copy' }, raisedAt: QUEUED,
  })
  const pending: OutboxMutation = {
    entityType, entityId: ID, operation, baseVersion: 2, queuedAt: QUEUED,
    clientUpdatedAt: EDITED, inFlightSince: null,
    ...(operation === 'UPSERT' ? { payload } : {}),
  }
  await db.outbox.put(pending)
  if (operation === 'UPSERT') {
    await db.tableFor(entityType).put({
      id: ID, version: 2, updatedAt: EDITED, deletedAt: null, clientUpdatedAt: EDITED, data: payload,
    })
  }
  return pending
}

describe('resolveConflict — newest local intent', () => {
  it.each(shapes)('should_keepNewestPayloadAndFifoPosition_when_%sIsQueued', async (type, payload) => {
    // given
    await seedLatest(type, payload)

    // when
    await resolveConflict(db, [type, ID], 'local', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then
    expect(await db.outbox.get([type, ID])).toMatchObject({
      operation: 'UPSERT', payload, baseVersion: 4, queuedAt: QUEUED,
    })
    expect((await db.tableFor(type).get(ID))?.data).toEqual(payload)
    expect(await db.conflicts.count()).toBe(0)
  })

  it.each(shapes)('should_acceptServerCopyAndRemoveNewerQueuedEdit_when_%sIsQueued', async (type, payload) => {
    // given
    await seedLatest(type, payload)

    // when
    await resolveConflict(db, [type, ID], 'server', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then
    expect((await db.tableFor(type).get(ID))?.data).toEqual({ name: 'server copy' })
    expect(await db.outbox.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_keepNewerDeleteWithoutResurrectingRefusedUpsert_when_deleteIsQueued', async () => {
    // given
    await seedLatest('ROUTINE', {}, 'DELETE')

    // when
    await resolveConflict(db, ['ROUTINE', ID], 'local', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then
    expect(await db.outbox.get(['ROUTINE', ID])).toMatchObject({ operation: 'DELETE', baseVersion: 4, queuedAt: QUEUED })
    expect(await db.routines.get(ID)).toBeUndefined()
  })

  it.each(['local', 'server'] as const)('should_ignoreStaleChoice_when_newerEditArrivedAfterRender_for_%s', async (choice) => {
    // given
    const pending = await seedLatest('ROUTINE', { name: 'latest' })
    const mirror = await db.routines.get(ID)

    // when
    await resolveConflict(db, ['ROUTINE', ID], choice, NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: QUEUED })

    // then
    expect(await db.outbox.get(['ROUTINE', ID])).toEqual(pending)
    expect(await db.routines.get(ID)).toEqual(mirror)
    expect(await db.conflicts.count()).toBe(1)
  })

  it.each([null, EDITED])('should_ignoreChoice_when_shownQueueIdentityNoLongerExists_for_%s', async (shown) => {
    // given
    if (shown === null) await seedLatest('ROUTINE', { name: 'arrived after render' })

    // when
    await resolveConflict(db, [shown === null ? 'ROUTINE' : 'WORKOUT_SESSION', ID], 'local', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: shown })

    // then
    expect(await db.conflicts.count()).toBe(1)
  })

  it.each(['local', 'server'] as const)('should_ignoreChoice_when_conflictWasReplacedByANewerRefusalBeforeTheClick_for_%s', async (choice) => {
    // given: a conflict shown to the user with raisedAt: QUEUED, replaced before the click by a newer refusal
    await db.conflicts.clear()
    await db.outbox.clear()
    const newerRaisedAt = '2026-08-27T09:50:00Z'
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: ID,
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: 5,
      serverPayload: { name: 'server copy' },
      localPayload: { name: 'my name' },
      raisedAt: newerRaisedAt,
    })

    // when: resolving with stale raisedAt from before the replacement (no pending row)
    await resolveConflict(db, ['ROUTINE', ID], choice, NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: null })

    // then: no-op, conflict remains untouched and nothing queued
    expect(await db.conflicts.count()).toBe(1)
    expect((await db.conflicts.get(['ROUTINE', ID]))?.raisedAt).toBe(newerRaisedAt)
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_keepMineAtServerVersionWithTokenCleared_when_resolvingOverAnInFlightNewerMutation', async () => {
    // given: a newer mutation that is marked in flight
    const pending = await seedLatest('WORKOUT_SESSION', { ...base, status: 'DRAFT', note: 'newer in flight' })
    pending.inFlightSince = NOW
    await db.outbox.put(pending)

    // when: the user resolves keeping mine
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'local', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then: kept at serverVersion with inFlightSince: null
    const queued = await db.outbox.get(['WORKOUT_SESSION', ID])
    expect(queued?.baseVersion).toBe(4)
    expect(queued?.inFlightSince).toBeNull()
    expect(queued?.payload).toMatchObject({ note: 'newer in flight' })
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_removeMutation_when_keepingTheirsOverAnInFlightMutation', async () => {
    // given: a mutation that is marked in flight
    const pending = await seedLatest('WORKOUT_SESSION', { ...base, status: 'DRAFT' })
    pending.inFlightSince = NOW
    await db.outbox.put(pending)

    // when: the user chooses the server copy
    await resolveConflict(db, ['WORKOUT_SESSION', ID], 'server', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then: mutation removed and conflict settled
    expect(await db.outbox.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_reidentifyNewestTombstonedCopyAndChildren_when_recreatingTombstone', async () => {
    // given
    await seedLatest('ROUTINE', { id: ID, name: 'latest', exercises: [{ id: 'child', exerciseId: 'e1' }] }, 'UPSERT', 'DELETED')

    // when
    await resolveConflict(db, ['ROUTINE', ID], 'local', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then
    const [queued] = await db.outbox.toArray()
    expect(queued?.entityId).not.toBe(ID)
    expect(queued?.baseVersion).toBeNull()
    expect(queued?.queuedAt).toBe(QUEUED)
    expect(queued?.payload).toMatchObject({ name: 'latest', exercises: [{ exerciseId: 'e1' }] })
    expect((queued?.payload as { exercises: { id: string }[] }).exercises[0]?.id).not.toBe('child')
    expect((await db.routines.get(queued!.entityId))?.data).toEqual(queued?.payload)
    expect(await db.routines.get(ID)).toBeUndefined()
    expect(await db.outbox.count()).toBe(1)
  })

  it.each(['local', 'server'] as const)('should_settleNewerTombstoneDeleteWithoutRecreating_when_%sChosen', async (choice) => {
    // given
    await seedLatest('ROUTINE', {}, 'DELETE', 'DELETED')

    // when
    await resolveConflict(db, ['ROUTINE', ID], choice, NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then
    expect(await db.outbox.count()).toBe(0)
    expect(await db.routines.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_acceptTombstoneAndDiscardNewestQueuedUpsert_when_serverCopyAccepted', async () => {
    // given
    await seedLatest('ROUTINE', { name: 'latest' }, 'UPSERT', 'DELETED')

    // when
    await resolveConflict(db, ['ROUTINE', ID], 'server', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then
    expect(await db.outbox.count()).toBe(0)
    expect(await db.routines.count()).toBe(0)
  })

  it('should_deadLetterNewestQueuedPayloadAndDeleteMutation_when_serverVersionIsNullAndNewerEditQueued', async () => {
    // given: a VERSION_MISMATCH with null serverVersion, and a newer edit queued locally
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: ID,
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: null,
      serverPayload: null,
      localPayload: { name: 'old refused copy' },
      raisedAt: QUEUED,
    })
    await db.outbox.put({
      entityType: 'ROUTINE',
      entityId: ID,
      operation: 'UPSERT',
      baseVersion: 2,
      clientUpdatedAt: EDITED,
      queuedAt: QUEUED,
      inFlightSince: null,
      payload: { name: 'newest local edit' },
    })

    // when: resolving the unresolvable conflict
    await resolveConflict(db, ['ROUTINE', ID], 'local', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED })

    // then: conflict cleared, outbox mutation deleted, dead letter holds newest local payload
    expect(await db.conflicts.count()).toBe(0)
    expect(await db.outbox.count()).toBe(0)
    const letters = await db.deadLetters.toArray()
    expect(letters).toHaveLength(1)
    expect(letters[0]?.detail).toContain('newest local edit')
    expect(letters[0]?.detail).not.toContain('old refused copy')
  })
})

describe('resolveConflict — PLACE native removal commands (D7)', () => {
  const lbBarbell = { kind: 'BARBELL', unit: 'lb', mode: 'PLENTIFUL', base: 45, step: 5, plates: [] }
  const withRemoval = {
    name: 'Gym', archived: false, mode: 'INFERRED', equipment: [],
    nativeEquipmentVersion: 1, removeNativeEquipment: [{ kind: 'BARBELL', unit: 'lb' }],
  }
  const serverCopy = { name: 'Gym', archived: false, mode: 'DESCRIBED', equipment: [lbBarbell] }

  async function seedPlace(pendingPayload: Record<string, unknown>, mirrorData: Record<string, unknown>) {
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'PLACE', entityId: ID, reason: 'VERSION_MISMATCH', operation: 'UPSERT', serverVersion: 4,
      serverPayload: serverCopy, localPayload: withRemoval, raisedAt: QUEUED,
    })
    await db.outbox.put({
      entityType: 'PLACE', entityId: ID, operation: 'UPSERT', baseVersion: 2, queuedAt: QUEUED,
      clientUpdatedAt: EDITED, inFlightSince: null, payload: pendingPayload,
    })
    await db.places.put({ id: ID, version: 2, updatedAt: EDITED, deletedAt: null, clientUpdatedAt: EDITED, data: mirrorData })
  }
  const shown = { raisedAt: QUEUED, pendingClientUpdatedAt: EDITED }
  const mirrorData = { name: 'Gym', archived: false, mode: 'INFERRED', equipment: [] }

  it('should_keepMarkerAndNamedRemovalsAndRebaseOnlyBaseVersion_when_keepingMineWithRemovals', async () => {
    // given
    await seedPlace(withRemoval, mirrorData)

    // when
    await resolveConflict(db, ['PLACE', ID], 'local', NOW, shown)

    // then: the commands ride the queued payload; the mirror never holds them
    expect(await db.outbox.get(['PLACE', ID])).toMatchObject({ baseVersion: 4, queuedAt: QUEUED, payload: withRemoval })
    expect((await db.places.get(ID))?.data).toEqual(mirrorData)
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_requeueCommandsFromTheRefusedPayload_when_nothingNewerIsPending', async () => {
    // given: the refused push is the only copy of the user's intent
    await seedPlace(withRemoval, mirrorData)
    await db.outbox.clear()

    // when
    await resolveConflict(db, ['PLACE', ID], 'local', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: null })

    // then
    expect(await db.outbox.get(['PLACE', ID])).toMatchObject({ baseVersion: 4, payload: withRemoval })
  })

  it('should_queueNoRemovalCommands_when_keepingMineWithoutRemovals', async () => {
    // given: a rename; the server's native entry is not named, so it is carried over server-side
    const rename = { name: 'Renamed', archived: false, mode: 'INFERRED', equipment: [], nativeEquipmentVersion: 1 }
    await seedPlace(rename, { ...mirrorData, name: 'Renamed' })

    // when
    await resolveConflict(db, ['PLACE', ID], 'local', NOW, shown)

    // then
    const queued = (await db.outbox.get(['PLACE', ID]))?.payload as Record<string, unknown>
    expect(queued).toEqual(rename)
    expect(queued).not.toHaveProperty('removeNativeEquipment')
  })

  it('should_clearQueuedCommandsAndWriteServerCopy_when_keepingTheirs', async () => {
    // given
    await seedPlace(withRemoval, mirrorData)

    // when
    await resolveConflict(db, ['PLACE', ID], 'server', NOW, shown)

    // then
    expect(await db.outbox.count()).toBe(0)
    expect((await db.places.get(ID))?.data).toEqual(serverCopy)
  })

  it('should_ignoreStaleChoiceAndKeepCommands_when_aNewerPendingEditReplacedTheShownOne', async () => {
    // given
    await seedPlace(withRemoval, mirrorData)

    // when: the banner showed an older pending edit
    await resolveConflict(db, ['PLACE', ID], 'server', NOW, { raisedAt: QUEUED, pendingClientUpdatedAt: QUEUED })

    // then
    expect((await db.outbox.get(['PLACE', ID]))?.payload).toEqual(withRemoval)
    expect(await db.conflicts.count()).toBe(1)
  })
})

describe('resolveConflict — keep mine after a pull', () => {
  const theirs = { name: 'Theirs', archived: false, mode: 'INFERRED', equipment: [] }

  async function seed(operation: 'UPSERT' | 'DELETE') {
    // The refusal took the edit out of the queue, so the next pull put the server copy in the mirror.
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'PLACE', entityId: ID, reason: 'VERSION_MISMATCH', operation, serverVersion: 5,
      serverPayload: theirs, localPayload: operation === 'UPSERT' ? { ...theirs, name: 'Mine' } : null, raisedAt: NOW,
    })
    await db.places.put({ id: ID, version: 5, updatedAt: NOW, deletedAt: null, clientUpdatedAt: null, data: theirs })
  }
  const shown = { raisedAt: NOW, pendingClientUpdatedAt: null }

  it('should_showTheKeptCopy_when_aPullReplacedTheMirrorBeforeTheChoice', async () => {
    // given
    await seed('UPSERT')

    // when
    await resolveConflict(db, ['PLACE', ID], 'local', NOW, shown)

    // then: the device shows what it will send, at the version it is sent against
    const row = await db.places.get(ID)
    expect(row?.data.name).toBe('Mine')
    expect(row?.version).toBe(5)
    expect((await db.outbox.get(['PLACE', ID]))?.baseVersion).toBe(5)
  })

  it('should_hideTheRow_when_keepingADeleteThatAPullBroughtBack', async () => {
    // given
    await seed('DELETE')

    // when
    await resolveConflict(db, ['PLACE', ID], 'local', NOW, shown)

    // then
    expect(await db.places.get(ID)).toBeUndefined()
    expect((await db.outbox.get(['PLACE', ID]))?.operation).toBe('DELETE')
  })
})
