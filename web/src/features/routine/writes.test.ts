import { beforeEach, describe, expect, it, vi } from 'vitest'
import { RepriseDb } from '../../db/schema'
import { enqueue } from '../../db/outbox'
import { copyName, createRoutine, deleteRoutine, duplicateRoutine, updateRoutine, type RoutineDraft } from './writes'

vi.mock('../../db/outbox', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../db/outbox')>()
  return { ...actual, enqueue: vi.fn(actual.enqueue) }
})

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

const NOW = '2026-08-26T10:00:00Z'
const draft = { name: 'Push Day', exercises: [] }

describe('createRoutine', () => {
  it('should_markEveryAuthoredPayload_when_creatingAndEditingBeforeTheFirstSync', async () => {
    const id = await createRoutine(db, draft, NOW)
    expect((await db.outbox.get(['ROUTINE', id]))?.payload).toMatchObject({ perSetTargets: true })

    await updateRoutine(db, id, { ...draft, name: 'Edited offline' }, NOW, 0)
    expect((await db.outbox.get(['ROUTINE', id]))?.payload).toMatchObject({ perSetTargets: true })
    expect((await db.outbox.get(['ROUTINE', id]))?.baseVersion).toBeNull()
  })

  it('should_writeTheMirrorAndTheOutboxTogether_when_creatingOffline', async () => {
    // given / when
    const id = await createRoutine(db, draft, NOW)

    // then: both, or the row is a silent loss that looks like a successful save
    expect(await db.routines.get(id)).toBeDefined()
    expect(await db.outbox.get(['ROUTINE', id])).toBeDefined()
  })

  it('should_assertTheRowIsNew_when_itHasNeverBeenSynced', async () => {
    // given / when
    const id = await createRoutine(db, draft, NOW)

    // then: baseVersion null is the assertion "this row is new". A 0 would claim the client had
    // seen a server version it never saw, and an UPSERT asserting that about an existing row is
    // refused rather than overwriting it.
    expect((await db.outbox.get(['ROUTINE', id]))?.baseVersion).toBeNull()
  })

  it('should_giveTheRowAClientGeneratedId_when_created', async () => {
    // given / when: Key Decision 1 — an offline-created row keeps its identity across the sync
    // boundary, so the id is minted here and not by the server
    const id = await createRoutine(db, draft, NOW)

    // then
    expect(id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
  })

  it('should_mintADistinctIdForEachRoutine_when_createdTwice', async () => {
    // given / when
    const first = await createRoutine(db, draft, NOW)
    const second = await createRoutine(db, draft, NOW)

    // then: shape alone is not enough. A fixed id satisfies the pattern and then collides with
    // every other routine this device ever creates, and with other devices after sync.
    expect(first).not.toBe(second)
    expect(await db.routines.count()).toBe(2)
  })

  it('should_carryAByNameEntryToBothTheMirrorAndTheWire_when_theEntryHasNoExerciseId', async () => {
    // given: Task 9 — a routine entry the catalogue has no row for. BR-01 is a database CHECK
    // (`exercise_id IS NOT NULL OR custom_name IS NOT NULL`); if `customName` were dropped anywhere
    // between here and `enqueue`, the server would refuse the row on push and every screen-level
    // test would still pass, because none of them inspects the queued payload.
    const byName = {
      name: 'Odd Day',
      exercises: [{ id: 'e1', exerciseId: null, customName: 'Zercher Carry', orderIndex: 0, supersetGroup: null }],
    }

    // when
    const id = await createRoutine(db, byName, NOW)

    // then: the queued payload still carries both — customName present, exerciseId null
    const queued = await db.outbox.get(['ROUTINE', id])
    const queuedEntry = (queued?.payload as { exercises: Record<string, unknown>[] }).exercises[0]
    expect(queuedEntry?.exerciseId).toBeNull()
    expect(queuedEntry?.customName).toBe('Zercher Carry')

    // and: the mirror row written in the same transaction carries it too
    const mirrored = await db.routines.get(id)
    const mirroredEntry = (mirrored?.data.exercises as Record<string, unknown>[])[0]
    expect(mirroredEntry?.exerciseId).toBeNull()
    expect(mirroredEntry?.customName).toBe('Zercher Carry')
  })

  it('should_leaveNoMirrorRowBehind_when_theOutboxWriteFails', async () => {
    // given: the outbox write fails after the mirror write has already happened inside the same
    // transaction. Were the two not atomic, the routine would survive locally as a row the server
    // is never told about — a silent loss indistinguishable from a successful save, until the user
    // opens the app on another device and it is not there.
    vi.mocked(enqueue).mockRejectedValueOnce(new Error('outbox unavailable'))

    // when
    await expect(createRoutine(db, draft, NOW)).rejects.toThrow('outbox unavailable')

    // then: the transaction took the mirror write down with it
    expect(await db.routines.count()).toBe(0)
  })
})

describe('updateRoutine', () => {
  it('should_queueTheServerVersionItLastSaw_when_editingASyncedRow', async () => {
    // given: a row that came down from the feed at version 4
    await db.routines.put({
      id: 'r1',
      version: 4,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'theirs', exercises: [] },
    })

    // when
    await updateRoutine(db, 'r1', { name: 'mine', exercises: [] }, NOW, 4)

    // then
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.baseVersion).toBe(4)
    expect((await db.routines.get('r1'))?.data.name).toBe('mine')
  })

  it('should_sendVersionZero_when_updatingARowThatSyncedAtVersionZero', async () => {
    // given: a row that reached the server and has not been touched since. Version 0 is what a
    // freshly created row genuinely holds — it is not a marker for "never synced".
    await db.routines.put({
      id: 'r1',
      version: 0,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'theirs', exercises: [] },
    })

    // when
    await updateRoutine(db, 'r1', { name: 'edited', exercises: [] }, NOW, 0)

    // then: 0, not null. Sending null here claims the server has never seen a row it holds, and
    // earns a VERSION_MISMATCH on an ordinary edit.
    const queued = await db.outbox.get(['ROUTINE', 'r1'])
    expect(queued?.baseVersion).toBe(0)
  })

  it('should_keepTheNullAssertion_when_editingARowWhoseCreateIsStillQueued', async () => {
    // given: created offline, never pushed. The queued create asserts the row is new, and Task 6's
    // merge is what preserves that through later edits — this function does not special-case it.
    const id = await createRoutine(db, { name: 'first', exercises: [] }, NOW)

    // when: the mirror row a never-synced create leaves behind holds version 0 (`write`'s
    // `baseVersion ?? 0`), so that is what the caller — having read the row it populated the form
    // from — passes here.
    await updateRoutine(db, id, { name: 'second', exercises: [] }, NOW, 0)

    // then: the merge keeps the pending create's null assertion regardless of what is passed above
    const queued = await db.outbox.get(['ROUTINE', id])
    expect(queued?.baseVersion).toBeNull()
    expect(queued?.payload).toEqual({ name: 'second', exercises: [], perSetTargets: true })
  })

  it('should_carryAByNameEntryThroughAnUpdate_when_theEntryHasNoExerciseId', async () => {
    // given: Task 9 — a routine entry the catalogue has no row for, reached through the edit path.
    // BR-01 is a database CHECK (`exercise_id IS NOT NULL OR custom_name IS NOT NULL`); a dropped
    // `customName` anywhere between here and `enqueue` earns a silent push rejection.
    await db.routines.put({
      id: 'r1',
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Odd Day', exercises: [] },
    })

    // when
    await updateRoutine(
      db,
      'r1',
      {
        name: 'Odd Day',
        exercises: [
          { id: 'e1', exerciseId: null, customName: 'Zercher Carry', orderIndex: 0, supersetGroup: null },
        ],
      },
      NOW,
      2,
    )

    // then
    const queued = await db.outbox.get(['ROUTINE', 'r1'])
    const queuedEntry = (queued?.payload as { exercises: Record<string, unknown>[] }).exercises[0]
    expect(queuedEntry?.exerciseId).toBeNull()
    expect(queuedEntry?.customName).toBe('Zercher Carry')
  })

  it('should_throw_when_updatingARowThatIsNotThere', async () => {
    // given: nothing. Unlike a delete, an edit to a row that does not exist means the caller is
    // confused, and failing quietly would hide that.

    // when / then
    await expect(updateRoutine(db, 'absent', draft, NOW, 0)).rejects.toThrow(/absent/)
  })
})

