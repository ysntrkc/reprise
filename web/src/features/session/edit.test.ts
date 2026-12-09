import { describe, expect, it } from 'vitest'
import { addWarmups, addExercise, fromChoice, afterLog, firstCurrent, liveSetIndex, moveBlock, removeExercise, removeSet, swapExercise } from './edit'
import { groupAdjacent } from '../../lib/supersets'
import type { SessionDraft, SessionExerciseDraft, SetDraft } from './types'

const set = (id: string, completed = false): SetDraft => ({
  id, completed, setIndex: 8, setType: 'WORKING', reps: 8, repsLabel: null, weightKg: 60,
  perSide: false, durationSeconds: 30, distanceKm: null, rpm: null, rir: null, rpe: null,
  restSeconds: null, note: null,
})
const exercise = (id: string, orderIndex: number, sets = [set(`${id}-s`)], supersetGroup: string | null = null): SessionExerciseDraft => ({
  id, orderIndex, sets, supersetGroup, exerciseId: id, customName: null, kind: 'STRENGTH',
  bodyweight: false, targetSets: 2, targetReps: 8, targetSetReps: null, targetWeightKg: 60,
  targetDurationSeconds: 30, targetRestSeconds: 90, note: null,
})
const draft = (exercises: SessionExerciseDraft[]): SessionDraft => ({
  exercises, performedOn: '2026-10-09', placeId: null, status: 'DRAFT', startedAt: null,
  completedAt: null, durationSeconds: null, perceivedEffort: null, note: null, routineId: null,
})

