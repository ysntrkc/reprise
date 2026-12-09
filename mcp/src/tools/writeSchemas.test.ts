import { describe, expect, it } from 'vitest'
import { EXPECTED_VERSION_MESSAGE } from './confirm.js'
import { measurementCreateSchema, routineDraftSchema, sessionCompleteSchema, sessionCreateSchema, sessionUpdateSchema } from './writeSchemas.js'

const EX = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const PLACE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c'

const set = { reps: 5, weightKg: 100 }
const exercise = { exerciseId: EX, sets: [set] }
const valid = { performedOn: '2026-09-29', exercises: [exercise] }

const idOnly = sessionCreateSchema(false, false)
const full = sessionCreateSchema(true, true)

function withSet(extra: Record<string, unknown>) {
  return { ...valid, exercises: [{ ...exercise, sets: [{ ...set, ...extra }] }] }
}

describe('sessionCreateSchema', () => {
  it('should_applyDefaults_when_onlyRequiredFieldsAreGiven', () => {
    // Given / When
    const parsed = idOnly.parse(valid) as { dryRun: boolean; status: string }
    // Then
    expect(parsed.dryRun).toBe(true)
    expect(parsed.status).toBe('COMPLETED')
  })

  it('should_rejectNameFields_when_theirScopeIsAbsent', () => {
    // Given
    const byName = { performedOn: '2026-09-29', exercises: [{ exerciseName: 'Bench Press', sets: [set] }] }
    // When / Then
    expect(idOnly.safeParse(byName).success).toBe(false)
    expect(idOnly.safeParse({ ...valid, place: 'Home gym' }).success).toBe(false)
    expect(sessionCreateSchema(false, true).safeParse(byName).success).toBe(false)
    expect(sessionCreateSchema(true, false).safeParse({ ...valid, place: 'Home gym' }).success).toBe(false)
  })

  it('should_acceptNameFields_when_theirScopeIsHeld', () => {
    // Given
    const byName = { performedOn: '2026-09-29', place: 'Home gym', exercises: [{ exerciseName: 'Bench Press', sets: [set] }] }
    // When / Then
    expect(full.safeParse(byName).success).toBe(true)
  })

  it('should_requireExactlyOneOfIdOrName_when_nameIsOffered', () => {
    // Given
    const both = { ...valid, exercises: [{ exerciseId: EX, exerciseName: 'Bench Press', sets: [set] }] }
    const neither = { ...valid, exercises: [{ sets: [set] }] }
    // When / Then
    expect(full.safeParse(both).success).toBe(false)
    expect(full.safeParse(neither).success).toBe(false)
    expect(full.safeParse(valid).success).toBe(true)
  })

  it('should_requireExerciseId_when_nameIsNotOffered', () => {
    // Given / When / Then
    expect(idOnly.safeParse({ ...valid, exercises: [{ sets: [set] }] }).success).toBe(false)
  })

  it('should_allowAtMostOneOfPlaceIdAndPlace', () => {
    // Given / When / Then
    expect(full.safeParse({ ...valid, placeId: PLACE, place: 'Home gym' }).success).toBe(false)
    expect(full.safeParse({ ...valid, placeId: PLACE }).success).toBe(true)
    expect(full.safeParse({ ...valid, place: 'Home gym' }).success).toBe(true)
    expect(idOnly.safeParse({ ...valid, placeId: PLACE }).success).toBe(true)
  })

  it('should_rejectUnknownFields_when_inputIsStrict', () => {
    // Given / When / Then
    expect(full.safeParse({ ...valid, routineId: PLACE }).success).toBe(false)
    expect(full.safeParse({ ...valid, clientUpdatedAt: '2026-09-29T10:00:00Z' }).success).toBe(false)
    expect(full.safeParse(withSet({ completed: false })).success).toBe(false)
    expect(full.safeParse({ ...valid, exercises: [{ ...exercise, orderIndex: 3 }] }).success).toBe(false)
  })

  it('should_rejectBothEffortScales_when_rirAndRpeAreGiven', () => {
    // Given / When / Then
    expect(full.safeParse(withSet({ rir: 2, rpe: 8 })).success).toBe(false)
    expect(full.safeParse(withSet({ rir: 2 })).success).toBe(true)
    expect(full.safeParse(withSet({ rpe: 8 })).success).toBe(true)
  })

  it('should_enforceRirBoundsAndPrecision_when_rirIsGiven', () => {
    // Given / When / Then
    for (const bad of [-0.5, 10.5, 7.35]) expect(full.safeParse(withSet({ rir: bad })).success, `rir ${String(bad)}`).toBe(false)
    for (const good of [0, 1.1, 7.5, 10]) expect(full.safeParse(withSet({ rir: good })).success, `rir ${String(good)}`).toBe(true)
  })

  it('should_enforceRpeBoundsAndPrecision_when_rpeIsGiven', () => {
    // Given / When / Then
    for (const bad of [5.9, 10.5, 7.35]) expect(full.safeParse(withSet({ rpe: bad })).success, `rpe ${String(bad)}`).toBe(false)
    for (const good of [6, 8.1, 9.5, 10]) expect(full.safeParse(withSet({ rpe: good })).success, `rpe ${String(good)}`).toBe(true)
  })

  it('should_enforceExerciseAndSetCounts', () => {
    // Given
    const exercises = (n: number) => Array.from({ length: n }, () => exercise)
    const sets = (n: number) => [{ ...exercise, sets: Array.from({ length: n }, () => set) }]
    // When / Then
    expect(full.safeParse({ ...valid, exercises: exercises(0) }).success).toBe(false)
    expect(full.safeParse({ ...valid, exercises: exercises(1) }).success).toBe(true)
    expect(full.safeParse({ ...valid, exercises: exercises(30) }).success).toBe(true)
    expect(full.safeParse({ ...valid, exercises: exercises(31) }).success).toBe(false)
    expect(full.safeParse({ ...valid, exercises: sets(0) }).success).toBe(false)
    expect(full.safeParse({ ...valid, exercises: sets(50) }).success).toBe(true)
    expect(full.safeParse({ ...valid, exercises: sets(51) }).success).toBe(false)
  })

  it('should_limitSetNoteToTheDtoBound', () => {
    // Given / When / Then
    expect(full.safeParse(withSet({ note: 'x'.repeat(255) })).success).toBe(true)
    expect(full.safeParse(withSet({ note: 'x'.repeat(256) })).success).toBe(false)
  })

  it('should_notInventBoundsBeyondTheDto_when_otherSetFieldsAreGiven', () => {
    // Given
    const heavy = { reps: 400, weightKg: 1234.56, durationSeconds: 99999, distanceKm: 250.123, rpm: 200, restSeconds: 3000 }
    // When / Then
    expect(full.safeParse(withSet({ ...heavy, perSide: true, setType: 'DROP' })).success).toBe(true)
    expect(full.safeParse(withSet({ setType: 'SUPER' })).success).toBe(false)
    expect(full.safeParse(withSet({ reps: 5.5 })).success).toBe(false)
  })

  it('should_matchDecimalColumnCapacity_when_parsingSetValues', () => {
    // Given
    const cases = [
      ['weightKg', [-9999.99, -20.25, 0, 0.01, 9999.99], [-10000, 10000, -20.251, 20.251, 1e-7, 0.1 + 0.2, 1234.5678]],
      ['distanceKm', [0, 1e-3, 250.123, 999.999], [-0.001, 1000, 0.0001, 1e-7, 0.1 + 0.2]],
    ] as const
    // When / Then
    for (const schema of [sessionCreateSchema(false, false), sessionCreateSchema(false, true), sessionCreateSchema(true, false), sessionCreateSchema(true, true)]) {
      for (const [field, good, bad] of cases) {
        for (const value of good) expect(schema.safeParse(withSet({ [field]: value })).success, `${field}=${String(value)}`).toBe(true)
        for (const value of bad) {
          const result = schema.safeParse(withSet({ [field]: value }))
          expect(result.success, `${field}=${String(value)}`).toBe(false)
          expect(result.error?.issues[0]?.path).toEqual(['exercises', 0, 'sets', 0, field])
        }
        expect(schema.safeParse(withSet({ [field]: undefined })).success).toBe(true)
        expect(schema.safeParse(withSet({ [field]: null })).success).toBe(false)
      }
    }
  })

  it('should_refuseDecimalArtefacts_when_measuredWouldOtherwiseRoundThemAway', () => {
    // Given
    const schema = measurementCreateSchema()
    // When / Then
    expect(schema.safeParse({ measuredOn: '2026-09-29', weightKg: 80.1 + 0.3 }).success).toBe(false)
    expect(schema.safeParse({ measuredOn: '2026-09-29', waistCm: 80.1 + 0.3 }).success).toBe(false)
    expect(schema.safeParse({ measuredOn: '2026-09-29', weightKg: 80.3 }).success).toBe(true)
  })

  it('should_validateTopLevelFields', () => {
    // Given / When / Then
    expect(full.safeParse({ ...valid, performedOn: '2026-02-30' }).success).toBe(false)
    expect(full.safeParse({ ...valid, performedOn: undefined }).success).toBe(false)
    expect(full.safeParse({ ...valid, perceivedEffort: 0 }).success).toBe(false)
    expect(full.safeParse({ ...valid, perceivedEffort: 11 }).success).toBe(false)
    expect(full.safeParse({ ...valid, perceivedEffort: 10 }).success).toBe(true)
    expect(full.safeParse({ ...valid, status: 'OPEN' }).success).toBe(false)
    expect(full.safeParse({ ...valid, id: 'not-a-uuid' }).success).toBe(false)
    expect(full.safeParse({ ...valid, startedAt: '2026-09-29T10:00:00' }).success).toBe(false)
    expect(full.safeParse({ ...valid, startedAt: '2026-09-29T10:00:00+02:00', completedAt: '2026-09-29T11:00:00Z' }).success).toBe(true)
    expect(full.safeParse({ ...valid, place: '' }).success).toBe(false)
  })

  it('should_rejectCompletedAt_when_statusIsDraft', () => {
    // Given a draft is not finished, so a completion instant on it would record something false
    const draft = { ...valid, status: 'DRAFT', completedAt: '2026-09-29T11:00:00Z' }
    // When / Then
    expect(full.safeParse(draft).success).toBe(false)
    expect(full.safeParse({ ...valid, status: 'DRAFT' }).success).toBe(true)
  })

  it('should_acceptKindOptionally_and_rejectUnknownKind', () => {
    // Given / When / Then
    expect(full.safeParse({ ...valid, exercises: [{ ...exercise, kind: 'HOLD' }] }).success).toBe(true)
    expect(full.safeParse({ ...valid, exercises: [{ ...exercise, kind: 'YOGA' }] }).success).toBe(false)
  })

  it('should_refuseNegativeDurationAndKeepZero_when_creating', () => {
    // Given / When / Then
    expect(idOnly.safeParse({ ...valid, durationSeconds: -1 }).success).toBe(false)
    for (const ok of [0, 1, undefined]) expect(idOnly.safeParse({ ...valid, durationSeconds: ok }).success, String(ok)).toBe(true)
  })

  it('should_refuseNegativeAndKeepZero_when_parsingSetMeasures', () => {
    // Given
    const fields = ['reps', 'durationSeconds', 'distanceKm', 'rpm', 'restSeconds'] as const
    // When / Then
    for (const field of fields) {
      for (const schema of [idOnly, full]) {
        const refused = schema.safeParse(withSet({ [field]: field === 'distanceKm' ? -0.001 : -1 }))
        expect(refused.success, field).toBe(false)
        expect(refused.error?.issues[0]?.path).toEqual(['exercises', 0, 'sets', 0, field])
        expect(schema.safeParse(withSet({ [field]: 0 })).success, field).toBe(true)
        expect(schema.safeParse(withSet({ [field]: undefined })).success, field).toBe(true)
      }
    }
  })

  it('should_acceptNegativeWeight_when_loadIsAssisted', () => {
    // Given / When / Then
    expect(full.safeParse(withSet({ weightKg: -20 })).success).toBe(true)
    expect(idOnly.safeParse(withSet({ distanceKm: 0.001 })).success).toBe(true)
  })
})

