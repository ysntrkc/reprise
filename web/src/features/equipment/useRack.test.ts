import { beforeEach, describe, expect, it } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import { db } from '../../db/schema'
import type { ExerciseKey } from './inference'
import { useRack, useRackSelection } from './useRack'
import { useRackEntry } from './useRack'

const NOW = '2026-09-08T10:00:00Z'

/** A `gym` place, described with the given rack entries. */
const placeRow = (equipment: unknown[]) => ({
  id: 'gym',
  version: 0,
  updatedAt: NOW,
  deletedAt: null,
  clientUpdatedAt: NOW,
  data: { name: 'Gym', archived: false, mode: 'DESCRIBED', equipment },
})

const barbellEntry = { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1 }
const loadableDumbbellEntry = {
  kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2,
  plates: [{ sizeKg: 2, count: 4 }],
}

/** A mirrored catalogue exercise row with the given free-exercise-db equipment string. */
const exerciseRow = (id: string, equipment: string | null) => ({
  id,
  version: 0,
  updatedAt: NOW,
  deletedAt: null,
  clientUpdatedAt: null,
  data: { name: 'Some exercise', equipment },
})

beforeEach(async () => {
  await db.open()
  await db.places.clear()
  await db.exercises.clear()
})

describe('useRackEntry', () => {
  it('should_selectTheEntryMatchingTheExercisesEquipment_when_thePlaceDescribesSeveralKinds', async () => {
    // given: the case Task 13 made ordinary — a fully described gym, and a dumbbell exercise
    await db.places.put(placeRow([barbellEntry, loadableDumbbellEntry]))
    await db.exercises.put(exerciseRow('curl', 'dumbbell'))

    // when
    const { result } = renderHook(() => useRackEntry('gym', { exerciseId: 'curl' }))

    // then: the dumbbell entry, not the only entry that happened to exist before this task
    await waitFor(() => expect(result.current).not.toBeNull())
    expect(result.current?.kind).toBe('LOADABLE_DUMBBELL')
  })

  it('should_returnNull_when_theExercisesEquipmentMatchesNoEntryInTheRack', async () => {
    // given: a gym describing BOTH a barbell and loadable dumbbells — deliberately more than one
    // entry, so "no opinion" (the fallback rule) is itself null and cannot be confused with a
    // genuine match. A matching bench-press exercise and a mismatched cable exercise.
    await db.places.put(placeRow([barbellEntry, loadableDumbbellEntry]))
    await db.exercises.put(exerciseRow('bench-press', 'barbell'))
    await db.exercises.put(exerciseRow('cable-fly', 'cable'))

    // when: rendered first against the matching exercise
    const { result, rerender } = renderHook(
      ({ exerciseKey }: { exerciseKey: ExerciseKey }) => useRackEntry('gym', exerciseKey),
      { initialProps: { exerciseKey: { exerciseId: 'bench-press' } } },
    )

    // then: settles on the matching entry. With two entries in the rack this can ONLY happen once
    // both live queries have actually resolved and the equipment genuinely matched — the
    // no-opinion fallback for a still-loading or unmatched read is null here, never an entry — so
    // this is not the hook's initial pre-query state passing by coincidence.
    await waitFor(() => expect(result.current?.kind).toBe('BARBELL'))

    // when: switched to the mismatched cable exercise. Before this task a single-entry rack
    // wrongly lent its ladder to every exercise logged there, including cable work; here the
    // exercise's own equipment now genuinely rules the barbell entry out.
    rerender({ exerciseKey: { exerciseId: 'cable-fly' } })

    // then: a real transition away from the known non-null value above, not the loading default
    await waitFor(() => expect(result.current).toBeNull())
  })

  it('should_fallBackToTheSingleEntryRule_when_theExerciseKeyIsCustom', async () => {
    // given: a custom exercise has no catalogue row, so there is nothing to match its equipment
    // against — preserving the old rule here is what keeps this task from regressing screen 06/07.
    await db.places.put(placeRow([barbellEntry]))

    // when
    const { result } = renderHook(() => useRackEntry('gym', { customName: 'My drill' }))

    // then
    await waitFor(() => expect(result.current).not.toBeNull())
    expect(result.current?.kind).toBe('BARBELL')
  })

  it('should_returnNull_when_aCustomExerciseMeetsAMultiEntryRack', async () => {
    // given: a single-entry rack a customName key can unambiguously fall back to
    await db.places.put(placeRow([barbellEntry]))
    const { result } = renderHook(() => useRackEntry('gym', { customName: 'My drill' }))

    // then: settles on the fallback entry first — proves the place query has actually resolved,
    // not that the hook is still sitting on its initial pre-query null
    await waitFor(() => expect(result.current?.kind).toBe('BARBELL'))

    // when: the place is now described with two kinds of equipment via the SAME live-queried row
    // — no equipment to match on (customName has no catalogue row) and now more than one entry,
    // so the fallback rule itself must refuse to guess
    await db.places.put(placeRow([barbellEntry, loadableDumbbellEntry]))

    // then: a real transition away from the known non-null value above
    await waitFor(() => expect(result.current).toBeNull())
  })

  it('should_returnNull_when_thePlaceIsInferredEvenWithPopulatedEquipment', async () => {
    // given: Finding 4 (final review round) — every `placeRow` fixture in this file hardcodes
    // `mode: 'DESCRIBED'`, so `placeRow.data.mode !== 'DESCRIBED'` could be replaced with `false`
    // and nothing here would notice. The server accepts `INFERRED` alongside a populated
    // `equipment` field (a stale payload from before a place was switched back to inferred, or a
    // future write path), and that must not silently govern the chips — only a place the user has
    // actually described should.
    await db.places.put(placeRow([barbellEntry]))
    const { result } = renderHook(() => useRackEntry('gym', { customName: 'My drill' }))

    // then: settles on the fallback entry first — proves the place query has actually resolved,
    // not that the hook is still sitting on its initial pre-query null (the exact trap this task's
    // own review calls out: asserting a loading state rather than the hook's actual answer)
    await waitFor(() => expect(result.current?.kind).toBe('BARBELL'))

    // when: the SAME rack is now described on a place whose mode has reverted to inferred
    await db.places.put({
      id: 'gym', version: 0, updatedAt: NOW, deletedAt: null, clientUpdatedAt: NOW,
      data: { name: 'Gym', archived: false, mode: 'INFERRED', equipment: [barbellEntry] },
    })

    // then: a real transition away from the known non-null value above — an inferred place has no
    // described rack, regardless of what `equipment` still holds
    await waitFor(() => expect(result.current).toBeNull())
  })

  it('should_fallBackToTheSingleEntryRule_when_theExerciseRowHasNotSyncedToThisDevice', async () => {
    // given: an exerciseId key whose catalogue row this device has not pulled yet — treated the
    // same as "no opinion", not as a non-match
    await db.places.put(placeRow([barbellEntry]))

    // when
    const { result } = renderHook(() => useRackEntry('gym', { exerciseId: 'not-synced-yet' }))

    // then
    await waitFor(() => expect(result.current).not.toBeNull())
    expect(result.current?.kind).toBe('BARBELL')
  })
})