describe('deleteRoutine', () => {
  it('should_removeTheLocalRowAndQueueTheDelete_when_theRowWasSynced', async () => {
    // given
    await db.routines.put({
      id: 'r1',
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'theirs', exercises: [] },
    })

    // when
    await deleteRoutine(db, 'r1', NOW)

    // then: removed outright, not tombstoned — the mirror is a cache, and tombstoning is the
    // server's mechanism for propagating a delete between devices. The delete is on its way.
    expect(await db.routines.get('r1')).toBeUndefined()
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.operation).toBe('DELETE')
  })

  it('should_leaveNothingBehind_when_theRowWasCreatedAndDeletedOffline', async () => {
    // given: never reached the server (Task 6's second merge rule)
    const id = await createRoutine(db, draft, NOW)

    // when
    await deleteRoutine(db, id, NOW)

    // then
    expect(await db.routines.get(id)).toBeUndefined()
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_sendVersionZero_when_deletingARowThatSyncedAtVersionZero', async () => {
    // given: the same row. This is the case that loses data — a DELETE with no baseVersion is
    // MALFORMED, which is permanent and never retried, so the delete would never reach the server.
    await db.routines.put({
      id: 'r1',
      version: 0,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'theirs', exercises: [] },
    })

    // when
    await deleteRoutine(db, 'r1', NOW)

    // then
    const queued = await db.outbox.get(['ROUTINE', 'r1'])
    expect(queued?.baseVersion).toBe(0)
  })

  it('should_sendNothing_when_deletingARowWhoseCreateIsStillQueued', async () => {
    // given: created and deleted before either reached the server. Pushing a DELETE for a row the
    // server never had would earn NOT_FOUND for a row that was never anyone's.
    const id = await createRoutine(db, draft, NOW)

    // when
    await deleteRoutine(db, id, NOW)

    // then: both sides gone — no queue entry, and no local row pretending to exist
    expect(await db.outbox.count()).toBe(0)
    expect(await db.routines.get(id)).toBeUndefined()
  })

  it('should_doNothing_when_deletingARowThatIsNotThere', async () => {
    // given: nothing. A delete against a missing row is a no-op on purpose — it may simply have
    // been applied already.

    // when
    await deleteRoutine(db, 'absent', NOW)

    // then: no queue entry for a row that was never here
    expect(await db.outbox.count()).toBe(0)
  })
})