describe('session edits', () => {
  it('should_addDenseBlankEntryFromChoice_withoutChangingExistingDraft', () => {
    const original = draft([exercise('b', 1), exercise('a', 0)])
    const choice = { kind: 'catalogue' as const, exerciseId: 'hold', name: 'Hang', defaultKind: 'HOLD' as const }
    expect(fromChoice(choice)).toEqual({ exerciseId: 'hold', customName: null, kind: 'HOLD', bodyweight: false })
    const result = addExercise(original, choice, () => 'new')
    expect(result.current).toBe('new')
    expect(result.draft.exercises.map((e) => [e.id, e.orderIndex])).toEqual([['a', 0], ['b', 1], ['new', 2]])
    expect(result.draft.exercises[2]).toMatchObject({ ...fromChoice(choice), sets: [], supersetGroup: null, targetSets: null, targetReps: null, targetSetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null, note: null })
    expect(fromChoice({ kind: 'custom', customName: 'Carry' })).toEqual({ exerciseId: null, customName: 'Carry', kind: 'STRENGTH', bodyweight: false })
    expect(original.exercises.map((e) => e.id)).toEqual(['b', 'a'])
  })

  it('should_keepTargetSetReps_when_swappingAnExercise', () => {
    const original = draft([{ ...exercise('a', 0), targetSetReps: ['12', '10', '8'] }])
    const choice = { kind: 'catalogue' as const, exerciseId: 'bench', name: 'Bench', defaultKind: 'STRENGTH' as const }
    const result = swapExercise(original, 'a', choice, () => 'new')
    expect(result.draft.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])
  })

  it('should_dropTargetSetReps_when_swappingToAHoldExercise', () => {
    // given: a pyramid entry, and a plank as the replacement (per-set reps are STRENGTH only)
    const original = draft([{ ...exercise('a', 0), targetSetReps: ['12', '10', '8'] }])
    const choice = { kind: 'catalogue' as const, exerciseId: 'plank', name: 'Plank', defaultKind: 'HOLD' as const }

    // when
    const result = swapExercise(original, 'a', choice, () => 'new')

    // then
    expect(result.draft.exercises[0]).toMatchObject({ kind: 'HOLD', targetSetReps: null })
  })

  it('should_resetBodyweightAndKind_when_swappingForCatalogueOrCustom', () => {
    const original = draft([{ ...exercise('a', 0), bodyweight: true, kind: 'HOLD' }])
    for (const choice of [{ kind: 'catalogue' as const, exerciseId: 'bench', name: 'Bench', defaultKind: 'STRENGTH' as const }, { kind: 'custom' as const, customName: 'Bench' }]) {
      expect(swapExercise(original, 'a', choice, () => 'new').draft.exercises[0]).toMatchObject({ bodyweight: false, kind: 'STRENGTH' })
    }
    expect(original.exercises[0]!.bodyweight).toBe(true)
  })

  it.each(['a', 'b'])('should_keepPairSizeAndCompletedEntryBeforeGroup_when_swappingLoggedMember%s', (id) => {
    const original = draft([exercise('a', 0, [set('a-done', true), set('a-todo')], 'g'), exercise('b', 1, [set('b-done', true), set('b-todo')], 'g')])
    const ids = ['new', 'new-set']
    const result = swapExercise(original, id, { kind: 'custom', customName: 'Replacement' }, () => ids.shift()!)
    expect(result.draft.exercises.map((e) => [e.id, e.supersetGroup])).toEqual(id === 'a' ? [['a', null], ['new', 'g'], ['b', 'g']] : [['b', null], ['a', 'g'], ['new', 'g']])
    expect(result.draft.exercises[0]!.sets).toEqual([{ ...original.exercises.find((e) => e.id === id)!.sets[0], setIndex: 0 }])
    expect(result.draft.exercises.map((e) => e.orderIndex)).toEqual([0, 1, 2])
  })

  it('should_findTheLiveSetAndCurrentInOrder_when_someSetsAreDone', () => {
    // Given / When / Then
    const a = exercise('a', 0, [set('a0', true), set('a1')])
    expect(liveSetIndex(a)).toBe(1)
    expect(liveSetIndex(exercise('done', 0, [set('s', true)]))).toBeNull()
    expect(firstCurrent(draft([exercise('b', 1), a]))).toBe('a')
    expect(firstCurrent(draft([exercise('b', 1, []), exercise('a', 0, [])]))).toBe('a')
    expect(firstCurrent(draft([]))).toBeNull()
  })

  it('should_rotateWithoutRest_thenRestBetweenRounds_when_loggingASuperset', () => {
    // Given a just-logged member, then a just-logged last member
    const a = exercise('a', 0, [set('a0', true), set('a1')], 'g')
    const b = exercise('b', 1, [set('b0')], 'g')
    // When / Then
    expect(afterLog(draft([a, b]), 'a')).toEqual({ current: 'b', rest: 'none' })
    expect(afterLog(draft([a, { ...b, sets: [set('b0', true)] }]), 'b')).toEqual({ current: 'a', rest: 'sets' })
  })

  it('should_skipFinishedMembersAndUnits_when_advancingAfterLog', () => {
    // Given / When / Then
    const a = exercise('a', 0, [set('a', true)], 'g')
    const b = exercise('b', 1, [set('b', true)], 'g')
    const c = exercise('c', 2, [])
    const d = exercise('d', 3)
    expect(afterLog(draft([a, b, c, d]), 'a')).toEqual({ current: 'd', rest: 'units' })
    expect(afterLog(draft([a, b]), 'b')).toEqual({ current: null, rest: 'done' })
    expect(afterLog(draft([d]), 'd')).toEqual({ current: 'd', rest: 'sets' })
  })

  it('should_moveWholeBlocksAndKeepDenseIndices_when_reordering', () => {
    // Given
    const entries = [exercise('a', 0, undefined, 'g'), exercise('b', 1, undefined, 'g'), exercise('c', 2)]
    // When
    const moved = moveBlock(entries, 0, 1)
    // Then
    expect(groupAdjacent(entries).map((block) => block.exercises.length)).toEqual([2, 1])
    expect(moved.map((entry) => entry.id)).toEqual(['c', 'a', 'b'])
    expect(moved.map((entry) => entry.orderIndex)).toEqual([0, 1, 2])
    expect(moved[1]!.supersetGroup).toBe('g')
    expect(entries.map((entry) => entry.id)).toEqual(['a', 'b', 'c'])
    expect(moveBlock(entries, -1, 1)).toEqual(entries)
    expect(moveBlock(entries, 0, 5)).toEqual(entries)
  })

  it('should_notJoinDistinctRuns_when_movingBetweenRepeatedGroupKeys', () => {
    // Given two separate supersets that happen to carry the same key
    const entries = [exercise('a', 0, [], 'g'), exercise('b', 1, [], 'g'), exercise('c', 2), exercise('d', 3, [], 'g'), exercise('e', 4, [], 'g')]
    // When the separator moves to the end / Then the two original blocks stay separate
    const moved = moveBlock(entries, 1, 2)
    expect(groupAdjacent(moved).map((block) => block.exercises.map((e) => e.id))).toEqual([['a', 'b'], ['d', 'e'], ['c']])
  })

  it('should_removeAndRenumberAndClearSingletons_when_removing', () => {
    // Given / When / Then
    const a = exercise('a', 0, [set('s0'), set('s1'), set('s2')], 'g')
    expect(removeSet(a, 's1').sets.map((s) => [s.id, s.setIndex])).toEqual([['s0', 0], ['s2', 1]])
    expect(a.sets).toHaveLength(3)
    const removed = removeExercise([a, exercise('b', 1, undefined, 'g'), exercise('c', 2)], 'a')
    expect(removed.map((e) => [e.id, e.orderIndex, e.supersetGroup])).toEqual([['b', 0, null], ['c', 1, null]])
    expect(moveBlock([exercise('a', 0, [], 'stranded'), exercise('b', 1)], 0, 1)[1]!.supersetGroup).toBeNull()
  })

  it('should_keepIdentityAndTargetsExceptLoad_when_swappingUnloggedExercise', () => {
    // Given / When
    const original = draft([exercise('a', 0)])
    const swapped = swapExercise(original, 'a', { kind: 'catalogue', exerciseId: 'new', name: 'Hold', defaultKind: 'HOLD' }, () => 'minted')
    // Then
    expect(swapped.current).toBe('a')
    expect(swapped.draft.exercises[0]).toMatchObject({ id: 'a', exerciseId: 'new', customName: null, kind: 'HOLD', targetReps: 8, targetWeightKg: null })
    expect(swapped.draft.exercises[0]!.sets[0]).toMatchObject({ id: 'a-s', weightKg: null, reps: 8, durationSeconds: 30, setIndex: 0 })
    expect(original.exercises[0]!.sets[0]!.weightKg).toBe(60)
  })

  it('should_leaveCompletedSetsOnOldEntry_when_swappingPartlyLoggedExercise', () => {
    // Given / When
    const original = draft([exercise('a', 0, [set('done', true), set('todo')], 'g'), exercise('b', 1, undefined, 'g')])
    const ids = ['minted', 'minted-set']
    const swapped = swapExercise(original, 'a', { kind: 'custom', customName: 'New' }, () => ids.shift()!)
    // Then
    expect(swapped.current).toBe('minted')
    expect(swapped.draft.exercises.map((e) => [e.id, e.orderIndex, e.supersetGroup])).toEqual([['a', 0, null], ['minted', 1, 'g'], ['b', 2, 'g']])
    expect(swapped.draft.exercises[0]!.sets).toEqual([{ ...original.exercises[0]!.sets[0], setIndex: 0 }])
    expect(swapped.draft.exercises[1]).toMatchObject({ exerciseId: null, customName: 'New', kind: 'STRENGTH', targetWeightKg: null })
    // A moved set gets a fresh id: the server reconciles set ids per exercise, so reusing 'todo'
    // under a new parent would collide with the row it already stores under 'a'.
    expect(swapped.draft.exercises[1]!.sets[0]).toMatchObject({ id: 'minted-set', completed: false, weightKg: null, setIndex: 0 })
    expect(swapExercise(original, 'missing', { kind: 'custom', customName: 'New' }, () => 'minted').draft).toBe(original)
  })
})

