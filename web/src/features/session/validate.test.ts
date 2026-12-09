import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import type { SessionDraft, SetDraft } from './types'
import { parseSessionDraft, sessionDraftSchema } from './validate'

const set = (overrides: Partial<SetDraft> = {}): SetDraft => ({
  id: '018f0000-0000-7000-8000-0000000005e7',
  setIndex: 0,
  setType: 'WORKING',
  reps: 8,
  repsLabel: null,
  weightKg: 60,
  perSide: false,
  durationSeconds: null,
  distanceKm: null,
  rpm: null,
  rir: null,
  rpe: null,
  restSeconds: 90,
  completed: true,
  note: null,
  ...overrides,
})

const PLACE_ID = '018f0000-0000-7000-8000-0000000000f1'

const draft = (sets: SetDraft[], overrides: Partial<SessionDraft> = {}): SessionDraft => ({
  performedOn: '2026-08-27',
  placeId: PLACE_ID,
  status: 'DRAFT',
  startedAt: null,
  completedAt: null,
  durationSeconds: null,
  perceivedEffort: null,
  note: null,
  routineId: null,
  exercises: [
    {
      id: '018f0000-0000-7000-8000-00000000e8e5',
      exerciseId: '018f0000-0000-7000-8000-00000000bea1',
      customName: null,
      orderIndex: 0,
      kind: 'STRENGTH',
      bodyweight: false,
      supersetGroup: null,
      targetSets: null,
      targetReps: null,
      targetSetReps: null,
      targetWeightKg: null,
      targetDurationSeconds: null,
      targetRestSeconds: null,
      note: null,
      sets,
    },
  ],
  ...overrides,
})