describe('routineDraftSchema', () => {
  const ROUTINE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d'

  it('should_defaultToPreview_when_onlyTheRoutineIsGiven', () => {
    // Given / When
    const parsed = routineDraftSchema(false).parse({ routineId: ROUTINE }) as { dryRun: boolean }
    // Then
    expect(parsed.dryRun).toBe(true)
  })

  it('should_offerPlaceByNameOnlyWithPlacesRead_when_choosingTheVariant', () => {
    // Given
    const input = { routineId: ROUTINE, place: 'Home gym' }
    // When / Then
    expect(routineDraftSchema(true).safeParse(input).success).toBe(true)
    expect(routineDraftSchema(false).safeParse(input).success).toBe(false)
  })

  it('should_rejectBothPlaceFields_when_bothAreGiven', () => {
    // Given / When / Then
    expect(routineDraftSchema(true).safeParse({ routineId: ROUTINE, placeId: PLACE, place: 'Home gym' }).success).toBe(false)
  })

  it('should_boundTheNoteAt2000_when_parsing', () => {
    // Given / When / Then
    expect(routineDraftSchema(true).safeParse({ routineId: ROUTINE, note: 'x'.repeat(2000) }).success).toBe(true)
    expect(routineDraftSchema(true).safeParse({ routineId: ROUTINE, note: 'x'.repeat(2001) }).success).toBe(false)
  })

  it('should_rejectUnknownKeysAndBadIds_when_parsing', () => {
    // Given / When / Then
    expect(routineDraftSchema(true).safeParse({ routineId: ROUTINE, dryrun: false }).success).toBe(false)
    expect(routineDraftSchema(true).safeParse({ routineId: 'x' }).success).toBe(false)
    expect(routineDraftSchema(true).safeParse({ routineId: ROUTINE, id: 'x' }).success).toBe(false)
  })
})

