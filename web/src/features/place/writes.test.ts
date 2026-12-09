import { beforeEach, describe, expect, it, vi } from 'vitest'
import { RepriseDb } from '../../db/schema'
import { enqueue } from '../../db/outbox'
import { parseRack, type LegacyRackEntry, type RackEntry } from '../equipment/model'
import { archivePlace, createPlace, describePlace, renamePlace, unarchivePlace } from './writes'

vi.mock('../../db/outbox', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../db/outbox')>()
  return { ...actual, enqueue: vi.fn(actual.enqueue) }
})

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

const NOW = '2026-09-08T10:00:00Z'
const LATER = '2026-09-08T10:05:00Z'

describe('createPlace', () => {
  it('should_queueTheMutationInTheOutbox_when_aPlaceIsCreatedOffline', async () => {
    // when: through the outbox, not straight to REST. PLACE is pushable; EXERCISE is not, and
    // that is the whole difference between this file and features/exercise/writes.ts.
    const id = await createPlace(db, 'Iron Vault', NOW)

    // then
    const queued = await db.outbox.get(['PLACE', id])
    expect(queued?.operation).toBe('UPSERT')
    expect(queued?.baseVersion).toBeNull()
  })

  it('should_writeTheMirrorRowImmediately_when_aPlaceIsCreatedOffline', async () => {
    // The screen reads Dexie through useLiveQuery, so a place that is only in the outbox is a
    // place the user cannot see they created.
    const id = await createPlace(db, 'Iron Vault', NOW)
    expect((await db.places.get(id))?.data).toMatchObject({ name: 'Iron Vault' })
  })

  it('should_generateAUuidV7_when_aPlaceIsCreated', async () => {
    const id = await createPlace(db, 'Iron Vault', NOW)
    // version nibble 7 — the id must be time-ordered, and it must be the client that chose it
    expect(id[14]).toBe('7')
  })

  it('should_mintADistinctIdForEachPlace_when_createdTwice', async () => {
    const first = await createPlace(db, 'Iron Vault', NOW)
    const second = await createPlace(db, 'Home', NOW)

    expect(first).not.toBe(second)
    expect(await db.places.count()).toBe(2)
  })

  it('should_startActive_when_aPlaceIsCreated', async () => {
    // A newly created place is never pre-archived from this path — CreatePlaceRequest does not
    // accept the field, and PlaceController's own POST always starts active.
    const id = await createPlace(db, 'Iron Vault', NOW)
    expect((await db.places.get(id))?.data.archived).toBe(false)
  })

  it('should_startInferredWithNoEquipment_when_aPlaceIsCreated', async () => {
    // R27: PlaceDraft now carries mode and equipment too. A brand-new place has described nothing.
    const id = await createPlace(db, 'Iron Vault', NOW)
    const row = await db.places.get(id)
    expect(row?.data.mode).toBe('INFERRED')
    expect(row?.data.equipment).toEqual([])
  })

  it('should_leaveNoMirrorRowBehind_when_theOutboxWriteFails', async () => {
    // The mirror write and the outbox write happen in one Dexie transaction; if they were not
    // atomic, a failed enqueue would leave a place that looks saved locally but was never told to
    // the server — invisible until the user opens another device.
    vi.mocked(enqueue).mockRejectedValueOnce(new Error('outbox unavailable'))

    await expect(createPlace(db, 'Iron Vault', NOW)).rejects.toThrow('outbox unavailable')

    expect(await db.places.count()).toBe(0)
  })
})

