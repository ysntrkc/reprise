import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import type { components } from '../api/types.js'
import { accountingProblem, composeOrigins, composeReplace, danglingSupersets, perSetShapeProblem, type ComposeInput } from './routineEdit.js'
import type { RoutineUpdateArgs } from './routineSchemas.js'

const R = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e01'
const P = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e02'
const G = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e03'
const E1 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e11'
const E3 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e13'
const E9 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e19'

const routine = (): components['schemas']['RoutineDetailResponse'] => ({
  id: R, name: 'Lower B', description: 'Thursdays', placeId: P, archived: false, version: 4,
  exercises: [
    { id: 'c3', exerciseId: E3, orderIndex: 2, kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: '12' },
    { id: 'c1', exerciseId: E1, orderIndex: 0, kind: 'CARDIO', bodyweight: false, supersetGroup: G, targetSets: 0, targetRestSeconds: 0, note: 'slow' },
    { id: 'c2', customName: 'Wall march', orderIndex: 1, kind: 'HOLD', bodyweight: true, supersetGroup: G, targetDurationSeconds: 45 },
  ],
})
const input = (args: Partial<RoutineUpdateArgs>, extra: Partial<ComposeInput> = {}): ComposeInput => ({
  routine: routine(), args: { routineId: R, dryRun: true, ...args }, newExerciseIds: [], placeId: undefined,
  newId: () => 'new-1', now: () => Date.parse('2026-10-02T10:00:00Z'), ...extra,
})

