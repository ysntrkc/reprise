import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { composeEntry, type SessionRowData } from './fromSession'
import { planRoutineUpdate, routineChangedSince } from './updateFromSession'

const BENCH = 'e-bench'
const DIPS = 'e-dips'
const FLY = 'e-fly'
const ROW = 'e-row'

const counter = () => {
  let n = 0
  return () => `new-${++n}`
}

type Entry = Record<string, unknown>

const working = (reps: number, restSeconds = 90) => ({ setType: 'WORKING', reps, restSeconds, completed: true })
const warmup = { setType: 'WARMUP', reps: 12, restSeconds: 60, completed: true }

function routineEntry(id: string, exerciseId: string, orderIndex: number, extra: Entry = {}): Entry {
  return { id, exerciseId, orderIndex, kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: '8-12', targetRestSeconds: 120, ...extra }
}

function sessionEntry(exerciseId: string | null, orderIndex: number, sets: Entry[], extra: Entry = {}): Entry {
  return { id: `s-${orderIndex}`, exerciseId: exerciseId ?? undefined, orderIndex, kind: 'STRENGTH', bodyweight: false, sets, ...extra }
}

const routineOf = (exercises: Entry[], extra: Entry = {}): Entry => ({ id: 'r1', name: 'Push A', version: 4, exercises, ...extra })
const sessionOf = (exercises: Entry[], extra: Entry = {}): SessionRowData =>
  ({ id: 's1', status: 'COMPLETED', performedOn: '2026-10-09', routineId: 'r1', exercises, ...extra })

const three = [working(10), working(10), working(9)]