describe('renamePlace', () => {
  it('should_updateTheMirrorRow_when_renamingASyncedPlace', async () => {
    await db.places.put({
      id: 'p1',
      version: 3,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false },
    })

    await renamePlace(db, 'p1', 'Iron Vault North', LATER, 3)

    expect((await db.places.get('p1'))?.data.name).toBe('Iron Vault North')
  })

  it('should_queueTheServerVersionItLastSaw_when_renamingASyncedPlace', async () => {
    // The row is at 5 and the caller asserts 3: they must differ, or an implementation that reads
    // the version off the row is indistinguishable from one that takes it from the caller. The
    // difference is the whole of the rule updateRoutine states — the version an edit asserts is
    // the one the form was populated from, not whatever a pull has since written underneath it.
    await db.places.put({
      id: 'p1',
      version: 5,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false },
    })

    await renamePlace(db, 'p1', 'Iron Vault North', LATER, 3)

    expect((await db.outbox.get(['PLACE', 'p1']))?.baseVersion).toBe(3)
    // and the mirror row carries that same asserted version, not the 5 it had: this is the value
    // Task 12 reads back as the next edit's baseVersion.
    expect((await db.places.get('p1'))?.version).toBe(3)
  })

  it('should_keepTheOriginalBaseVersion_when_aPlaceIsRenamedTwiceBeforeItSyncs', async () => {
    // The second edit must not advance baseVersion to a version the client invented — that turns
    // a genuine conflict into the silent overwrite Key Decision 2 forbids. mergeMutation owns
    // this; the test is here because it is this file's call into it that has to be shaped right.
    const id = await createPlace(db, 'Iron Vault', NOW)
    await renamePlace(db, id, 'Iron Vault North', LATER, 0)

    const queued = await db.outbox.get(['PLACE', id])
    expect(queued?.baseVersion).toBeNull()
  })

  it('should_notTouchAnotherPlacesQueuedMutation_when_onePlaceIsRenamed', async () => {
    // The outbox key is [entityType, entityId]. A writer that got the key shape wrong would
    // still pass every single-row test in this file.
    const first = await createPlace(db, 'Iron Vault', NOW)
    const second = await createPlace(db, 'Home', NOW)
    await renamePlace(db, first, 'Iron Vault North', LATER, 0)

    expect((await db.outbox.get(['PLACE', second]))?.payload).toMatchObject({ name: 'Home' })
  })

  it('should_preserveTheArchivedState_when_renaming', async () => {
    // UpdatePlaceRequest.archived is a boxed Boolean: absent means "no change". This writer omits
    // nothing — it resends the row's own current archived value — but the value it resends must
    // be the one already on the row, not a hardcoded default.
    await db.places.put({
      id: 'p1',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: true },
    })

    await renamePlace(db, 'p1', 'Iron Vault North', LATER, 1)

    expect((await db.places.get('p1'))?.data.archived).toBe(true)
    const queued = await db.outbox.get(['PLACE', 'p1'])
    expect((queued?.payload as { archived: boolean }).archived).toBe(true)
  })

  it('should_throw_when_renamingAPlaceThatIsNotThere', async () => {
    await expect(renamePlace(db, 'absent', 'New Name', LATER, 0)).rejects.toThrow(/absent/)
  })
})

describe('archivePlace', () => {
  it('should_setArchivedTrueOnTheMirrorRow_when_archiving', async () => {
    await db.places.put({
      id: 'p1',
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false },
    })

    await archivePlace(db, 'p1', LATER, 2)

    expect((await db.places.get('p1'))?.data.archived).toBe(true)
  })

  it('should_resendTheCurrentName_when_archiving', async () => {
    // UpdatePlaceRequest.name is @NotBlank on every PATCH — unlike routines' optional PATCH name,
    // a place caller is expected to resend the name it already has when it is not the field
    // changing.
    await db.places.put({
      id: 'p1',
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false },
    })

    await archivePlace(db, 'p1', LATER, 2)

    const queued = await db.outbox.get(['PLACE', 'p1'])
    expect((queued?.payload as { name: string }).name).toBe('Iron Vault')
  })

  it('should_queueTheBaseVersionPassedIn_when_archiving', async () => {
    // Row at 5, caller asserts 2 — the same reason the rename fixture separates them. Without the
    // gap, archivePlace reading the version off the row is indistinguishable from taking it here.
    await db.places.put({
      id: 'p1',
      version: 5,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false },
    })

    await archivePlace(db, 'p1', LATER, 2)

    expect((await db.outbox.get(['PLACE', 'p1']))?.baseVersion).toBe(2)
  })

  it('should_throw_when_archivingAPlaceThatIsNotThere', async () => {
    await expect(archivePlace(db, 'absent', LATER, 0)).rejects.toThrow(/absent/)
  })
})