describe('parseSessionDraft', () => {
  it('should_accept_when_theDraftIsWellFormed', () => {
    // given / when / then
    expect(() => parseSessionDraft(draft([set()]))).not.toThrow()
  })

  it('should_refuse_when_placeIdIsNotAUuid', () => {
    // given / when / then: matches the sibling id fields (exerciseId, routineId) already on this
    // schema — a malformed id is refused here rather than reaching the outbox and earning a
    // permanent MALFORMED dead-letter on push
    expect(() => parseSessionDraft(draft([set()], { placeId: 'not-a-uuid' }))).toThrow()
  })

  it('should_refuse_when_aSetCarriesBothRirAndRpe', () => {
    // given / when / then: chk_sets_effort_scale. The two are the same judgement read from
    // opposite ends and a set keeps whichever it was logged in, permanently.
    expect(() => parseSessionDraft(draft([set({ rir: 2, rpe: 8 })]))).toThrow(/rir.*rpe|effort/i)
  })

  it('should_acceptRirOfZero_when_theSetWasTakenToFailure', () => {
    // given / when / then: 0 is the most informative value rir holds and must not be mistaken
    // for "not rated"
    expect(() => parseSessionDraft(draft([set({ rir: 0 })]))).not.toThrow()
  })

  it('should_refuseRpeOfZero_when_theInputMeantNotRated', () => {
    // given / when / then: rpe has no zero. Writing one corrupts the record in the direction
    // that most distorts a progression reading.
    expect(() => parseSessionDraft(draft([set({ rpe: 0 })]))).toThrow()
  })

  it('should_refuse_when_rpeIsBelowSix', () => {
    // given / when / then: rpe's floor is 6 by convention
    expect(() => parseSessionDraft(draft([set({ rpe: 5.5 })]))).toThrow()
  })

  it('should_acceptAHalfPoint_when_theEffortIsRatedToOneDecimal', () => {
    // given / when / then: one decimal place is within numeric(3,1)
    expect(() => parseSessionDraft(draft([set({ rpe: 8.5 })]))).not.toThrow()
  })

  it('should_refuse_when_anEffortCarriesMoreThanOneDecimalPlace', () => {
    // given / when / then: numeric(3,1). A stored value disagreeing with what the user typed is
    // worse than a refusal they can act on.
    expect(() => parseSessionDraft(draft([set({ rpe: 7.55 })]))).toThrow()
  })

  it('should_refusePrecisionAndCapacity_when_trainingDecimalsCannotBeStored', () => {
    // given / when / then
    for (const field of ['weightKg', 'distanceKm'] as const) {
      const good =
        field === 'weightKg'
          ? [-9999.99, -20.25, 0, 1e-2, 9999.99, 80.1 + 0.2, null]
          : [0, 1e-3, 999.999, null]
      const bad =
        field === 'weightKg'
          ? [-10000, 10000, -20.251, 20.251, 1e-7, 0.1 + 0.2]
          : [-0.001, 1000, 0.0001, 1e-7, 0.1 + 0.2]
      for (const value of good) {
        expect(() => parseSessionDraft(draft([set({ [field]: value })]))).not.toThrow()
      }
      for (const value of bad) {
        expect(() => parseSessionDraft(draft([set({ [field]: value })]))).toThrow()
      }
    }
  })

  it('should_checkTargetWeightIncludingItsSign_when_aPrescriptionIsFrozen', () => {
    // given
    const target = (value: number | null) => {
      const result = draft([set()])
      result.exercises[0]!.targetWeightKg = value
      return result
    }

    // when / then
    for (const value of [-9999.99, -20.25, 0, 9999.99, null]) {
      expect(() => parseSessionDraft(target(value))).not.toThrow()
    }
    for (const value of [-10000, 10000, -20.251, 20.251, 1e-7, 0.1 + 0.2]) {
      expect(() => parseSessionDraft(target(value))).toThrow()
    }
  })

  it('should_nameTheFieldInPlainWords_when_typedPrecisionIsRefused', () => {
    // given / when / then
    expect(() => parseSessionDraft(draft([set({ weightKg: 20.251 })]))).toThrow(
      /weight takes at most two decimal places/,
    )
    expect(() => parseSessionDraft(draft([set({ distanceKm: 0.0001 })]))).toThrow(
      /distance takes at most three decimal places/,
    )
  })

  it('should_pointAtTheOffendingField_when_precisionIsRefused', () => {
    // given
    const badSet = draft([set({ weightKg: 20.251 })])
    const badTarget = draft([set()])
    badTarget.exercises[0]!.targetWeightKg = 20.251

    // when
    const setResult = sessionDraftSchema.safeParse(badSet)
    const targetResult = sessionDraftSchema.safeParse(badTarget)

    // then
    expect(setResult.error?.issues[0]?.path).toEqual(['exercises', 0, 'sets', 0, 'weightKg'])
    expect(targetResult.error?.issues[0]?.path).toEqual(['exercises', 0, 'targetWeightKg'])
  })

  it('should_countDecimalsByTheirExponent_when_anEffortIsWrittenInScientificNotation', () => {
    // given / when / then
    expect(() => parseSessionDraft(draft([set({ rpe: 8.5 })]))).not.toThrow()
    expect(() => parseSessionDraft(draft([set({ rpe: 7.55 })]))).toThrow()
    expect(() => parseSessionDraft(draft([set({ rir: 1e-7 })]))).toThrow()
  })

  it('should_refuse_when_aRepsLabelIsOverTwenty', () => {
    // given / when / then: repsLabel is bounded at 20 characters
    expect(() => parseSessionDraft(draft([set({ reps: null, repsLabel: 'x'.repeat(21) })]))).toThrow()
  })

  it('should_refuse_when_aSetNoteIsOverTwoHundredAndFiftyFive', () => {
    // given / when / then: note is bounded at 255 characters
    expect(() => parseSessionDraft(draft([set({ note: 'x'.repeat(256) })]))).toThrow()
  })

  it('should_refuse_when_anExerciseCarriesMoreThanAHundredSets', () => {
    // given / when / then: at most 100 sets per exercise
    const many = Array.from({ length: 101 }, (_u, i) =>
      set({ id: `018f0000-0000-7000-8000-${i.toString(16).padStart(12, '0')}`, setIndex: i }),
    )
    expect(() => parseSessionDraft(draft(many))).toThrow()
  })

  it('should_refuse_when_perceivedEffortIsOutOfRange', () => {
    // given / when / then: perceivedEffort is bounded 1-10
    expect(() => parseSessionDraft(draft([set()], { perceivedEffort: 11 }))).toThrow()
  })

  it('should_refuse_when_aCompletedSessionCarriesNoCompletedAt', () => {
    // given / when / then: BR-02. The server answers 422 for this; the client never sends it.
    expect(() =>
      parseSessionDraft(draft([set()], { status: 'COMPLETED', completedAt: null })),
    ).toThrow()
  })

  it('should_refuse_when_anEntryNamesNeitherAnExerciseNorAName', () => {
    // given an entry that names neither a catalogue exercise nor a free-text name
    const base = draft([set()])
    const nameless: SessionDraft = {
      ...base,
      exercises: base.exercises.map((exercise) => ({
        ...exercise,
        exerciseId: null,
        customName: null,
      })),
    }

    // when / then: BR-01
    expect(() => parseSessionDraft(nameless)).toThrow()
  })

  describe('targetSetReps', () => {
    const withPerSet = (targetSetReps: string[] | null, kind: 'STRENGTH' | 'CARDIO' | 'HOLD' = 'STRENGTH') => {
      const d = draft([set()])
      d.exercises[0]!.kind = kind
      d.exercises[0]!.targetSetReps = targetSetReps
      return d
    }

    it('should_accept_when_targetSetRepsIsValidOnStrength', () => {
      expect(() => parseSessionDraft(withPerSet(['12', '10', '8']))).not.toThrow()
      expect(() => parseSessionDraft(withPerSet(null))).not.toThrow()
    })

    it('should_accept_when_lengthDiffersFromSets', () => {
      // 3 elements in targetSetReps, 1 set in exercise
      expect(() => parseSessionDraft(withPerSet(['12', '10', '8']))).not.toThrow()
    })

    it('should_refuse_when_targetSetRepsOnHoldOrCardio', () => {
      expect(() => parseSessionDraft(withPerSet(['12', '10', '8'], 'HOLD'))).toThrow()
      expect(() => parseSessionDraft(withPerSet(['12', '10', '8'], 'CARDIO'))).toThrow()
    })

    it('should_refuse_when_empty', () => {
      expect(() => parseSessionDraft(withPerSet([]))).toThrow()
    })

    it('should_refuse_when_overOneHundredElements', () => {
      expect(() => parseSessionDraft(withPerSet(Array.from({ length: 101 }, () => '10')))).toThrow()
    })

    it('should_refuse_when_elementIsBlank', () => {
      expect(() => parseSessionDraft(withPerSet(['12', '   ', '8']))).toThrow()
      expect(() => parseSessionDraft(withPerSet(['12', '', '8']))).toThrow()
    })

    it('should_refuse_when_elementExceedsTwentyChars', () => {
      expect(() => parseSessionDraft(withPerSet(['12', 'a'.repeat(21), '8']))).toThrow()
    })
  })
})

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type ValidationCase = {
  name: string
  changes: { path: string; value: unknown }[]
  expected: { valid: true } | { valid: false; path: string }
}
const validationContract = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../../contract/session-validation.json'), 'utf8'),
) as { base: Record<string, unknown>; validate: ValidationCase[] }

/** Each change replaces the value at a dotted path ("exercises.0.sets.0.rpe") in a copy of the base. */
function applyChanges(base: Record<string, unknown>, changes: ValidationCase['changes']): unknown {
  const copy = structuredClone(base)
  for (const { path, value } of changes) {
    const keys = path.split('.')
    let target = copy
    for (const key of keys.slice(0, -1)) target = target[key] as Record<string, unknown>
    target[keys.at(-1)!] = value
  }
  return copy
}

describe('contract/session-validation.json', () => {
  it.each(validationContract.validate)('$name', ({ changes, expected }) => {
    // Given
    const draft = applyChanges(validationContract.base, changes)

    // When
    const result = sessionDraftSchema.safeParse(draft)

    // Then: valid, or refused first at the expected field
    expect(result.success ? { valid: true } : { valid: false, path: result.error.issues[0]!.path.join('.') }).toEqual(expected)
  })
})
