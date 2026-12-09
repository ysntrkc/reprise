import { beforeEach, describe, expect, it } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import { db as sharedDb, RepriseDb } from '../../../db/schema'
import { searchExercises, useExerciseSearch } from './useExerciseSearch'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
  await db.exercises.bulkPut([
    { id: 'x1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Incline Bench Press' } },
    { id: 'x2', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Barbell Squat' } },
    { id: 'x3', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Seated Cable Rows' } },
  ])
})

describe('searchExercises', () => {
  it('should_matchCaseInsensitively_when_theQueryIsPartOfAName', async () => {
    // given / when
    const found = await searchExercises(db, 'bench')

    // then
    expect(found.map((exercise) => exercise.name)).toEqual(['Incline Bench Press'])
  })

  it('should_returnNothing_when_theQueryIsBlank', async () => {
    // given: a picker showing the whole catalogue on an empty box is a list, not a search
    // when / then
    expect(await searchExercises(db, '   ')).toEqual([])
  })

  it('should_listEquipmentAndCombineNameFilter_when_equipmentIsSelected', async () => {
    await db.exercises.update('x2', { data: { name: 'Barbell Squat', equipment: 'barbell' } })
    await db.exercises.update('x3', { data: { name: 'Seated Cable Rows', equipment: 'cable' } })
    expect((await searchExercises(db, '', 'barbell')).map((row) => row.id)).toEqual(['x2'])
    expect(await searchExercises(db, 'rows', 'barbell')).toEqual([])
    expect((await searchExercises(db, '', null)).map((row) => row.id)).toEqual(['x2', 'x1', 'x3'])
  })

  it('should_sortByName_when_severalMatch', async () => {
    // given / when: 'e' is the letter common to all three fixture names — 'Incline Bench Press'
    // contains no 'a', so a query of 'a' (as the brief specified) can never match it and the
    // brief's own expectation of three results would be unreachable.
    const found = await searchExercises(db, 'e')

    // then
    expect(found.map((exercise) => exercise.name)).toEqual(['Barbell Squat', 'Incline Bench Press', 'Seated Cable Rows'])
  })
})

/**
 * `useExerciseSearch` wraps `searchExercises` in `useLiveQuery` over the module-level `db`
 * singleton, so it needs its own coverage: `searchExercises` alone cannot prove the hook reports
 * `undefined` (not `[]`) before the first emission. Task 10 shipped a hook that collapsed those two
 * states, because `useLiveQuery` skips re-rendering when the emitted value equals what it already
 * holds — a hook whose pending default is `[]` would get stuck showing "loading" forever for any
 * query with no matches, since the real, resolved `[]` never differs from the stuck default.
 */
describe('useExerciseSearch', () => {
  beforeEach(async () => {
    await sharedDb.exercises.clear()
    await sharedDb.exercises.put({
      id: 'x1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Barbell Squat' },
    })
  })

  it('should_reportUndefined_when_theReadHasNotResolvedYet', () => {
    // given: nothing awaited yet — the very first render happens before the IndexedDB read settles

    // when
    const { result } = renderHook(() => useExerciseSearch('squat'))

    // then: undefined, not an empty array — a picker must show a spinner here, not "no matches"
    expect(result.current).toBeUndefined()
  })

  it('should_resolveToTheMatchingRows_when_theReadSettles', async () => {
    // given / when
    const { result } = renderHook(() => useExerciseSearch('squat'))

    // then
    await waitFor(() => expect(result.current?.map((exercise) => exercise.id)).toEqual(['x1']))
  })

  it('should_resolveToAnEmptyArray_when_noRowsMatch', async () => {
    // given / when
    const { result } = renderHook(() => useExerciseSearch('nonexistent'))

    // then: resolved-and-empty is reachable and distinct from the pending `undefined` above
    await waitFor(() => expect(result.current).toEqual([]))
  })
  it('should_rereadEquipment_when_theSelectedChipChanges', async () => {
    await sharedDb.exercises.update('x1', { data: { name: 'Barbell Squat', equipment: 'barbell' } })
    const { result, rerender } = renderHook(({ equipment }) => useExerciseSearch('', equipment), {
      initialProps: { equipment: 'barbell' },
    })
    await waitFor(() => expect(result.current?.map((row) => row.id)).toEqual(['x1']))
    rerender({ equipment: 'cable' })
    await waitFor(() => expect(result.current).toEqual([]))
  })

})