describe('sessionCompleteSchema', () => {
  const SESSION = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5e'

  it('should_defaultToPreviewAndAcceptNoEffort_when_onlyTheIdIsGiven', () => {
    // Given / When
    const parsed = sessionCompleteSchema.parse({ id: SESSION })
    // Then
    expect(parsed.dryRun).toBe(true)
    expect(parsed.perceivedEffort).toBeUndefined()
  })

  it('should_boundEffortToAnIntegerOneToTen_when_parsing', () => {
    // Given / When / Then
    for (const ok of [1, 10]) expect(sessionCompleteSchema.safeParse({ id: SESSION, perceivedEffort: ok }).success).toBe(true)
    for (const bad of [0, 11, 5.5]) expect(sessionCompleteSchema.safeParse({ id: SESSION, perceivedEffort: bad }).success).toBe(false)
  })

  it('should_refuseConfirm_when_expectedVersionIsMissing', () => {
    // Given / When
    const parsed = sessionCompleteSchema.safeParse({ id: SESSION, dryRun: false })
    // Then
    expect(parsed.success).toBe(false)
    expect(parsed.error?.issues[0]?.message).toBe(EXPECTED_VERSION_MESSAGE)
  })

  it('should_acceptPreview_when_expectedVersionIsMissing', () => {
    // Given / When
    const parsed = sessionCompleteSchema.safeParse({ id: SESSION })
    // Then
    expect(parsed.success).toBe(true)
    expect(parsed.data?.dryRun).toBe(true)
  })

  it('should_refuseNegativeVersion_when_given', () => {
    // Given / When / Then
    expect(sessionCompleteSchema.safeParse({ id: SESSION, dryRun: false, expectedVersion: -1 }).success).toBe(false)
  })

  it('should_rejectUnknownKeysAndBadIds_when_parsing', () => {
    // Given / When / Then
    expect(sessionCompleteSchema.safeParse({ id: SESSION, completedAt: '2026-09-29T11:00:00Z' }).success).toBe(false)
    expect(sessionCompleteSchema.safeParse({ id: 'x' }).success).toBe(false)
  })
})