describe('composeReplace', () => {
  it('should_carryEveryEntryAndField_when_onlyTheNameChanges', () => {
    // Given a routine and a name-only change
    // When composing
    const body = composeReplace(input({ name: 'Lower B2' }))
    // Then everything else is carried, with absent values explicit null
    expect(body).toMatchObject({ name: 'Lower B2', description: 'Thursdays', placeId: P, archived: false, clientUpdatedAt: '2026-10-02T10:00:00.000Z' })
    expect(body.exercises.map((e) => [e.id, e.orderIndex])).toEqual([['c1', 0], ['c2', 1], ['c3', 2]])
    expect(body.exercises[0]).toEqual({
      id: 'c1', exerciseId: E1, customName: null, orderIndex: 0, kind: 'CARDIO', bodyweight: false, supersetGroup: G,
      targetSets: 0, targetReps: null, targetRestSeconds: 0, targetDurationSeconds: null, targetWeightKg: null,
      targetSetReps: null, targetSetWeightsKg: null, note: 'slow',
    })
  })

  it('should_applyOverridesAndClears_when_keptEntriesChange', () => {
    // Given overrides on kept entries
    // When composing
    const body = composeReplace(input({ exercises: [{ from: 1, targetSets: 4, note: null }, { from: 2 }, { from: 3, kind: 'STRENGTH', bodyweight: true }] }))
    // Then
    expect(body.exercises[0]).toMatchObject({ targetSets: 4, note: null, targetRestSeconds: 0 })
    expect(body.exercises[2]).toMatchObject({ kind: 'STRENGTH', bodyweight: true })
  })

  it('carries a kept entry\'s starting weight unchanged into the PUT', () => {
    const r = routine()
    r.exercises!.find((e) => e.id === 'c1')!.targetWeightKg = 40
    const body = composeReplace(input({ exercises: [{ from: 1 }] }, { routine: r }))
    expect(body.exercises[0]?.targetWeightKg).toBe(40)
  })

  it('carries per-set arrays unchanged and stamps perSetTargets: true when name changes', () => {
    const r = routine()
    const ex = r.exercises!.find((e) => e.id === 'c1')!
    ex.targetSetReps = ['12', '10', '8']
    ex.targetSetWeightsKg = [60, null, 80]
    const body = composeReplace(input({ name: 'New Name' }, { routine: r }))
    expect(body.perSetTargets).toBe(true)
    expect(body.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])
    expect(body.exercises[0]?.targetSetWeightsKg).toEqual([60, null, 80])
  })

  it('clears a kept entry\'s starting weight only when null is given', () => {
    const r = routine()
    r.exercises!.find((e) => e.id === 'c1')!.targetWeightKg = 40
    const body = composeReplace(input({ exercises: [{ from: 1, targetWeightKg: null }] }, { routine: r }))
    expect(body.exercises[0]?.targetWeightKg).toBeNull()
  })

  it('sends targetSetReps and targetReps: null when targetSetReps given on a uniform entry', () => {
    const r = routine()
    const body = composeReplace(input({ exercises: [{ from: 3, targetSetReps: ['12', '10', '8'] }] }, { routine: r }))
    expect(body.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])
    expect(body.exercises[0]?.targetReps).toBeNull()
  })

  it('sends targetReps and targetSetReps: null when targetReps given on a stored-array entry', () => {
    const r = routine()
    r.exercises!.find((e) => e.id === 'c3')!.targetSetReps = ['12', '10', '8']
    r.exercises!.find((e) => e.id === 'c3')!.targetReps = undefined
    const body = composeReplace(input({ exercises: [{ from: 3, targetReps: '8' }] }, { routine: r }))
    expect(body.exercises[0]?.targetReps).toBe('8')
    expect(body.exercises[0]?.targetSetReps).toBeNull()
  })

  it('clears targetSetReps and sets targetReps when targetSetReps: null and targetReps: "10" given', () => {
    const r = routine()
    r.exercises!.find((e) => e.id === 'c3')!.targetSetReps = ['12', '10', '8']
    const body = composeReplace(input({ exercises: [{ from: 3, targetSetReps: null, targetReps: '10' }] }, { routine: r }))
    expect(body.exercises[0]?.targetReps).toBe('10')
    expect(body.exercises[0]?.targetSetReps).toBeNull()
  })

  it('collapses equal-element targetSetReps and targetSetWeightsKg to scalar', () => {
    const r = routine()
    const body = composeReplace(input({ exercises: [{ from: 3, targetSetReps: ['8', '8', '8'], targetSetWeightsKg: [60, 60, 60] }] }, { routine: r }))
    expect(body.exercises[0]?.targetReps).toBe('8')
    expect(body.exercises[0]?.targetSetReps).toBeNull()
    expect(body.exercises[0]?.targetWeightKg).toBe(60)
    expect(body.exercises[0]?.targetSetWeightsKg).toBeNull()
  })

  it('should_reorderAndInsert_when_listOrderChanges', () => {
    // Given a reorder, a removal and one new entry
    // When composing
    const body = composeReplace(input(
      { exercises: [{ from: 3 }, { exerciseName: 'Nordic curl', targetSets: 3, targetReps: '6' }, { from: 1 }], removeExercises: [2] },
      { newExerciseIds: [E9] },
    ))
    // Then
    expect(body.exercises.map((e) => e.id)).toEqual(['c3', 'new-1', 'c1'])
    expect(body.exercises[1]).toMatchObject({ exerciseId: E9, supersetGroup: null, orderIndex: 1, targetSets: 3, targetReps: '6' })
    // As sent: the client serialises the body with JSON.stringify, so an omitted field is absent.
    const sent: unknown = JSON.parse(JSON.stringify(body.exercises[1]))
    expect(sent).not.toHaveProperty('kind')
    expect(sent).not.toHaveProperty('bodyweight')
    expect(sent).not.toHaveProperty('customName')
  })

  it('should_clearDescriptionAndPlace_when_argsAreNull', () => {
    // Given null description and place
    // When composing
    const cleared = composeReplace(input({ description: null, placeId: null }, { placeId: null }))
    const set = composeReplace(input({}, { placeId: 'X' }))
    // Then
    expect(cleared.description).toBeNull()
    expect(cleared.placeId).toBeNull()
    expect(set.placeId).toBe('X')
  })

  it('should_sendFalseNotNull_when_aKeptEntryResponseOmitsBodyweight', () => {
    // Given a read entry without a bodyweight key
    const r = routine()
    delete r.exercises![0]!.bodyweight
    // When composing
    const body = composeReplace(input({ name: 'x' }, { routine: r }))
    // Then it is sent as false, never null
    expect(body.exercises.find((e) => e.id === 'c3')!.bodyweight).toBe(false)
  })

  it('should_keepArchived_when_absent_and_setIt_when_given', () => {
    // Given
    // When
    const kept = composeReplace(input({ name: 'x' }))
    const set = composeReplace(input({ archived: true }))
    // Then
    expect(kept.archived).toBe(false)
    expect(set.archived).toBe(true)
  })
})

describe('composeOrigins', () => {
  it('should_returnOriginalPositions_when_listGiven_and_sequence_when_absent', () => {
    // Given / When / Then
    expect(composeOrigins({ routineId: R, dryRun: true, exercises: [{ from: 3 }, { exerciseId: E9 }, { from: 1 }] }, 3)).toEqual([3, undefined, 1])
    expect(composeOrigins({ routineId: R, dryRun: true, name: 'x' }, 3)).toEqual([1, 2, 3])
  })
})

describe('accountingProblem', () => {
  const end = 'Nothing was sent.'
  it('should_refuse_when_positionsAreMissingDuplicatedOrAbsent', () => {
    // Given / When
    const missing = accountingProblem(3, [{ from: 1 }, { from: 2 }], undefined)
    const twice = accountingProblem(3, [{ from: 1 }, { from: 1 }, { from: 2 }], [3])
    const absent = accountingProblem(3, [{ from: 4 }, { from: 1 }, { from: 2 }], [3])
    const both = accountingProblem(3, [{ from: 1 }], [1, 2, 3])
    // Then
    expect(missing).toContain('3')
    expect(missing).toContain('not accounted for')
    expect(twice).toContain('more than once')
    expect(twice).toContain('1')
    expect(absent).toContain('do not exist')
    expect(absent).toContain('4')
    expect(absent).toContain('3 entries')
    expect(both).toContain('more than once')
    expect(both).toContain('1')
    for (const t of [missing, twice, absent, both]) expect(t?.endsWith(end)).toBe(true)
  })

  it('should_allow_when_everyPositionIsAccountedFor', () => {
    // Given / When / Then
    expect(accountingProblem(3, [], [1, 2, 3])).toBeUndefined()
    expect(accountingProblem(3, undefined, undefined)).toBeUndefined()
  })

  it('should_requireTheFullList_when_removingWithoutExercises', () => {
    // Given / When / Then
    expect(accountingProblem(3, undefined, [1])).toBe('To remove entries, give the full exercises list too. Nothing was sent.')
  })
})

