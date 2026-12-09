import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import type { components } from '../api/types.js'
import { composeSetEdit, setEditProblems, type ReplaceSetBody } from './setEdit.js'
import type { SetEditArgs } from './setEditSchemas.js'

type Session = components['schemas']['WorkoutSessionResponse']

const S = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e01'
const NEW = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4eff'
const NOW = Date.parse('2026-10-02T10:00:00Z')

const session = (): Session => ({
  id: S, routineId: 'r1', performedOn: '2026-09-28', status: 'COMPLETED', startedAt: '2026-09-28T08:00:00Z',
  completedAt: '2026-09-28T09:15:30.123456Z', durationSeconds: 4530, perceivedEffort: 7, version: 7, updatedAt: '2026-09-28T09:16:00Z',
  exercises: [
    {
      id: 'x2', customName: 'Row', orderIndex: 1, kind: 'STRENGTH', targetSets: 1,
      sets: [{ id: 'r1s', setIndex: 0, setType: 'WORKING', reps: 10, weightKg: 60, completed: true }],
    },
    {
      id: 'x1', exerciseId: 'cat-1', customName: 'Bench', orderIndex: 0, kind: 'STRENGTH', supersetGroup: 'A', bodyweight: false,
      targetSets: 3, targetReps: 8, targetWeightKg: 80, targetRestSeconds: 120, note: 'pause',
      sets: [
        { id: 's3', setIndex: 2, setType: 'DROP', reps: 12, weightKg: 60, completed: true },
        { id: 's1', setIndex: 0, setType: 'WARMUP', reps: 5, repsLabel: 'AMRAP', weightKg: 40, perSide: true, rir: 2, restSeconds: 60, completed: true, note: 'easy' },
        { id: 's2', setIndex: 1, setType: 'WORKING', reps: 8, weightKg: 80, rpe: 8.5, completed: false, durationSeconds: 30, distanceKm: 1.5, rpm: 90 },
      ],
    },
  ],
})

const base = { sessionId: S, dryRun: true }
const compose = (args: Omit<SetEditArgs, 'sessionId' | 'dryRun'>, s: Session = session()) =>
  composeSetEdit({ session: s, args: { ...base, ...args }, newId: () => NEW, now: () => NOW })

describe('setEditProblems', () => {
  it('should_listEveryBadPosition_when_exercisesOrSetsDoNotExist', () => {
    // Given / When
    const p = setEditProblems(session(), { ...base, changeSets: [{ exercise: 3, set: 1, reps: 5 }], removeSets: [{ exercise: 1, set: 4 }], addSets: [{ exercise: 9, reps: 5 }] })
    // Then
    expect(p.join(' ')).toContain('Exercise #3 does not exist')
    expect(p.join(' ')).toContain('Set 4 of exercise #1 does not exist')
    expect(p.join(' ')).toContain('Exercise #9 does not exist')
  })

  it('should_refuse_when_aSetIsNamedTwiceAcrossChangeAndRemove', () => {
    // Given / When
    const p = setEditProblems(session(), { ...base, changeSets: [{ exercise: 1, set: 2, reps: 5 }], removeSets: [{ exercise: 1, set: 2 }] })
    // Then
    expect(p.join(' ')).toContain('Set 2 of exercise #1 is named more than once')
  })

  it('should_refuseOnceEach_when_aSetIsNamedThreeTimes', () => {
    // Given / When
    const p = setEditProblems(session(), { ...base, changeSets: [{ exercise: 1, set: 2, reps: 5 }, { exercise: 1, set: 2, reps: 6 }], removeSets: [{ exercise: 1, set: 2 }] })
    // Then
    expect(p).toHaveLength(1)
  })

  it('should_refuse_when_anExerciseWouldExceedOneHundredSets', () => {
    // Given an exercise with 100 sets
    const s = session()
    s.exercises![1]!.sets = Array.from({ length: 100 }, (_, i) => ({ id: `n${String(i)}`, setIndex: i }))
    // When
    const p = setEditProblems(s, { ...base, addSets: [{ exercise: 1, reps: 5 }] })
    // Then
    expect(p.join(' ')).toContain('100')
  })

  it('should_allowFullSet_when_aRemovalMakesRoom', () => {
    // Given 100 sets, one removed, one added
    const s = session()
    s.exercises![1]!.sets = Array.from({ length: 100 }, (_, i) => ({ id: `n${String(i)}`, setIndex: i }))
    // When
    const p = setEditProblems(s, { ...base, removeSets: [{ exercise: 1, set: 1 }], addSets: [{ exercise: 1, reps: 5 }] })
    // Then
    expect(p).toEqual([])
  })

  it('should_refuseNamingTheSet_when_aChangeWouldLeaveBothRirAndRpe', () => {
    // Given: set 1 of #1 carries rir 2
    // When
    const p = setEditProblems(session(), { ...base, changeSets: [{ exercise: 1, set: 1, rpe: 8 }] })
    // Then
    expect(p).toEqual(['Set 1 of exercise #1 would have both RIR and RPE; clear one with null.'])
  })

  it('should_allowSwitchingScales_when_theOldOneIsCleared', () => {
    // Given / When
    const p = setEditProblems(session(), { ...base, changeSets: [{ exercise: 1, set: 1, rpe: 8, rir: null }] })
    // Then
    expect(p).toEqual([])
  })

  it('should_returnNothing_when_everyPositionExists', () => {
    // Given / When
    const p = setEditProblems(session(), { ...base, changeSets: [{ exercise: 1, set: 3, reps: 5 }], removeSets: [{ exercise: 2, set: 1 }], addSets: [{ exercise: 1, reps: 5 }] })
    // Then
    expect(p).toEqual([])
  })
})