describe('unarchivePlace', () => {
  it('should_setArchivedFalseOnTheMirrorRow_when_unarchiving', async () => {
    // RULING 1: the server has always accepted an explicit `archived: false` against an archived
    // row as a genuine un-archive (Task 7b) — this is the first client write path that reaches it.
    await db.places.put({
      id: 'p1',
      version: 4,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Old Gym', archived: true },
    })

    await unarchivePlace(db, 'p1', LATER, 4)

    expect((await db.places.get('p1'))?.data.archived).toBe(false)
  })

  it('should_queueArchivedFalseWithTheCallersBaseVersion_when_unarchiving', async () => {
    // Row at 5, caller asserts 2 — same separation `archivePlace`'s equivalent test relies on, so
    // an implementation that reads the version off the row is distinguishable from one that takes
    // it from the caller.
    await db.places.put({
      id: 'p1',
      version: 5,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Old Gym', archived: true },
    })

    await unarchivePlace(db, 'p1', LATER, 2)

    const queued = await db.outbox.get(['PLACE', 'p1'])
    expect(queued?.baseVersion).toBe(2)
    expect((queued?.payload as { archived: boolean }).archived).toBe(false)
  })

  it('should_resendTheCurrentName_when_unarchiving', async () => {
    await db.places.put({
      id: 'p1',
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Old Gym', archived: true },
    })

    await unarchivePlace(db, 'p1', LATER, 2)

    const queued = await db.outbox.get(['PLACE', 'p1'])
    expect((queued?.payload as { name: string }).name).toBe('Old Gym')
  })

  it('should_throw_when_unarchivingAPlaceThatIsNotThere', async () => {
    await expect(unarchivePlace(db, 'absent', LATER, 0)).rejects.toThrow(/absent/)
  })
})

const barbell: RackEntry = {
  kind: 'BARBELL',
  mode: 'PLENTIFUL',
  baseKg: 20,
  implementCount: 1,
  stepKg: 2.5,
  minKg: null,
  maxKg: null,
  plates: [],
  additions: [],
  exclusions: [],
}

describe('describePlace', () => {
  it('should_setModeDescribedAndStoreTheEquipment_when_describingAPlace', async () => {
    const id = await createPlace(db, 'Iron Vault', NOW)

    await describePlace(db, id, 'DESCRIBED', [barbell], LATER, 0)

    const row = await db.places.get(id)
    expect(row?.data.mode).toBe('DESCRIBED')
    expect(row?.data.equipment).toEqual([barbell])
  })

  it('should_queueTheEquipmentInTheOutboxPayload_when_describingAPlace', async () => {
    const id = await createPlace(db, 'Iron Vault', NOW)

    await describePlace(db, id, 'DESCRIBED', [barbell], LATER, 0)

    const queued = await db.outbox.get(['PLACE', id])
    expect(queued?.payload).toMatchObject({ mode: 'DESCRIBED', equipment: [barbell] })
  })

  it('should_resendTheCurrentNameAndArchivedState_when_describingAPlace', async () => {
    await db.places.put({
      id: 'p1',
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: true },
    })

    await describePlace(db, 'p1', 'DESCRIBED', [barbell], LATER, 2)

    const queued = await db.outbox.get(['PLACE', 'p1'])
    expect(queued?.payload).toMatchObject({ name: 'Iron Vault', archived: true })
  })

  it('should_queueTheBaseVersionPassedIn_when_describingAPlace', async () => {
    // Row at 5, caller asserts 2 — the same separation renamePlace's/archivePlace's equivalent
    // tests rely on, so an implementation reading the version off the row is distinguishable from
    // one that takes it from the caller.
    await db.places.put({
      id: 'p1',
      version: 5,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false },
    })

    await describePlace(db, 'p1', 'DESCRIBED', [barbell], LATER, 2)

    expect((await db.outbox.get(['PLACE', 'p1']))?.baseVersion).toBe(2)
    expect((await db.places.get('p1'))?.version).toBe(2)
  })

  it('should_throw_when_describingAPlaceThatIsNotThere', async () => {
    await expect(describePlace(db, 'absent', 'DESCRIBED', [barbell], LATER, 0)).rejects.toThrow(/absent/)
  })
})

