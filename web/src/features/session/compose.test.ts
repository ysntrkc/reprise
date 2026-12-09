import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import type { EligibleSet } from './types'
import type { Prescription } from '../progression/types'
import { composeFromRoutine } from './compose'

const BENCH = '018f0000-0000-7000-8000-00000000bench'

function routine(exercises: unknown[], placeId: string | null = ROUTINE_PLACE_ID): MirroredRow {
  return {
    id: '018f0000-0000-7000-8000-0000000routine',
    version: 3,
    updatedAt: '2026-08-20T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Push Day', placeId, exercises },
  }
}

const routineRow = routine

const ROUTINE_PLACE_ID = '018f0000-0000-7000-8000-0000000000a1'
const OPTION_PLACE_ID = '018f0000-0000-7000-8000-0000000000b2'

/** Ids that count up, so a test can assert order without asserting randomness. */
function counter() {
  let n = 0
  return () => `id-${n++}`
}

function eligible(props: Partial<EligibleSet>): EligibleSet
function eligible(weightKg: number, reps?: number, restSeconds?: number): EligibleSet
function eligible(arg: number | Partial<EligibleSet>, reps = 10, restSeconds = 90): EligibleSet {
  if (typeof arg === 'object' && arg !== null) {
    return {
      reps: arg.reps ?? 10,
      repsLabel: arg.repsLabel ?? null,
      weightKg: arg.weightKg ?? null,
      perSide: arg.perSide ?? false,
      restSeconds: arg.restSeconds ?? 90,
    }
  }
  return {
    reps,
    repsLabel: null,
    weightKg: arg,
    perSide: false,
    restSeconds,
  }
}

const prescription = (overrides: Partial<Prescription>): Prescription => ({
  rule: 'LINEAR',
  weightKg: 102.5,
  setWeightsKg: null,
  reps: 5,
  durationSeconds: null,
  reason: { code: 'FIRST_TIME' },
  evidence: null,
  ...overrides,
})

const base = {
  performedOn: '2026-08-27',
  lastValues: new Map<string, EligibleSet[]>(),
  mintId: counter(),
}

type PerSetContractCase = {
  entry: Record<string, unknown>
  history: Array<Record<string, unknown>> | null
  expected: {
    reps: Array<number | null>
    repsLabel: Array<string | null>
    weightKg: Array<number | null>
    targetReps: number | null
    targetWeightKg: number | null
    targetSetReps?: string[]
    note?: string | null
  }
}
const fixtureUrl = new URL(
  '../../../../contract/session-from-routine-per-set.json',
  import.meta.url,
)
const fixturePath = fixtureUrl.protocol === 'file:'
  ? fileURLToPath(fixtureUrl)
  : fixtureUrl.pathname.replace(/^\/@fs/, '')
const perSetCases = JSON.parse(readFileSync(fixturePath, 'utf8')) as { cases: PerSetContractCase[] }