describe('planRoutineUpdate', () => {
  it('should_reportUnchanged_when_sessionFollowedRoutine', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0), routineEntry('b', DIPS, 1)])
    const session = sessionOf([sessionEntry(BENCH, 0, three), sessionEntry(DIPS, 1, three)])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.unchanged).toBe(true)
    expect(plan.empty).toBe(false)
    expect(plan.changes).toEqual({})
    expect(plan.removed).toEqual([])
    expect(plan.draft.exercises.map((e) => e.id)).toEqual(['a', 'b'])
  })

  it('should_writeSessionSetCount_when_routineHadTargetSets', () => {
    // Given: a warm-up and four working sets
    const routine = routineOf([routineEntry('a', BENCH, 0)])
    const session = sessionOf([sessionEntry(BENCH, 0, [warmup, ...three, { ...working(8), completed: false }])])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises[0]?.targetSets).toBe(4)
    expect(plan.changes.a).toEqual({ added: false, setsFrom: 3, setsTo: 4 })
    expect(plan.unchanged).toBe(false)
  })

  it('should_resizePerSetTargets_when_theWorkingSetCountChanges', () => {
    const routine = routineOf([routineEntry('a', BENCH, 0, {
      targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, 80], targetReps: undefined, targetWeightKg: undefined,
    })])

    const grown = planRoutineUpdate(routine, sessionOf([sessionEntry(BENCH, 0, [...three, working(8)])]), counter())
    expect(grown.draft.exercises[0]).toMatchObject({
      targetSets: 4, targetSetReps: ['12', '10', '8', '8'], targetSetWeightsKg: [60, null, 80, 80],
    })

    const shrunk = planRoutineUpdate(routine, sessionOf([sessionEntry(BENCH, 0, [working(10), working(9)])]), counter())
    expect(shrunk.draft.exercises[0]).toMatchObject({
      targetSets: 2, targetSetReps: ['12', '10'], targetSetWeightsKg: [60, null],
    })
  })

  it('should_keepNoTargetSets_when_routineHadNone', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0, { targetSets: undefined })])
    const session = sessionOf([sessionEntry(BENCH, 0, [...three, working(8)])])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect('targetSets' in plan.draft.exercises[0]!).toBe(false)
    expect(plan.unchanged).toBe(true)
  })

  it('should_keepRoutineCount_when_sessionEntryHasNoWorkingSets', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0)])
    const session = sessionOf([sessionEntry(BENCH, 0, [warmup])])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises[0]?.targetSets).toBe(3)
    expect(plan.unchanged).toBe(true)
  })

  it('should_keepPlanFields_when_sessionTargetsDiffer', () => {
    // Given: a progression-prescribed session with frozen targets of its own
    const routine = routineOf([routineEntry('a', BENCH, 0, {
      targetDurationSeconds: 45, targetWeightKg: 60, note: 'Pause on the chest', bodyweight: false,
    })])
    const session = sessionOf([sessionEntry(BENCH, 0, [working(9, 60), working(9, 60), working(8, 60)], {
      targetReps: 9, targetWeightKg: 100, targetRestSeconds: 60, note: 'felt heavy', bodyweight: true, kind: 'HOLD',
    })])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises[0]).toEqual({
      id: 'a', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', bodyweight: false, supersetGroup: null,
      targetSets: 3, targetReps: '8-12', targetRestSeconds: 120, targetDurationSeconds: 45, targetWeightKg: 60,
      note: 'Pause on the chest',
    })
  })

  it('should_addEntryFromSession_when_exerciseIsNew', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0)])
    const added = sessionEntry(FLY, 1, [working(15, 60), working(12, 60), working(12, 60)])
    const session = sessionOf([sessionEntry(BENCH, 0, three), added])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises[1]).toEqual({ ...composeEntry(added), id: 'new-1', orderIndex: 1 })
    expect(plan.draft.exercises[1]).toMatchObject({ targetSets: 3, targetSetReps: ['15', '12', '12'], targetRestSeconds: 60 })
    expect(plan.changes['new-1']).toEqual({ added: true })
  })

  it('should_removeEntry_when_sessionDroppedIt', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0), routineEntry('b', DIPS, 1)])
    const session = sessionOf([sessionEntry(BENCH, 0, three)])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises.map((e) => e.id)).toEqual(['a'])
    expect(plan.removed.map((e) => e.id)).toEqual(['b'])
    expect(plan.unchanged).toBe(false)
  })

  it('should_removeAndAdd_when_exerciseSwapped', () => {
    // Given: dips swapped for rows in place
    const routine = routineOf([routineEntry('a', BENCH, 0), routineEntry('b', DIPS, 1)])
    const session = sessionOf([sessionEntry(BENCH, 0, three), sessionEntry(ROW, 1, three)])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises.map((e) => e.exerciseId)).toEqual([BENCH, ROW])
    expect(plan.removed.map((e) => e.id)).toEqual(['b'])
    expect(plan.changes['new-1']).toEqual({ added: true })
  })

  it('should_keepOldAndAddNew_when_swapSplitEntry', () => {
    // Given: one completed dip set stayed on dips, the rest moved to rows
    const routine = routineOf([routineEntry('a', DIPS, 0)])
    const session = sessionOf([sessionEntry(DIPS, 0, [working(10)]), sessionEntry(ROW, 1, [working(10), working(10)])])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises.map((e) => e.id)).toEqual(['a', 'new-1'])
    expect(plan.changes.a).toEqual({ added: false, setsFrom: 3, setsTo: 1 })
  })

  it('should_matchByOccurrence_when_exerciseRepeats', () => {
    // Given: bench twice in the routine, once in the session
    const routine = routineOf([routineEntry('a', BENCH, 0), routineEntry('b', DIPS, 1), routineEntry('c', BENCH, 2)])
    const session = sessionOf([sessionEntry(BENCH, 0, three), sessionEntry(DIPS, 1, three)])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises.map((e) => e.id)).toEqual(['a', 'b'])
    expect(plan.removed.map((e) => e.id)).toEqual(['c'])
  })

  it('should_matchCustomName_when_noExerciseId', () => {
    // Given
    const routine = routineOf([{ id: 'a', customName: 'Sled push', orderIndex: 0, targetSets: 2 },
      { id: 'b', customName: 'Sled pull', orderIndex: 1, targetSets: 2 }])
    const session = sessionOf([sessionEntry(null, 0, [working(1), working(1)], { customName: 'Sled push' })])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises).toEqual([{ id: 'a', exerciseId: null, customName: 'Sled push', orderIndex: 0, supersetGroup: null, targetSets: 2 }])
    expect(plan.removed.map((e) => e.id)).toEqual(['b'])
  })

  it('should_followSessionOrder_when_reordered', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0), routineEntry('b', DIPS, 1)])
    const session = sessionOf([sessionEntry(DIPS, 0, three), sessionEntry(BENCH, 1, three)])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises.map((e) => [e.id, e.orderIndex])).toEqual([['b', 0], ['a', 1]])
    expect(plan.unchanged).toBe(false)
  })

  it('should_takeSessionSupersets_when_groupFormed', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0), routineEntry('b', FLY, 1)])
    const session = sessionOf([sessionEntry(BENCH, 0, three, { supersetGroup: 'g1' }), sessionEntry(FLY, 1, three, { supersetGroup: 'g1' })])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises.map((e) => e.supersetGroup)).toEqual(['g1', 'g1'])
    expect(plan.unchanged).toBe(false)
  })

  it('should_clearLoneSupersetMember_when_partnerRemoved', () => {
    // Given: the routine's superset partner was dropped in the session
    const routine = routineOf([routineEntry('a', BENCH, 0, { supersetGroup: 'g1' }), routineEntry('b', FLY, 1, { supersetGroup: 'g1' })])
    const session = sessionOf([sessionEntry(BENCH, 0, three, { supersetGroup: 'g1' })])
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft.exercises[0]?.supersetGroup).toBeNull()
  })

  it('should_reportUnchanged_when_supersetsMatch', () => {
    // Given
    const routine = routineOf([routineEntry('a', BENCH, 0, { supersetGroup: 'g1' }), routineEntry('b', FLY, 1, { supersetGroup: 'g1' })])
    const session = sessionOf([sessionEntry(BENCH, 0, three, { supersetGroup: 'g1' }), sessionEntry(FLY, 1, three, { supersetGroup: 'g1' })])
    // When / Then
    expect(planRoutineUpdate(routine, session, counter()).unchanged).toBe(true)
  })

  it('should_reportUnchanged_when_theSameSupersetWasRelinkedUnderANewKey', () => {
    // Given: unlinked and relinked in the session, so the pair carries a fresh key
    const routine = routineOf([routineEntry('a', BENCH, 0, { supersetGroup: 'g1' }), routineEntry('b', FLY, 1, { supersetGroup: 'g1' })])
    const session = sessionOf([sessionEntry(BENCH, 0, three, { supersetGroup: 'g2' }), sessionEntry(FLY, 1, three, { supersetGroup: 'g2' })])
    // When / Then: nothing the user could see changed
    expect(planRoutineUpdate(routine, session, counter()).unchanged).toBe(true)
  })

  it('should_keepRoutineFields_when_merging', () => {
    // Given: an archived routine with a place; the session was at another place
    const routine = routineOf([routineEntry('a', BENCH, 0)], { description: 'Heavy day', placeId: 'p1', archived: true, createdAt: 'x' })
    const session = sessionOf([sessionEntry(BENCH, 0, three)], { placeId: 'p2', note: 'Different name' })
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect({ ...plan.draft, exercises: [] }).toEqual({ name: 'Push A', description: 'Heavy day', placeId: 'p1', archived: true, exercises: [] })
  })

  it('should_reportEmpty_when_sessionHasNoExercises', () => {
    // Given
    const plan = planRoutineUpdate(routineOf([routineEntry('a', BENCH, 0)]), sessionOf([]), counter())
    // Then
    expect(plan.empty).toBe(true)
    expect(plan.removed.map((e) => e.id)).toEqual(['a'])
  })

  it('should_treatOmittedNullsAsAbsent_when_dataComesFromSync', () => {
    // Given: keys missing rather than null, as the change feed delivers them
    const routine = { id: 'r1', name: 'Push A', exercises: [{ id: 'a', exerciseId: BENCH, orderIndex: 0 }] }
    const session = { performedOn: '2026-10-09', exercises: [{ exerciseId: BENCH, orderIndex: 0, sets: [working(5)] }] }
    // When
    const plan = planRoutineUpdate(routine, session, counter())
    // Then
    expect(plan.draft).toEqual({ name: 'Push A', exercises: [{ id: 'a', exerciseId: BENCH, orderIndex: 0, supersetGroup: null }] })
    expect(plan.unchanged).toBe(true)
  })
})