describe('R27 regression — an unrelated edit must not wipe the equipment already on the mirror row', () => {
  it('should_keepTheEquipmentOnTheMirrorRow_when_thePlaceIsRenamedAfterBeingDescribed', async () => {
    // The defect: PlaceDraft used to be { name, archived } and write() fully replaced `data`, so
    // renaming a described place wiped `mode`/`equipment` from the local mirror until the next pull
    // quietly repaired it. This pins that renamePlace now reads and resends both.
    const id = await createPlace(db, 'Iron Vault', NOW)
    await describePlace(db, id, 'DESCRIBED', [barbell], NOW, 0)

    await renamePlace(db, id, 'Iron Vault North', LATER, 1)

    const row = await db.places.get(id)
    expect(row?.data.mode).toBe('DESCRIBED')
    expect(row?.data.equipment).toEqual([barbell])
    const queued = await db.outbox.get(['PLACE', id])
    expect(queued?.payload).toMatchObject({ mode: 'DESCRIBED', equipment: [barbell] })
  })

  it('should_keepTheEquipmentOnTheMirrorRow_when_thePlaceIsArchivedAfterBeingDescribed', async () => {
    // setArchived is the shared implementation behind archivePlace/unarchivePlace — one test through
    // either exported name covers both.
    const id = await createPlace(db, 'Iron Vault', NOW)
    await describePlace(db, id, 'DESCRIBED', [barbell], NOW, 0)

    await archivePlace(db, id, LATER, 1)

    const row = await db.places.get(id)
    expect(row?.data.mode).toBe('DESCRIBED')
    expect(row?.data.equipment).toEqual([barbell])
  })
})

describe('sub-project 46a — preserve what this client cannot read', () => {
  const poundBarbell = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1 }
  const future = { kind: 'CABLE', mode: 'TIERED', baseKg: 0, implementCount: 1, extra: true }
  const kgBar = { kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2 }

  async function seed(equipment: unknown[]) {
    await db.places.put({
      id: 'p1', version: 3, updatedAt: NOW, deletedAt: null, clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false, mode: 'DESCRIBED', equipment },
    })
  }

  it('should_passTheStoredEquipmentThroughUnchanged_when_renaming', async () => {
    await seed([kgBar, poundBarbell, future])

    await renamePlace(db, 'p1', 'North', LATER, 3)

    const expected = [kgBar, poundBarbell, future]
    expect((await db.places.get('p1'))?.data.equipment).toEqual(expected)
    expect((await db.outbox.get(['PLACE', 'p1']))?.payload).toMatchObject({ equipment: expected })
  })

  it('should_passTheStoredEquipmentThroughUnchanged_when_archiving', async () => {
    await seed([poundBarbell, future])

    await archivePlace(db, 'p1', LATER, 3)

    expect((await db.outbox.get(['PLACE', 'p1']))?.payload).toMatchObject({
      equipment: [poundBarbell, future],
    })
  })

  it('should_keepEntriesTheEditorDoesNotModel_when_describing', async () => {
    await seed([kgBar, poundBarbell, future])

    await describePlace(db, 'p1', 'DESCRIBED', [{ ...(parseRack([kgBar])[0] as LegacyRackEntry), baseKg: 3 }], LATER, 3)

    const equipment = (await db.places.get('p1'))?.data.equipment as unknown[]
    expect(equipment).toEqual([{ ...kgBar, baseKg: 3, stepKg: null, minKg: null, maxKg: null,
      plates: [], additions: [], exclusions: [] }, poundBarbell, future])
  })

  it('should_stayDescribed_when_theEditorRemovesEveryEntryItCanSee', async () => {
    await seed([kgBar, poundBarbell])

    await describePlace(db, 'p1', 'INFERRED', [], LATER, 3)

    expect((await db.places.get('p1'))?.data.mode).toBe('DESCRIBED')
  })

  it('should_sendNoCapabilityMarker_when_writing', async () => {
    // 46a clients cannot represent native entries, so the server always carries them over
    const id = await createPlace(db, 'New', NOW)

    expect((await db.outbox.get(['PLACE', id]))?.payload).not.toHaveProperty('equipmentSchema')
    expect((await db.places.get(id))?.data).not.toHaveProperty('equipmentSchema')
  })
})