describe('the full entry shape', () => {
  it('should_carryEveryServerAcceptedField_when_creatingARoutine', async () => {
    // given: one entry carrying all eleven fields RoutineExerciseFields accepts. `satisfies
    // RoutineDraft` (not a `: RoutineDraft` annotation) so excess-property checking applies at
    // this literal while `full` keeps its own narrowed literal type (e.g. `kind: 'STRENGTH'`
    // rather than the widened `LoggingKind`) for the `typeof full` casts used below. Drop any of
    // the five wire fields from `RoutineExerciseDraft` and this literal now carries a property the
    // type no longer declares — `tsc --noEmit` fails here, which is the point: the runtime
    // assertions below cannot detect a caller's draft type narrowing a field back off, only this
    // compile-time check can.
    const full = {
      name: 'Push Day',
      archived: false,
      exercises: [
        {
          id: 'e1',
          exerciseId: null,
          customName: 'Bench Press',
          orderIndex: 0,
          kind: 'STRENGTH' as const,
          bodyweight: false,
          supersetGroup: null,
          targetSets: 3,
          targetReps: '8',
          targetRestSeconds: 90,
          note: 'pause at the chest',
        },
      ],
    } satisfies RoutineDraft

    // when
    const id = await createRoutine(db, full, NOW)

    // then: the mirror and the queued payload both carry every field. A field the client drops is
    // invisible — the server simply never hears about it.
    const queued = await db.outbox.get(['ROUTINE', id])
    const payload = queued?.payload as typeof full
    expect(payload.exercises[0]).toEqual(full.exercises[0])
    expect(payload.archived).toBe(false)
    const mirrored = await db.routines.get(id)
    expect((mirrored?.data as typeof full).exercises[0]?.targetRestSeconds).toBe(90)
  })

  it('should_carryASupersetKey_when_twoEntriesShareOne', async () => {
    // given: `satisfies RoutineDraft` here too, for the same reason as `full` above.
    const key = '018f0000-0000-7000-8000-00000000000a'
    const paired = {
      name: 'Push Day',
      exercises: [
        { id: 'e1', exerciseId: null, customName: 'Bench', orderIndex: 0, supersetGroup: key },
        { id: 'e2', exerciseId: null, customName: 'Row', orderIndex: 1, supersetGroup: key },
      ],
    } satisfies RoutineDraft

    // when
    const id = await createRoutine(db, paired, NOW)

    // then
    const payload = (await db.outbox.get(['ROUTINE', id]))?.payload as typeof paired
    expect(payload.exercises.map((e) => e.supersetGroup)).toEqual([key, key])
  })

  it('should_markAnAuthoredReplaceAsPerSetAware_when_updatingARoutine', async () => {
    // Given: a row which has reached the server and can therefore be replaced.
    await db.routines.put({ id: 'r-per-set', version: 3, updatedAt: NOW, deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Push', exercises: [] } })

    // When
    await updateRoutine(db, 'r-per-set', draft, NOW, 3)

    // Then: the replace, not the mirrored draft, tells the server that this PWA knows per-set fields.
    expect((await db.outbox.get(['ROUTINE', 'r-per-set']))?.payload).toMatchObject({ perSetTargets: true })
    expect((await db.routines.get('r-per-set'))?.data).not.toHaveProperty('perSetTargets')
  })
})

describe('copyName', () => {
  it('should_appendTheSuffix_when_theNameIsShort', () => {
    // given / when / then
    expect(copyName('Push Day')).toBe('Push Day (copy)')
  })

  it('should_trimTheBaseNotTheSuffix_when_theResultWouldExceed120', () => {
    // given: routines.name is @Size(max = 120), and the bound is on the whole value
    const long = 'x'.repeat(120)

    // when
    const copied = copyName(long)

    // then: still a legal name, and still recognisable as a copy
    expect(copied).toHaveLength(120)
    expect(copied.endsWith(' (copy)')).toBe(true)
  })

  it('should_notTrim_when_theResultIsExactly120', () => {
    // given: the boundary itself — 113 characters plus a 7-character suffix
    const exact = 'x'.repeat(113)

    // when / then
    expect(copyName(exact)).toHaveLength(120)
  })
})

const PLACE_ID = '018f0000-0000-7000-8000-0000000000c3'

describe('duplicateRoutine', () => {
  const source = {
    name: 'Push Day',
    placeId: PLACE_ID,
    archived: true,
    exercises: [
      { id: 'e1', exerciseId: null, customName: 'Bench', orderIndex: 0, supersetGroup: 'g1' },
      { id: 'e2', exerciseId: null, customName: 'Row', orderIndex: 1, supersetGroup: 'g1' },
    ],
  }

  it('should_copyThePlaceId_when_duplicating', async () => {
    // given
    const sourceId = await createRoutine(db, source, NOW)

    // when
    const copyId = await duplicateRoutine(db, sourceId, NOW)

    // then
    const copy = (await db.routines.get(copyId))?.data as typeof source
    expect(copy.placeId).toBe(PLACE_ID)
  })

  it('should_mintAFreshIdForTheRoutineAndEveryEntry_when_duplicating', async () => {
    // given
    const sourceId = await createRoutine(db, source, NOW)

    // when
    const copyId = await duplicateRoutine(db, sourceId, NOW)

    // then: routine_exercises.id is a primary key and the source's rows still hold the old values,
    // so a verbatim entry id would collide on insert
    expect(copyId).not.toBe(sourceId)
    const copy = (await db.routines.get(copyId))?.data as typeof source
    expect(copy.exercises.map((e) => e.id)).not.toContain('e1')
    expect(copy.exercises.map((e) => e.id)).not.toContain('e2')
    expect(new Set(copy.exercises.map((e) => e.id)).size).toBe(2)
  })

  it('should_copySupersetKeysVerbatim_when_duplicating', async () => {
    // given: the schema states keys are scoped to one parent and duplication copies them verbatim,
    // which is what the server's own route does
    const sourceId = await createRoutine(db, source, NOW)

    // when
    const copyId = await duplicateRoutine(db, sourceId, NOW)

    // then
    const copy = (await db.routines.get(copyId))?.data as typeof source
    expect(copy.exercises.map((e) => e.supersetGroup)).toEqual(['g1', 'g1'])
  })

  it('should_resetArchived_when_duplicatingAnArchivedRoutine', async () => {
    // given: a copy is made to be used
    const sourceId = await createRoutine(db, source, NOW)

    // when
    const copyId = await duplicateRoutine(db, sourceId, NOW)

    // then
    expect(((await db.routines.get(copyId))?.data as typeof source).archived).toBe(false)
  })

  it('should_queueTheCopyAsANewRow_when_duplicating', async () => {
    // given
    const sourceId = await createRoutine(db, source, NOW)

    // when
    const copyId = await duplicateRoutine(db, sourceId, NOW)

    // then: baseVersion null asserts "this row is new", the same as any other create
    expect((await db.outbox.get(['ROUTINE', copyId]))?.baseVersion).toBeNull()
  })

  it('should_reject_when_theSourceIsNotInTheMirror', async () => {
    // given / when / then: duplicating something absent is a confused caller, not a no-op
    await expect(duplicateRoutine(db, 'missing', NOW)).rejects.toThrow(/missing/)
  })

  // Fix round 2, finding 4: every test above sources from `createRoutine`, i.e. a clean
  // `RoutineDraft`. That is not the shape the mirror actually holds. `db/sync.ts`'s `toRow` stores
  // `data: payload` — the *entire* server response — so a pulled routine's row carries `id`,
  // `version`, `createdAt`, `updatedAt`, `clientUpdatedAt` and `originRoutineId` alongside the
  // authored fields, and entries carry their own server ids and omitted nullables.
  it('should_carryNoServerOwnedFieldFromTheSource_when_duplicatingAPulledRow', async () => {
    // given: a row exactly as `toRow` stores one, `data` being the whole response document
    const pulled = {
      id: 'r-source',
      version: 7,
      createdAt: '2026-08-01T09:00:00Z',
      updatedAt: '2026-08-20T09:00:00Z',
      clientUpdatedAt: '2026-08-20T08:59:00Z',
      originRoutineId: 'r-ancestor',
      name: 'Push Day',
      description: 'chest and triceps',
      placeId: PLACE_ID,
      archived: true,
      exercises: [
        // a pulled entry: no `customName`, no `supersetGroup`, no `bodyweight` — Jackson dropped
        // every null, so the keys are simply absent
        { id: 'e-server-1', exerciseId: 'x1', orderIndex: 0, kind: 'STRENGTH', targetSets: 5 },
      ],
    }
    await db.routines.put({
      id: 'r-source',
      version: 7,
      updatedAt: '2026-08-20T09:00:00Z',
      deletedAt: null,
      clientUpdatedAt: '2026-08-20T08:59:00Z',
      data: pulled,
    })

    // when
    const copyId = await duplicateRoutine(db, 'r-source', NOW)

    // then: the copy is a new routine, not a partly-overwritten echo of the source's row. The
    // source's `id` reaching the payload was load-bearing on `RoutineSyncHandler.applyEnvelope`
    // substituting `mutation.entityId()` and on Boot leaving `FAIL_ON_UNKNOWN_PROPERTIES` off —
    // server leniency no test named, and it left the mirror with `row.id !== row.data.id`.
    const payload = (await db.outbox.get(['ROUTINE', copyId]))?.payload as Record<string, unknown>
    expect(payload.id).toBeUndefined()
    expect(payload.originRoutineId).toBeUndefined()
    expect(payload.version).toBeUndefined()
    expect(payload.createdAt).toBeUndefined()
    expect(payload.updatedAt).toBeUndefined()
    expect(payload.clientUpdatedAt).toBeUndefined()

    // and: the mirror row agrees with itself
    const copy = await db.routines.get(copyId)
    expect((copy?.data as { id?: string }).id).toBeUndefined()

    // and: the authored fields the copy is *for* all survive
    expect(payload.name).toBe('Push Day (copy)')
    expect(payload.description).toBe('chest and triceps')
    expect(payload.placeId).toBe(PLACE_ID)
    expect(payload.archived).toBe(false)
    const entries = payload.exercises as Record<string, unknown>[]
    expect(entries[0]?.exerciseId).toBe('x1')
    expect(entries[0]?.targetSets).toBe(5)
    expect(entries[0]?.id).not.toBe('e-server-1')
  })
})