describe('composeFromRoutine', () => {
  it('should_takeTheSetCountFromTheRoutine_when_itStatesOne', () => {
    // given a routine asking for four sets and a history of three
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([{ id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', targetSets: 4 }]),
      lastValues: new Map([[BENCH, [eligible(60, 8), eligible(65, 8), eligible(70, 6)]]]),
    })

    // then: the routine wins — it is the prescription
    expect(draft.exercises[0]?.sets).toHaveLength(4)
  })

  it('should_repeatTheLastEligibleSet_when_theRoutineAsksForMoreThanTheHistoryHas', () => {
    // given
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([{ id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', targetSets: 4 }]),
      lastValues: new Map([[BENCH, [eligible(60, 8), eligible(65, 8), eligible(70, 6)]]]),
    })

    // then: the surplus repeats the LAST eligible set, not the first and not empty
    expect(draft.exercises[0]?.sets.map((s) => s.weightKg)).toEqual([60, 65, 70, 70])
  })

  it('should_fallBackToTheEligibleCount_when_theRoutineStatesNoTargetSets', () => {
    // given
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([{ id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH' }]),
      lastValues: new Map([[BENCH, [eligible(60, 8), eligible(65, 8)]]]),
    })

    // then
    expect(draft.exercises[0]?.sets).toHaveLength(2)
  })

  it('should_composeOneSet_when_thereIsNeitherATargetNorAnyHistory', () => {
    // given
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([{ id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH' }]),
    })

    // then: one empty set to log into, not zero — a session you cannot write in is not a session
    expect(draft.exercises[0]?.sets).toHaveLength(1)
    expect(draft.exercises[0]?.sets[0]?.weightKg).toBeNull()
  })

  it('should_useTargetRepsAsANumber_when_itParsesAsOne', () => {
    // given
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        { id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', targetReps: '10' },
      ]),
      lastValues: new Map([[BENCH, [eligible(60, 8)]]]),
    })

    // then: the routine's target overrides the history, and only one of the pair is set
    expect(draft.exercises[0]?.sets[0]?.reps).toBe(10)
    expect(draft.exercises[0]?.sets[0]?.repsLabel).toBeNull()
  })

  it('should_useTargetRepsAsALabel_when_itIsARange', () => {
    // given
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        { id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', targetReps: '8-12' },
      ]),
    })

    // then: "8-12" is a label. Coercing it to 8 would record a prescription nobody wrote.
    expect(draft.exercises[0]?.sets[0]?.repsLabel).toBe('8-12')
    expect(draft.exercises[0]?.sets[0]?.reps).toBeNull()
  })

  it('should_dropAHistoryRepsLabel_when_theRoutineStatesNoTarget', () => {
    // given a previous set logged with a label rather than a count
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([{ id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH' }]),
      lastValues: new Map([
        [BENCH, [{ reps: null, repsLabel: 'AMRAP', weightKg: 60, perSide: false, restSeconds: 90 }]],
      ]),
    })

    // then: the server takes reps from history but never a label, and a client draft that differs
    // from a server draft is the one bug this module exists to prevent
    expect(draft.exercises[0]?.sets[0]?.repsLabel).toBeNull()
    expect(draft.exercises[0]?.sets[0]?.weightKg).toBe(60)
  })

  it('should_treatAValueTheServerCannotParseAsALabel_when_theRoutineStatesOne', () => {
    // given / when: Short.parseShort rejects each of these, so the server stores them as labels
    for (const target of [' 10', '10.0', '40000', '-5', '0']) {
      const draft = composeFromRoutine({
        ...base,
        mintId: counter(),
        routine: routine([
          { id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', targetReps: target },
        ]),
      })

      // then: "40000" is the one with teeth — target_reps is a smallint, so a numeric reading here
      // composes a session the server cannot deserialize on push
      expect(draft.exercises[0]?.targetReps).toBeNull()
      expect(draft.exercises[0]?.sets[0]?.repsLabel).toBe(target)
    }
  })

  it('should_markEverySetPlannedNotPerformed_when_composing', () => {
    // given
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([{ id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH' }]),
      lastValues: new Map([[BENCH, [eligible(60, 8)]]]),
    })

    // then
    expect(draft.exercises[0]?.sets[0]?.setType).toBe('WORKING')
    expect(draft.exercises[0]?.sets[0]?.completed).toBe(false)
    expect(draft.status).toBe('DRAFT')
    expect(draft.completedAt).toBeNull()
  })

  it('should_renumberDenselyFromZero_when_theRoutineOrderHasGaps', () => {
    // given a routine whose stored order indexes are not dense, and distinguishable payloads so
    // the assertion cannot pass by coincidence — e.g. sorting descending or skipping the sort
    // entirely would still produce dense indexes, just in the wrong order
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        { id: 'r2', exerciseId: BENCH, orderIndex: 7, kind: 'STRENGTH', targetSets: 5 },
        { id: 'r1', exerciseId: BENCH, orderIndex: 2, kind: 'STRENGTH', targetSets: 9 },
      ]),
    })

    // then: stored order preserved (the orderIndex: 2 entry sorts first), indexes renumbered dense
    expect(draft.exercises.map((e) => e.orderIndex)).toEqual([0, 1])
    expect(draft.exercises.map((e) => e.targetSets)).toEqual([9, 5])
  })

  it('should_recordWhichRoutineItCameFrom_when_composing', () => {
    // given / when
    const source = routine([])
    const draft = composeFromRoutine({ ...base, mintId: counter(), routine: source })

    // then: the whole reason Task 1 added the field. This link exists nowhere else.
    expect(draft.routineId).toBe(source.id)
  })

  it('should_inheritTheRoutinesPlaceId_when_theCallerNamesNone', () => {
    // given / when
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([], ROUTINE_PLACE_ID),
    })

    // then: matches SessionFromRoutineDrafter.placeIdFor's fallback to routine.placeId()
    expect(draft.placeId).toBe(ROUTINE_PLACE_ID)
  })

  it('should_preferTheExplicitPlaceId_when_theCallerNamesOne', () => {
    // given / when: matches SessionFromRoutineDrafter.placeIdFor's request-over-routine precedence
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      placeId: OPTION_PLACE_ID,
      routine: routine([], ROUTINE_PLACE_ID),
    })

    // then
    expect(draft.placeId).toBe(OPTION_PLACE_ID)
  })

  it('should_composeAnEmptySession_when_theRoutineHasNoEntries', () => {
    // given / when
    const draft = composeFromRoutine({ ...base, mintId: counter(), routine: routine([]) })

    // then: not an error. A routine you have emptied still opens.
    expect(draft.exercises).toEqual([])
  })

  it('should_writeEachTargetToItsOwnField_when_theRoutineStatesSeveral', () => {
    // given deliberately distinct values in every same-typed field. This is the client's analogue
    // of the api's by-name mapping tests: `targetSets`, `targetReps` and `targetRestSeconds` are
    // all small numbers sitting next to each other, and a transposition between any two of them
    // passes every assertion that only checks a value is present.
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        {
          id: 'r1',
          exerciseId: BENCH,
          orderIndex: 0,
          kind: 'STRENGTH',
          targetSets: 3,
          targetReps: '11',
          targetRestSeconds: 75,
          bodyweight: true,
        },
      ]),
      lastValues: new Map([[BENCH, [eligible(62.5, 9, 120)]]]),
    })

    // then: each asserted by name, each a different number
    const exercise = draft.exercises[0]
    expect(exercise?.targetSets).toBe(3)
    expect(exercise?.targetReps).toBe(11)
    expect(exercise?.targetRestSeconds).toBe(75)
    expect(exercise?.bodyweight).toBe(true)
    expect(exercise?.sets[0]?.reps).toBe(11)
    expect(exercise?.sets[0]?.weightKg).toBe(62.5)
    // the routine's rest target overrides the history's 120
    expect(exercise?.sets[0]?.restSeconds).toBe(75)
  })

  it('should_copyTheRoutineEntrysTargetTimeIntoTheComposedSessionEntry', () => {
    // given: a timed routine entry prescribing 45 seconds per set
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        { id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'HOLD', targetDurationSeconds: 45 },
      ]),
    })

    // then: the logging card can show the prescription on the composed entry
    expect(draft.exercises[0]?.targetDurationSeconds).toBe(45)
  })

  it('should_clampTheSetCount_when_aLegacyRoutineStatesMoreThanAHundred', () => {
    // given a routine row written before the server's @Max(100) existed on targetSets — matching
    // SessionDraftFactory.setCount's own clamp to ExerciseSetFields.MAX_SETS_PER_EXERCISE, so an
    // offline compose produces the same draft the online route would, and validate.ts's own
    // `sets.max(100, ...)` never rejects the very session this function just built
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        { id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', targetSets: 150 },
      ]),
    })

    // then: clamped to 100, not composed at the stored 150
    expect(draft.exercises[0]?.sets).toHaveLength(100)
  })

  it('should_carryTheCustomNameAndSkipTheLastValuesPrefill_when_theRoutineEntryHasNoExerciseId', () => {
    // given: Task 9 makes this reachable for the first time — a routine entry with a null
    // exerciseId and a free-text customName (BR-01 admits it). The last-values map is keyed by
    // exercise id, so there is nothing to look up and the prefill must be skipped, not throw.
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        { id: 'r1', exerciseId: null, customName: 'Zercher Carry', orderIndex: 0, kind: 'STRENGTH' },
      ]),
      // a stray null key in the map must never be consulted
      lastValues: new Map<string, EligibleSet[]>([['', [eligible(99, 99)]]]),
    })

    // then: the composed entry stands on its customName, with a null exerciseId
    const exercise = draft.exercises[0]
    expect(exercise?.exerciseId).toBeNull()
    expect(exercise?.customName).toBe('Zercher Carry')
    // and: one empty set to log into — the history was skipped, not applied
    expect(exercise?.sets).toHaveLength(1)
    expect(exercise?.sets[0]?.weightKg).toBeNull()
  })

  it('should_leaveTargetsNull_when_theRoutineStatesNone', () => {
    // given / when
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([{ id: 'r1', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH' }]),
    })

    // then: a null target means the session carried no prescription. Writing 0 would say the
    // prescription was zero, which is a different and false statement.
    expect(draft.exercises[0]?.targetSets).toBeNull()
    expect(draft.exercises[0]?.targetReps).toBeNull()
  })

  it('should_freezeWeightRepsAndDuration_when_prescriptionHasAnOpinion', () => {
    // Given: separate strength and timed entries with distinct targets
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routine([
        { exerciseId: BENCH, kind: 'STRENGTH', targetSets: 3, targetReps: '8-12', orderIndex: 0 },
        { exerciseId: 'hold', kind: 'HOLD', targetSets: 3, targetDurationSeconds: 30, orderIndex: 1 },
      ]),
      prescriptions: new Map([
        [BENCH, prescription({})],
        [
          'hold',
          prescription({
            rule: 'TIME',
            weightKg: null,
            reps: null,
            durationSeconds: 35,
          }),
        ],
      ]),
    })
    // When / Then: the frozen entry and every composed WORKING set agree
    expect(draft.exercises[0]).toMatchObject({ targetWeightKg: 102.5, targetReps: 5 })
    expect(draft.exercises[0]?.sets.map((s) => [s.weightKg, s.reps, s.repsLabel])).toEqual([
      [102.5, 5, null],
      [102.5, 5, null],
      [102.5, 5, null],
    ])
    expect(draft.exercises[1]).toMatchObject({ targetDurationSeconds: 35 })
    expect(draft.exercises[1]?.sets.map((s) => s.durationSeconds)).toEqual([35, 35, 35])
  })

  it('should_beByteIdenticalToLegacy_when_mapIsAbsentOrPrescriptionIsNone', () => {
    // Given: deterministic IDs and prior values
    const options = {
      ...base,
      mintId: counter(),
      routine: routine([{ exerciseId: BENCH, kind: 'STRENGTH', targetReps: '8-12' }]),
      lastValues: new Map([[BENCH, [eligible(60, 8)]]]),
    }
    const legacy = composeFromRoutine(options)
    // When / Then
    expect(composeFromRoutine({ ...options, mintId: counter(), prescriptions: new Map() })).toEqual(legacy)
    expect(
      composeFromRoutine({
        ...options,
        mintId: counter(),
        prescriptions: new Map([
          [
            BENCH,
            {
              rule: 'NONE',
              weightKg: null,
              setWeightsKg: null,
              reps: null,
              durationSeconds: null,
              reason: { code: 'NO_RULE' },
              evidence: null,
            },
          ],
        ]),
      }),
    ).toEqual(legacy)
  })

  it.each(['HOLD', 'CARDIO'])('ignores a starting weight for %s without history', kind => {
    const routine = routineRow([{ exerciseId: 'e1', kind, orderIndex: 0, targetSets: 2, targetWeightKg: 20 }])
    const draft = composeFromRoutine({ ...base, routine, lastValues: new Map() })
    expect(draft.exercises[0]?.targetWeightKg).toBeNull()
    expect(draft.exercises[0]?.sets.map(s => s.weightKg)).toEqual([null, null])
  })

  it('seeds the starting weight only when there is no history', () => {
    const routine = routineRow([{ exerciseId: 'e1', orderIndex: 0, targetSets: 2, targetWeightKg: 40 }])
    const fresh = composeFromRoutine({ ...base, routine, lastValues: new Map([['e1', []]]) })
    expect(fresh.exercises[0]?.targetWeightKg).toBe(40)
    expect(fresh.exercises[0]?.sets.map((s) => s.weightKg)).toEqual([40, 40])

    const seasoned = composeFromRoutine({ ...base, routine, lastValues: new Map([['e1', [eligible({ weightKg: 50 })]]]) })
    expect(seasoned.exercises[0]?.targetWeightKg).toBeNull()
    expect(seasoned.exercises[0]?.sets.map((s) => s.weightKg)).toEqual([50, 50])
  })

  it('lets an F-21 prescription beat both history and the starting weight', () => {
    const routine = routineRow([{ exerciseId: 'e1', orderIndex: 0, targetSets: 1, targetWeightKg: 40 }])
    const draft = composeFromRoutine({
      ...base, routine, lastValues: new Map([['e1', [eligible({ weightKg: 50 })]]]),
      prescriptions: new Map([['e1', prescription({ weightKg: 52.5 })]]),
    })
    expect(draft.exercises[0]?.targetWeightKg).toBe(52.5)
    expect(draft.exercises[0]?.sets[0]?.weightKg).toBe(52.5)
  })

  it('should_applyPyramidWeightsPerSet_withoutWritingAScalarEntryTarget', () => {
    const draft = composeFromRoutine({
      ...base,
      mintId: counter(),
      routine: routineRow([{ exerciseId: 'e1', orderIndex: 0, kind: 'STRENGTH', targetSets: 3, targetSetReps: ['12', '10', '8'] }]),
      prescriptions: new Map([['e1', prescription({ rule: 'PYRAMID', weightKg: null, reps: null, setWeightsKg: [62.5, 67.5, 72.5] })]]),
    })

    expect(draft.exercises[0]).toMatchObject({ targetWeightKg: null, targetReps: null, targetSetReps: ['12', '10', '8'] })
    expect(draft.exercises[0]?.sets.map((set) => [set.weightKg, set.reps])).toEqual([[62.5, 12], [67.5, 10], [72.5, 8]])
  })

  it('should_keepThePyramidScalarTargetNull_when_firstTimeSetsUseTheStartingWeight', () => {
    const draft = composeFromRoutine({
      ...base,
      routine: routineRow([{ exerciseId: 'e1', orderIndex: 0, kind: 'STRENGTH', targetSets: 3,
        targetSetReps: ['12', '10', '8'], targetWeightKg: 60 }]),
      lastValues: new Map(),
      prescriptions: new Map([['e1', prescription({ rule: 'PYRAMID', weightKg: null, reps: null, setWeightsKg: null,
        reason: { code: 'FIRST_TIME' } })]]),
    })
    expect(draft.exercises[0]?.targetWeightKg).toBeNull()
    expect(draft.exercises[0]?.sets.map((set) => set.weightKg)).toEqual([60, 60, 60])
  })

  it('freezes the per-set plan from the routine and copies it', () => {
    const routineTarget = ['12', '10', '8']
    const routine = routineRow([{ exerciseId: 'e1', orderIndex: 0, kind: 'STRENGTH', targetSets: 3, targetSetReps: routineTarget }])
    const draft = composeFromRoutine({ ...base, routine, lastValues: new Map() })
    expect(draft.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])
    expect(draft.exercises[0]?.targetSetReps).not.toBe(routineTarget)

    const uniform = routineRow([{ exerciseId: 'e1', orderIndex: 0, kind: 'STRENGTH', targetSets: 3, targetReps: '8' }])
    const uniformDraft = composeFromRoutine({ ...base, routine: uniform, lastValues: new Map() })
    expect(uniformDraft.exercises[0]?.targetSetReps).toBeNull()
  })

  it.each(perSetCases.cases)(
    'should_matchTheSharedPerSetContract_when_caseIs_$name',
    (testCase: PerSetContractCase) => {
      const history = (testCase.history ?? []).filter((set) => set.setType !== 'WARMUP').map((set) => ({
        reps: typeof set.reps === 'number' ? set.reps : null,
        repsLabel: null,
        weightKg: typeof set.weightKg === 'number' ? set.weightKg : null,
        perSide: false,
        restSeconds: null,
      }))
      const exerciseId = testCase.entry.exerciseId as string
      const draft = composeFromRoutine({ ...base, mintId: counter(), routine: routine([testCase.entry]),
        lastValues: new Map([[exerciseId, history]]) })
      const exercise = draft.exercises[0]!
      expect(exercise.targetReps).toBe(testCase.expected.targetReps)
      expect(exercise.targetSetReps).toEqual(testCase.expected.targetSetReps ?? null)
      expect(exercise.targetWeightKg).toBe(testCase.expected.targetWeightKg)
      expect(exercise.note).toBe(testCase.expected.note ?? null)
      expect(exercise.sets.map((set) => set.reps)).toEqual(testCase.expected.reps)
      expect(exercise.sets.map((set) => set.repsLabel)).toEqual(testCase.expected.repsLabel)
      expect(exercise.sets.map((set) => set.weightKg)).toEqual(testCase.expected.weightKg)
    },
  )
})
