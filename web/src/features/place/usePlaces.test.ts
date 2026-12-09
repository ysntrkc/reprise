import { beforeEach, describe, expect, it } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import { db } from '../../db/schema'
import { usePlaces } from './usePlaces'
import { createPlace } from './writes'

const NOW = '2026-09-08T10:00:00Z'

beforeEach(async () => {
  await db.open()
  await db.places.clear()
  // createPlace writes here too, and a survivor would outlive the test that queued it
  await db.outbox.clear()
})

describe('usePlaces', () => {
  it('should_returnActivePlacesAlphabetically_when_thereAreSeveral', async () => {
    // given
    await db.places.bulkPut([
      // ids chosen so primary-key order and alphabetical order DISAGREE. Dexie returns rows in
      // key order, so a fixture where the two coincide passes with the sort deleted.
      {
        id: 'pA',
        version: 7,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Iron Vault', archived: false },
      },
      {
        id: 'pB',
        version: 3,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Home', archived: false },
      },
    ])

    // when
    const { result } = renderHook(() => usePlaces())

    // then
    await waitFor(() => expect(result.current).toHaveLength(2))
    expect(result.current?.map((place) => place.name)).toEqual(['Home', 'Iron Vault'])
    // `id` and `version` live on the MirroredRow, never inside `data`. Task 12 needs both — the
    // id to address a rename, the version as the baseVersion every writer here demands — so a
    // hook typed `Place[]` has to carry them rather than cast the payload and claim it does.
    expect(result.current?.map((place) => place.id)).toEqual(['pB', 'pA'])
    expect(result.current?.map((place) => place.version)).toEqual([3, 7])
  })

  it('should_showAPlaceTheUserJustCreated_when_itHasNotSyncedYet', async () => {
    // given / when: the only test that joins the writer to the reader. writes.ts argues it needs
    // no runSync because "useLiveQuery shows the place the instant the write commits" — that is a
    // claim about these two files together, and neither file's own tests can check it.
    const id = await createPlace(db, 'Iron Vault', NOW)
    const { result } = renderHook(() => usePlaces())

    // then: visible, and carrying the fields a write path populates on the row rather than in data
    await waitFor(() => expect(result.current).toHaveLength(1))
    expect(result.current?.[0]).toMatchObject({ id, name: 'Iron Vault', archived: false, version: 0 })
  })

  it('should_excludeArchivedPlaces_when_oneIsArchived', async () => {
    // given: Task 12 states archiving is the removal affordance — an archived place is not shown
    await db.places.bulkPut([
      {
        id: 'p1',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Home', archived: false },
      },
      {
        id: 'p2',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Closed Gym', archived: true },
      },
    ])

    // when
    const { result } = renderHook(() => usePlaces())

    // then
    await waitFor(() => expect(result.current).toHaveLength(1))
    expect(result.current?.map((place) => place.name)).toEqual(['Home'])
  })

  it('should_treatARowWithNoArchivedKeyAsActive_when_theRowPredatesTheField', async () => {
    // given: the same reasoning `useRoutines` documents — a row written before the field existed
    // has no key at all, and that row is active
    await db.places.put({
      id: 'p1',
      version: 0,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Home' },
    })

    // when
    const { result } = renderHook(() => usePlaces())

    // then: present, and normalised to a real `false` rather than passed through as undefined —
    // `Place.archived` is declared `boolean`, and a passthrough satisfies the length assertion
    await waitFor(() => expect(result.current).toHaveLength(1))
    expect(result.current?.[0]?.archived).toBe(false)
  })

  it('should_excludeARowWithANonNullDeletedAt_when_oneIsPresent', async () => {
    // given: defensive — no write in this codebase produces this today, but a future
    // server-driven tombstone must not render
    await db.places.bulkPut([
      {
        id: 'p1',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Home', archived: false },
      },
      {
        id: 'p2',
        version: 0,
        updatedAt: NOW,
        deletedAt: NOW,
        clientUpdatedAt: NOW,
        data: { name: 'Gone', archived: false },
      },
    ])

    // when
    const { result } = renderHook(() => usePlaces())

    // then
    await waitFor(() => expect(result.current).toHaveLength(1))
    expect(result.current?.map((place) => place.name)).toEqual(['Home'])
  })

  it('should_returnAnEmptyList_when_noPlacesExist', async () => {
    // when
    const { result } = renderHook(() => usePlaces())

    // then
    await waitFor(() => expect(result.current).toEqual([]))
  })

  it('should_returnArchivedPlacesLast_when_includeArchivedIsTrue', async () => {
    // given: matching `useRoutines`' established shape — archived last, then by name — and ids
    // chosen so primary-key order disagrees with both alphabetical and archived-last order
    await db.places.bulkPut([
      {
        id: 'pZ',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Aardvark Gym', archived: true },
      },
      {
        id: 'pA',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Iron Vault', archived: false },
      },
      {
        id: 'pM',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Home', archived: false },
      },
    ])

    // when
    const { result } = renderHook(() => usePlaces(true))

    // then: active places alphabetically, archived ones after them regardless of name
    await waitFor(() => expect(result.current).toHaveLength(3))
    expect(result.current?.map((place) => place.name)).toEqual(['Home', 'Iron Vault', 'Aardvark Gym'])
    expect(result.current?.map((place) => place.archived)).toEqual([false, false, true])
  })

  it('should_defaultToActiveOnly_when_includeArchivedIsOmitted', async () => {
    // given: the default-parameter form of the excludeArchived test above — same guarantee,
    // called the way most call sites call it
    await db.places.bulkPut([
      {
        id: 'p1',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Home', archived: false },
      },
      {
        id: 'p2',
        version: 0,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: NOW,
        data: { name: 'Old Gym', archived: true },
      },
    ])

    // when
    const { result } = renderHook(() => usePlaces())

    // then
    await waitFor(() => expect(result.current).toHaveLength(1))
    expect(result.current?.map((place) => place.name)).toEqual(['Home'])
  })
})