describe('composeSetEdit', () => {
  it('should_copySessionFieldsVerbatim_when_composing', () => {
    // Given / When
    const body = compose({ changeSets: [{ exercise: 1, set: 1, reps: 9 }] })
    // Then
    expect(body).toMatchObject({
      performedOn: '2026-09-28', status: 'COMPLETED', completedAt: '2026-09-28T09:15:30.123456Z', startedAt: '2026-09-28T08:00:00Z',
      durationSeconds: 4530, perceivedEffort: 7, placeId: null, note: null, clientUpdatedAt: '2026-10-02T10:00:00.000Z',
    })
    for (const k of ['reopenedAt', 'id', 'version', 'updatedAt', 'routineId']) expect(body).not.toHaveProperty(k)
  })

  it('should_carryEveryExerciseFieldWithBodyweightNeverNull_when_composing', () => {
    // Given Row lacks bodyweight; Bench has a superset group
    // When
    const body = compose({ changeSets: [{ exercise: 1, set: 1, reps: 9 }] })
    // Then
    const [bench, row] = body.exercises
    expect(row).toMatchObject({ id: 'x2', exerciseId: null, customName: 'Row', orderIndex: 1, kind: 'STRENGTH', supersetGroup: null, bodyweight: false, note: null })
    expect(bench).toMatchObject({
      id: 'x1', exerciseId: 'cat-1', orderIndex: 0, kind: 'STRENGTH', supersetGroup: 'A', bodyweight: false,
      targetSets: 3, targetReps: 8, targetWeightKg: 80, targetDurationSeconds: null, targetRestSeconds: 120, note: 'pause',
    })
  })

  it('should_carryTargetSetRepsUnchanged_when_presentOnAnExercise', () => {
    const s = session()
    s.exercises![1]!.targetSetReps = ['12', '10', '8']
    const body = compose({ changeSets: [{ exercise: 1, set: 1, reps: 9 }] }, s)
    expect(body.exercises[0]!.targetSetReps).toEqual(['12', '10', '8'])
  })

  it('should_applyOverridesAndClears_when_changingASet', () => {
    // Given / When
    const body = compose({ changeSets: [{ exercise: 1, set: 1, weightKg: 85, note: null }] })
    // Then
    expect(body.exercises[0]!.sets[0]).toEqual({
      id: 's1', setIndex: 0, setType: 'WARMUP', reps: 5, repsLabel: 'AMRAP', weightKg: 85, perSide: true, durationSeconds: null,
      distanceKm: null, rpm: null, rir: 2, rpe: null, restSeconds: 60, completed: true, note: null,
    })
  })

  it('should_defaultMissingSetFlags_when_theReadOmitsThem', () => {
    // Given a set with no setType, perSide or completed
    const s = session()
    s.exercises![0]!.sets = [{ id: 'bare', setIndex: 0 }]
    // When
    const set = compose({ changeSets: [{ exercise: 2, set: 1, reps: 1 }] }, s).exercises[1]!.sets[0] as ReplaceSetBody
    // Then
    expect(set).toMatchObject({ id: 'bare', setType: 'WORKING', perSide: false, completed: true, reps: 1 })
  })

  it('should_dropRemovedSetsAndRenumber_when_removing', () => {
    // Given / When
    const body = compose({ removeSets: [{ exercise: 1, set: 2 }] })
    // Then
    const sets = body.exercises[0]!.sets
    expect(sets.map((x) => x.id)).toEqual(['s1', 's3'])
    expect(sets.map((x) => x.setIndex)).toEqual([0, 1])
  })

  it('should_appendAddedSetsWithFreshIdsAndOnlyGivenFields_when_adding', () => {
    // Given two added sets
    let n = 0
    // When
    const body = composeSetEdit({
      session: session(), args: { ...base, addSets: [{ exercise: 1, reps: 6, weightKg: 85, perSide: undefined }, { exercise: 1, note: 'last', perSide: false }] },
      newId: () => `new-${String((n += 1))}`, now: () => NOW,
    })
    // Then
    const sets = body.exercises[0]!.sets
    expect(sets).toHaveLength(5)
    expect(sets[3]).toEqual({ id: 'new-1', setIndex: 3, reps: 6, weightKg: 85 })
    expect(sets[4]).toEqual({ id: 'new-2', setIndex: 4, note: 'last', perSide: false })
    expect(Object.keys(sets[3]!).sort()).toEqual(['id', 'reps', 'setIndex', 'weightKg'])
  })

  it('should_leaveUntouchedExercisesIdentical_when_onlyOneExerciseChanges', () => {
    // Given / When
    const body = compose({ changeSets: [{ exercise: 1, set: 1, reps: 9 }] })
    // Then
    expect(body.exercises[1]).toEqual({
      id: 'x2', exerciseId: null, customName: 'Row', orderIndex: 1, kind: 'STRENGTH', supersetGroup: null, bodyweight: false,
      targetSets: 1, targetReps: null, targetSetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null, note: null,
      sets: [{
        id: 'r1s', setIndex: 0, setType: 'WORKING', reps: 10, repsLabel: null, weightKg: 60, perSide: false, durationSeconds: null,
        distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, completed: true, note: null,
      }],
    })
  })

  it('should_keepAnExerciseWithNoSets_when_everySetIsRemoved', () => {
    // Given / When
    const body = compose({ removeSets: [{ exercise: 2, set: 1 }] })
    // Then
    expect(body.exercises[1]!.sets).toEqual([])
  })

  it('should_carryExactlyTheRequestFields_when_comparedWithOpenApi', () => {
    // Given
    const spec = JSON.parse(readFileSync(new URL('../../../docs/openapi.json', import.meta.url), 'utf8')) as {
      components: { schemas: Record<string, { properties: Record<string, unknown> }> }
    }
    const props = (name: string) => Object.keys(spec.components.schemas[name]!.properties).sort()
    // When
    const body = compose({ changeSets: [{ exercise: 1, set: 1, reps: 9 }] })
    // Then
    expect(Object.keys(body).sort()).toEqual(props('ReplaceSessionRequest').filter((k) => k !== 'reopenedAt'))
    expect(Object.keys(body.exercises[0]!).sort()).toEqual(props('SessionExerciseFields'))
    expect(Object.keys(body.exercises[0]!.sets[0]!).sort()).toEqual(props('ExerciseSetFields'))
  })
})