describe('measurementCreateSchema', () => {
  const schema = measurementCreateSchema()
  const ok = { measuredOn: '2026-09-29', weightKg: 80.5 }

  it('should_applyDefaults_when_onlyDateAndOneValueAreGiven', () => {
    // Given / When
    const parsed = schema.parse(ok) as { dryRun: boolean }
    // Then
    expect(parsed.dryRun).toBe(true)
  })

  it('should_requireAtLeastOneMeasuredValue_when_onlyANoteIsGiven', () => {
    // Given / When / Then
    expect(schema.safeParse({ measuredOn: '2026-09-29', note: 'x' }).success).toBe(false)
    expect(schema.safeParse({ measuredOn: '2026-09-29' }).success).toBe(false)
  })

  it('should_holdEveryValueToItsBoundsAndPrecision_when_parsing', () => {
    // Given
    const cases: [string, number[], number[]][] = [
      ['weightKg', [20, 80.12, 500], [19.99, 500.01, 80.123]],
      ['bodyFatPercent', [1, 20.1, 75], [0.9, 75.1, 20.15]],
      ...['waistCm', 'chestCm', 'hipCm', 'armCm', 'thighCm', 'neckCm'].map((f): [string, number[], number[]] => [f, [10, 80.1, 300], [9.9, 300.1, 80.15]]),
    ]
    // When / Then
    for (const [field, good, bad] of cases) {
      for (const v of good) expect(schema.safeParse({ measuredOn: '2026-09-29', [field]: v }).success, `${field}=${String(v)}`).toBe(true)
      for (const v of bad) expect(schema.safeParse({ measuredOn: '2026-09-29', [field]: v }).success, `${field}=${String(v)}`).toBe(false)
    }
  })

  it('should_boundTheNoteAndRejectUnknownKeys_when_parsing', () => {
    // Given / When / Then
    expect(schema.safeParse({ ...ok, note: 'x'.repeat(1000) }).success).toBe(true)
    expect(schema.safeParse({ ...ok, note: 'x'.repeat(1001) }).success).toBe(false)
    expect(schema.safeParse({ ...ok, heightCm: 180 }).success).toBe(false)
  })

  it('should_leaveTheFutureDateRuleToTheServer_when_parsing', () => {
    // Given / When / Then
    expect(schema.safeParse({ measuredOn: '2999-01-01', weightKg: 80 }).success).toBe(true)
  })
})