describe('sub-project 46b — native removal intent (D7)', () => {
  const lbBar = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1 }
  const kgNative = { kind: 'BARBELL', mode: 'COUNT', unit: 'kg', base: 20, implementCount: 1 }
  const lbDb = { kind: 'FIXED_DUMBBELL', mode: 'COUNT', unit: 'lb', base: 0, implementCount: 2 }
  const future = { kind: 'CABLE', mode: 'TIERED', unit: 'stone', extra: true }
  const rmBar = { kind: 'BARBELL', unit: 'lb' } as const

  async function seed(equipment: unknown[], mode = 'DESCRIBED') {
    await db.places.put({
      id: 'p1', version: 3, updatedAt: NOW, deletedAt: null, clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false, mode, equipment },
    })
  }
  const payload = async () => (await db.outbox.get(['PLACE', 'p1']))?.payload as Record<string, unknown>
  const edited = (entry: unknown) => parseRack([entry])

  it('should_queueMarkerOneAndNoRemovals_when_savingWithoutRemovals', async () => {
    await seed([lbBar])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3)
    expect(await payload()).toMatchObject({ nativeEquipmentVersion: 1 })
    expect((await payload()).removeNativeEquipment ?? []).toEqual([])
    expect((await payload()).equipment).toEqual([lbBar])
  })

  it('should_sendNoRemovals_when_thePendingMutationIsStillTheCreate', async () => {
    // Given: a place created and described offline, never pushed (its pending row has baseVersion null)
    const id = await createPlace(db, 'Garage', NOW)
    await describePlace(db, id, 'DESCRIBED', edited(lbBar), NOW, 0)
    // When: the barbell is removed before the create ever reached the server
    await describePlace(db, id, 'DESCRIBED', [], LATER, 0, [rmBar])
    // Then: the server refuses removals on create, and there is nothing stored to remove anyway
    const row = await db.outbox.get(['PLACE', id])
    expect(row?.baseVersion).toBeNull()
    expect(row?.payload).not.toHaveProperty('removeNativeEquipment')
    expect((row?.payload as Record<string, unknown>).equipment).toEqual([])
  })

  it('should_queueOnlyTheExplicitRemoval_and_dropItFromTheMirror', async () => {
    await seed([lbBar, lbDb])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    expect(await payload()).toMatchObject({ nativeEquipmentVersion: 1, removeNativeEquipment: [rmBar], equipment: [lbDb] })
    expect((await db.places.get('p1'))?.data.equipment).toEqual([lbDb])
  })

  it('should_keepRemovalCommandsOutOfTheMirrorData', async () => {
    await seed([lbBar])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    const data = (await db.places.get('p1'))?.data ?? {}
    expect(data).not.toHaveProperty('removeNativeEquipment')
    expect(data).not.toHaveProperty('nativeEquipmentVersion')
  })

  it('should_keepNativeEntriesAndQueueNoRemoval_when_theEditorOmitsThem', async () => {
    await seed([lbBar, kgNative])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3)
    expect((await payload()).removeNativeEquipment ?? []).toEqual([])
    expect((await db.places.get('p1'))?.data.equipment).toEqual([lbBar, kgNative])
  })

  it('should_notDeleteAnEntryThePullAddedAfterTheEditorLoaded', async () => {
    await seed([lbBar, lbDb]) // lbDb arrived by pull; editor baseline only knew lbBar
    await describePlace(db, 'p1', 'DESCRIBED', edited(lbBar), LATER, 3)
    expect((await payload()).removeNativeEquipment ?? []).toEqual([])
    expect((await db.places.get('p1'))?.data.equipment).toEqual([expect.objectContaining(lbBar), lbDb])
  })

  it('should_retainPendingRemoval_when_renamingOrArchivingAfterwards', async () => {
    await seed([lbBar, lbDb])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    await renamePlace(db, 'p1', 'North', LATER, 3)
    expect(await payload()).toMatchObject({ name: 'North', removeNativeEquipment: [rmBar], nativeEquipmentVersion: 1 })
    await archivePlace(db, 'p1', LATER, 3)
    expect(await payload()).toMatchObject({ archived: true, removeNativeEquipment: [rmBar], equipment: [lbDb] })
  })

  it('should_keepFirstRemoval_when_anotherKindIsRemovedLater', async () => {
    await seed([lbBar, lbDb])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [{ kind: 'FIXED_DUMBBELL', unit: 'lb' }])
    expect((await payload()).removeNativeEquipment).toEqual([rmBar, { kind: 'FIXED_DUMBBELL', unit: 'lb' }])
  })

  it('should_keepFirstRemoval_when_anotherKindIsEdited', async () => {
    await seed([lbBar, lbDb])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    await describePlace(db, 'p1', 'DESCRIBED', edited({ ...lbDb, implementCount: 4 }), LATER, 3)
    expect((await payload()).removeNativeEquipment).toEqual([rmBar])
    expect((await db.outbox.get(['PLACE', 'p1']))?.baseVersion).toBe(3)
  })

  it('should_cancelTheRemoval_when_theSameKeyIsReadded', async () => {
    await seed([lbBar])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    await describePlace(db, 'p1', 'DESCRIBED', edited(lbBar), LATER, 3)
    expect((await payload()).removeNativeEquipment ?? []).toEqual([])
    expect((await payload()).equipment).toEqual([expect.objectContaining(lbBar)])
  })

  it('should_dropAnIncomingKeyFromRemovals_when_bothAreGiven', async () => {
    await seed([lbBar])
    await describePlace(db, 'p1', 'DESCRIBED', edited(lbBar), LATER, 3, [rmBar])
    expect((await payload()).removeNativeEquipment ?? []).toEqual([])
    expect((await payload()).equipment).toEqual([expect.objectContaining(lbBar)])
  })

  it('should_survivePersistedOutbox_when_theDbIsReopened', async () => {
    const name = `reload-${crypto.randomUUID()}`
    const first = new RepriseDb(name)
    await first.open()
    await first.places.put({
      id: 'p1', version: 3, updatedAt: NOW, deletedAt: null, clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false, mode: 'DESCRIBED', equipment: [lbBar] },
    })
    await describePlace(first, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    first.close()
    const second = new RepriseDb(name)
    await second.open()
    await renamePlace(second, 'p1', 'North', LATER, 3)
    expect((await second.outbox.get(['PLACE', 'p1']))?.payload).toMatchObject({ removeNativeEquipment: [rmBar] })
  })

  it('should_queueMarkerButNoRemovals_when_creatingAndDescribingOffline', async () => {
    const id = await createPlace(db, 'New', NOW)
    await describePlace(db, id, 'DESCRIBED', edited(lbBar), LATER, 0)
    const queued = await db.outbox.get(['PLACE', id])
    expect(queued?.baseVersion).toBeNull()
    expect(queued?.payload).toMatchObject({ nativeEquipmentVersion: 1 })
    expect((queued?.payload as Record<string, unknown>).removeNativeEquipment ?? []).toEqual([])
  })

  it('should_preserveRawUnknownEntries_when_renamingArchivingAndSaving', async () => {
    await seed([lbBar, future])
    await renamePlace(db, 'p1', 'North', LATER, 3)
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    await archivePlace(db, 'p1', LATER, 3)
    expect((await payload()).equipment).toEqual([future])
    expect((await db.places.get('p1'))?.data.equipment).toEqual([future])
  })

  it('should_beDescribed_when_aCarriedEntryRemains_despiteInferredRequest', async () => {
    await seed([kgNative], 'INFERRED')
    await describePlace(db, 'p1', 'INFERRED', [], LATER, 3)
    expect((await db.places.get('p1'))?.data.mode).toBe('DESCRIBED')
    expect((await payload()).mode).toBe('DESCRIBED')
  })

  it('should_beInferred_when_theMergedListIsEmpty', async () => {
    await seed([lbBar])
    await describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])
    expect((await db.places.get('p1'))?.data.mode).toBe('INFERRED')
    expect((await payload()).mode).toBe('INFERRED')
  })

  it('should_changeNeitherMirrorNorOutbox_when_theWriteFails', async () => {
    await seed([lbBar, lbDb])
    vi.mocked(enqueue).mockRejectedValueOnce(new Error('outbox unavailable'))
    await expect(describePlace(db, 'p1', 'DESCRIBED', [], LATER, 3, [rmBar])).rejects.toThrow('outbox unavailable')
    expect((await db.places.get('p1'))?.data.equipment).toEqual([lbBar, lbDb])
    expect(await db.outbox.get(['PLACE', 'p1'])).toBeUndefined()
  })
})