describe('useRackEntry with a pound rack (sub-project 46b)', () => {
  const lbBarbell = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
    plates: [{ size: 45, count: 2 }] }

  it('should_selectAValidLbEntry_when_itIsTheOnlyBarbell', async () => {
    await db.places.put(placeRow([lbBarbell]))
    await db.exercises.put(exerciseRow('bench', 'barbell'))

    const { result } = renderHook(() => useRackEntry('gym', { exerciseId: 'bench' }))

    await waitFor(() => expect(result.current).toMatchObject({ kind: 'BARBELL', unit: 'lb', base: 45 }))
  })

  it('should_refuse_when_aMalformedPoundBarbellSitsBesideAKgOne', async () => {
    await db.places.put(placeRow([barbellEntry, { ...lbBarbell, base: 45.05 }]))
    await db.exercises.put(exerciseRow('bench', 'barbell'))

    const { result } = renderHook(() => useRackEntry('gym', { exerciseId: 'bench' }))

    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(result.current).toBeNull()
  })
})


describe('useRackSelection ambiguity (sub-project 46b task 13)', () => {
  const lb = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1, plates: [{ size: 45, count: 2 }] }

  it('should_reportTheAmbiguousKind_when_aKgAndAnLbBarbellAreDescribed', async () => {
    await db.places.put(placeRow([barbellEntry, lb]))
    await db.exercises.put(exerciseRow('bench', 'barbell'))
    const { result } = renderHook(() => useRackSelection('gym', { exerciseId: 'bench' }))
    await waitFor(() => expect(result.current.ambiguousKind).toBe('BARBELL'))
    expect(result.current.rack).toBeNull()
  })

  it('should_reportTheAmbiguousKind_when_anUnreadBarbellSitsBesideAReadableLbOne', async () => {
    await db.places.put(placeRow([lb, { kind: 'BARBELL', mode: 'COUNT', baseKg: 'bad', implementCount: 1 }]))
    await db.exercises.put(exerciseRow('bench', 'barbell'))
    const { result } = renderHook(() => useRackSelection('gym', { exerciseId: 'bench' }))
    await waitFor(() => expect(result.current.ambiguousKind).toBe('BARBELL'))
  })

  it('should_reportNoAmbiguity_when_noRackIsDescribed', async () => {
    await db.places.put({ ...placeRow([]), data: { name: 'Gym', archived: false, mode: 'INFERRED' } })
    await db.exercises.put(exerciseRow('bench', 'barbell'))
    const { result } = renderHook(() => useRackSelection('gym', { exerciseId: 'bench' }))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(result.current).toEqual({ rack: null, ambiguousKind: null })
  })

  it('should_exposeTheAmbiguityAndNoChips_when_useRackRunsOnAnAmbiguousPlace', async () => {
    await db.places.put(placeRow([barbellEntry, lb]))
    await db.exercises.put(exerciseRow('bench', 'barbell'))
    const { result } = renderHook(() => useRack('s1', 'gym', { exerciseId: 'bench' }, null))
    await waitFor(() => expect(result.current.ambiguousKind).toBe('BARBELL'))
    expect(result.current.rack).toBeNull()
  })
})