describe('sessionUpdateSchema', () => {
  const SESSION = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5e'
  const withPlaces = sessionUpdateSchema(true)
  const withoutPlaces = sessionUpdateSchema(false)

  it('should_refuseEmptyNote_when_updating', () => {
    // Given / When
    const parsed = withPlaces.safeParse({ id: SESSION, note: '' })
    // Then
    expect(parsed.success).toBe(false)
  })

  it('should_refuseUpdate_when_noFieldIsNamed', () => {
    // Given / When
    const parsed = withPlaces.safeParse({ id: SESSION })
    // Then
    expect(parsed.success).toBe(false)
    expect(parsed.error?.issues[0]?.message).toBe('Name at least one field to change.')
  })

  it('should_refuseUpdateConfirm_when_expectedVersionIsMissing', () => {
    // Given / When
    const parsed = withPlaces.safeParse({ id: SESSION, note: 'x', dryRun: false })
    // Then
    expect(parsed.success).toBe(false)
    expect(parsed.error?.issues[0]?.message).toBe(EXPECTED_VERSION_MESSAGE)
  })

  it('should_refuseBothPlaces_when_updating', () => {
    // Given / When
    const parsed = withPlaces.safeParse({ id: SESSION, place: 'Gym', placeId: PLACE })
    // Then
    expect(parsed.success).toBe(false)
    expect(parsed.error?.issues[0]?.message).toBe('Give at most one of placeId or place.')
  })

  it('should_acceptClearOnly_when_updating', () => {
    // Given / When / Then
    expect(withPlaces.safeParse({ id: SESSION, clearFields: ['note'] }).success).toBe(true)
  })

  it('should_refuseSetAndCleared_when_updating', () => {
    // Given / When
    const noteBoth = withPlaces.safeParse({ id: SESSION, note: 'x', clearFields: ['note'] })
    // Then
    expect(noteBoth.success).toBe(false)
    expect(noteBoth.error?.issues[0]?.message).toContain('note')
    expect(withPlaces.safeParse({ id: SESSION, placeId: PLACE, clearFields: ['placeId'] }).success).toBe(false)
    expect(withPlaces.safeParse({ id: SESSION, place: 'Gym', clearFields: ['placeId'] }).success).toBe(false)
  })

  it('should_refuseClearFields_when_unknownOrEmpty', () => {
    // Given / When / Then
    expect(withPlaces.safeParse({ id: SESSION, clearFields: ['performedOn'] }).success).toBe(false)
    expect(withPlaces.safeParse({ id: SESSION, clearFields: [] }).success).toBe(false)
  })

  it('should_rejectPlace_when_tokenLacksPlacesRead', () => {
    // Given / When / Then
    expect(withoutPlaces.safeParse({ id: SESSION, place: 'Gym' }).success).toBe(false)
    expect(withoutPlaces.safeParse({ id: SESSION, placeId: PLACE }).success).toBe(true)
  })

  it('should_refuseEffort_when_outOfRange', () => {
    // Given / When / Then
    for (const bad of [0, 11]) expect(withPlaces.safeParse({ id: SESSION, perceivedEffort: bad }).success).toBe(false)
    for (const ok of [1, 10]) expect(withPlaces.safeParse({ id: SESSION, perceivedEffort: ok }).success).toBe(true)
  })

  it('should_refuseStatusOrCompletedAt_when_given', () => {
    // Given / When / Then
    expect(withPlaces.safeParse({ id: SESSION, note: 'x', status: 'DRAFT' }).success).toBe(false)
    expect(withPlaces.safeParse({ id: SESSION, note: 'x', completedAt: '2026-09-29T08:00:00Z' }).success).toBe(false)
  })

  it('should_refuseNegativeDurationAndKeepZero_when_updating', () => {
    // Given / When / Then
    expect(withPlaces.safeParse({ id: SESSION, durationSeconds: -1 }).success).toBe(false)
    for (const ok of [0, 1]) expect(withPlaces.safeParse({ id: SESSION, durationSeconds: ok }).success, String(ok)).toBe(true)
  })

  it('should_keepZeroDurationAsTheOnlyChange_when_updating', () => {
    // Given
    const input = { id: SESSION, durationSeconds: 0 }
    // When
    const parsed = withPlaces.parse(input)
    // Then
    expect(parsed.durationSeconds).toBe(0)
    expect(withoutPlaces.safeParse(input).success).toBe(true)
    expect(withPlaces.safeParse({ id: SESSION, durationSeconds: -1 }).success).toBe(false)
  })

  it('should_acceptZeroDuration_when_confirmingUpdate', () => {
    // Given
    const input = { id: SESSION, durationSeconds: 0, dryRun: false, expectedVersion: 3 }
    // When / Then
    expect(withPlaces.safeParse(input).success).toBe(true)
  })
})