it('should_prependUncompletedWarmupsAndRenumber_withoutChangingWorkingSets', () => {
  const original = exercise('a', 0)
  const result = addWarmups(original, [{ weightKg: 20, reps: 10 }, { weightKg: 30, reps: 5 }], (() => { let id = 0; return () => `warm-${id++}` })())
  expect(result.sets.map(s => [s.id, s.setIndex, s.setType, s.weightKg, s.reps, s.completed])).toEqual([
    ['warm-0', 0, 'WARMUP', 20, 10, false], ['warm-1', 1, 'WARMUP', 30, 5, false], ['a-s', 2, 'WORKING', 60, 8, false],
  ])
  expect(result.sets[0]).toMatchObject({ rir: null, rpe: null, note: null, durationSeconds: null, restSeconds: null })
  expect(original.sets[0]?.setIndex).toBe(8)
})


it.each([false, true])('should_clearTheReplacementCueAndKeepTheSplitCue_when_swappingWithCompletedSets=%s', (completed) => {
  // given
  const old = { ...exercise('a', 0, completed ? [set('done', true), set('todo')] : [set('todo')]), note: 'Brace for this exercise' }
  // when
  const swapped = swapExercise(draft([old]), 'a', { kind: 'custom', customName: 'Replacement' }, () => 'new')
  // then
  expect(swapped.draft.exercises.find(entry => entry.customName === 'Replacement')?.note).toBeNull()
  if (completed) expect(swapped.draft.exercises.find(entry => entry.id === 'a')?.note).toBe(old.note)
  expect(old.note).toBe('Brace for this exercise')
})