describe('routineChangedSince', () => {
  const session = sessionOf([], { startedAt: '2026-10-09T17:00:00Z', completedAt: '2026-10-09T18:00:00Z' })

  it('should_beTrue_when_serverUpdateIsLater', () => {
    expect(routineChangedSince({ updatedAt: '2026-10-09T17:30:00Z', clientUpdatedAt: null }, session)).toBe(true)
  })

  it('should_beTrue_when_clientUpdateIsLater', () => {
    expect(routineChangedSince({ updatedAt: '2026-10-08T10:00:00Z', clientUpdatedAt: '2026-10-09T17:01:00Z' }, session)).toBe(true)
  })

  it('should_beFalse_when_bothAreEarlier', () => {
    expect(routineChangedSince({ updatedAt: '2026-10-08T10:00:00Z', clientUpdatedAt: '2026-10-08T10:00:00Z' }, session)).toBe(false)
  })

  it('should_fallBackToCompletedAt_when_sessionNeverStarted', () => {
    const logged = sessionOf([], { completedAt: '2026-10-09T18:00:00Z' })
    expect(routineChangedSince({ updatedAt: '2026-10-09T17:30:00Z', clientUpdatedAt: null }, logged)).toBe(false)
  })

  it('should_beFalse_when_sessionHasNoTimes', () => {
    expect(routineChangedSince({ updatedAt: '2026-10-09T17:30:00Z', clientUpdatedAt: null }, sessionOf([]))).toBe(false)
  })
})

describe('contract/routine-update-from-session.json', () => {
  const url = new URL('../../../../contract/routine-update-from-session.json', import.meta.url)
  const path = url.protocol === 'file:' ? fileURLToPath(url) : url.pathname.replace(/^\/@fs/, '')
  const cases = JSON.parse(readFileSync(path, 'utf-8')) as {
    planRoutineUpdate: { name: string; args: [Entry, SessionRowData]; ids: string[]; expected: unknown }[]
    routineChangedSince: { name: string; args: Parameters<typeof routineChangedSince>; expected: boolean }[]
  }

  it.each(cases.planRoutineUpdate)('should_matchTheUpdate_when_$name', (c) => {
    // Given
    const ids = c.ids.values()
    // When
    const actual = planRoutineUpdate(...c.args, () => ids.next().value!)
    // Then
    expect(actual).toEqual(c.expected)
    expect(ids.next().done).toBe(true)
  })

  it.each(cases.routineChangedSince)('should_matchTheWarning_when_$name', (c) => {
    // Given / When
    const actual = routineChangedSince(...c.args)
    // Then
    expect(actual).toBe(c.expected)
  })
})