describe('danglingSupersets', () => {
  it('should_listUnpairedGroups_when_orderSplitsThem', () => {
    // Given
    const order = (args: Partial<RoutineUpdateArgs>) => composeReplace(input(args)).exercises
    // When / Then
    expect(danglingSupersets(order({}))).toEqual([])
    expect(danglingSupersets(order({ exercises: [{ from: 1 }, { from: 3 }, { from: 2 }] }))).toEqual([1, 3])
  })
})

describe('schema drift guard', () => {
  it('should_sendEveryRequestField_when_theApiSchemasAreRead', () => {
    // Given the API's request and response schemas
    const spec = JSON.parse(readFileSync(new URL('../../../docs/openapi.json', import.meta.url), 'utf8')) as {
      components: { schemas: Record<string, { properties: Record<string, unknown> }> }
    }
    const request = Object.keys(spec.components.schemas.RoutineExerciseFields!.properties).sort()
    const response = Object.keys(spec.components.schemas.RoutineExerciseResponse!.properties)
    // When composing a kept entry
    const sent = Object.keys(composeReplace(input({ name: 'x' })).exercises[0]!).sort()
    // Then the composer carries exactly the request fields, all readable from the response
    for (const k of request) expect(response).toContain(k)
    expect(sent).toEqual(request)
  })
})

describe('perSetShapeProblem', () => {
  const variedRoutine = (): components['schemas']['RoutineDetailResponse'] => ({
    id: R, name: 'Lower B', version: 1, archived: false,
    exercises: [
      { id: 'c1', exerciseId: E1, orderIndex: 0, kind: 'STRENGTH', targetSets: 3, targetSetReps: ['12', '10', '8'] },
      { id: 'c2', exerciseId: E3, orderIndex: 1, kind: 'STRENGTH', targetSets: 3, targetSetWeightsKg: [60, 70, 80] },
      { id: 'c3', exerciseId: E9, orderIndex: 2, kind: 'STRENGTH', targetSets: 3, targetReps: '10', targetWeightKg: 50 },
    ],
  })

  it('refuses targetSets: 4 on a stored 3-element entry without arrays', () => {
    const r = variedRoutine()
    const body = composeReplace(input({ exercises: [{ from: 1, targetSets: 4 }, { from: 2 }, { from: 3 }] }, { routine: r }))
    expect(perSetShapeProblem(body.exercises, [1, 2, 3])).toBe(
      'Exercise 1 has 3 per-set reps but targetSets 4: send targetSetReps with 4 values, or targetReps to make every set the same.',
    )
  })

  it('refuses targetSets: 4 on an entry with per-set weights without matching array', () => {
    const r = variedRoutine()
    const body = composeReplace(input({ exercises: [{ from: 1 }, { from: 2, targetSets: 4 }, { from: 3 }] }, { routine: r }))
    expect(perSetShapeProblem(body.exercises, [1, 2, 3])).toBe(
      'Exercise 2 has 3 per-set weights but targetSets 4: send targetSetWeightsKg with 4 values, or targetWeightKg to make every set the same.',
    )
  })

  it('refuses kind: "HOLD" on a stored-array entry unless both arrays are null', () => {
    const r = variedRoutine()
    const body = composeReplace(input({ exercises: [{ from: 1, kind: 'HOLD' }, { from: 2 }, { from: 3 }] }, { routine: r }))
    expect(perSetShapeProblem(body.exercises, [1, 2, 3])).toBe(
      'Exercise 1 has per-set targets; clear targetSetReps and targetSetWeightsKg to change kind to HOLD.',
    )

    const clearedBody = composeReplace(input({ exercises: [{ from: 1, kind: 'HOLD', targetSetReps: null, targetSetWeightsKg: null }, { from: 2 }, { from: 3 }] }, { routine: r }))
    expect(perSetShapeProblem(clearedBody.exercises, [1, 2, 3])).toBeUndefined()
  })

  it('allows reorder and name-only edits carrying arrays and perSetTargets: true', () => {
    const r = variedRoutine()
    const body = composeReplace(input({ name: 'Lower B2', exercises: [{ from: 2 }, { from: 1 }, { from: 3 }] }, { routine: r }))
    expect(body.perSetTargets).toBe(true)
    expect(perSetShapeProblem(body.exercises, [2, 1, 3])).toBeUndefined()
  })
})
