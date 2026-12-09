import { describe, expect, it } from 'vitest'
import { EXPECTED_VERSION_MESSAGE } from './confirm.js'
import {
  isKept,
  MAX_NEW_ENTRIES,
  routineCreateSchema,
  routineDeleteSchema,
  routineFromSessionSchema,
  routineUpdateSchema,
  UPDATE_ROUTINE_FIELDS,
} from './routineSchemas.js'

const EX = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const PLACE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c'
const ROUTINE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d'
const SESSION = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5e'

const newEntry = { exerciseId: EX }
const validCreate = { name: 'Push Day', exercises: [newEntry] }

describe('routineCreateSchema', () => {
  const idOnly = routineCreateSchema(false, false)
  const withExercises = routineCreateSchema(true, false)
  const full = routineCreateSchema(true, true)

  it('should_applyDefaults_when_onlyRequiredFieldsAreGiven', () => {
    // Given
    const input = validCreate
    // When
    const parsed = idOnly.parse(input)
    // Then
    expect(parsed.dryRun).toBe(true)
    expect(parsed.name).toBe('Push Day')
    expect(parsed.exercises).toEqual([newEntry])
  })

  it('should_acceptByNameEntry_when_hasExercisesReadIsTrue', () => {
    // Given
    const byName = { name: 'Push Day', exercises: [{ exerciseName: 'Bench Press' }] }
    // When / Then
    expect(withExercises.safeParse(byName).success).toBe(true)
    expect(full.safeParse(byName).success).toBe(true)
  })

  it('should_refuseExerciseName_when_hasExercisesReadIsFalse', () => {
    // Given
    const byName = { name: 'Push Day', exercises: [{ exerciseName: 'Bench Press' }] }
    // When / Then
    expect(idOnly.safeParse(byName).success).toBe(false)
    expect(routineCreateSchema(false, true).safeParse(byName).success).toBe(false)
  })

  it('should_requireExactlyOneOfIdOrName_when_nameIsOffered', () => {
    // Given
    const both = { name: 'Push Day', exercises: [{ exerciseId: EX, exerciseName: 'Bench Press' }] }
    const neither = { name: 'Push Day', exercises: [{}] }
    // When / Then
    expect(full.safeParse(both).success).toBe(false)
    expect(full.safeParse(neither).success).toBe(false)
    expect(full.safeParse(validCreate).success).toBe(true)
  })

  it('should_refuseCustomName_when_creating', () => {
    // Given
    const withCustomName = { name: 'Push Day', exercises: [{ exerciseId: EX, customName: 'My Bench' }] }
    // When / Then
    expect(full.safeParse(withCustomName).success).toBe(false)
    expect(idOnly.safeParse(withCustomName).success).toBe(false)
  })

  it('should_refuseInvalidEntryCounts_when_creating', () => {
    // Given
    const entries = (n: number) => Array.from({ length: n }, () => newEntry)
    // When / Then
    expect(full.safeParse({ ...validCreate, exercises: entries(0) }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, exercises: entries(1) }).success).toBe(true)
    expect(full.safeParse({ ...validCreate, exercises: entries(MAX_NEW_ENTRIES) }).success).toBe(true)
    expect(full.safeParse({ ...validCreate, exercises: entries(MAX_NEW_ENTRIES + 1) }).success).toBe(false)
  })

  it('should_refuseInvalidTargetFields_when_creating', () => {
    // Given / When / Then
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetSets: 101 }] }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetSets: 100 }] }).success).toBe(true)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetSets: 0 }] }).success).toBe(true)

    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetReps: '' }] }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetReps: 'x'.repeat(21) }] }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetReps: 'x'.repeat(20) }] }).success).toBe(true)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetReps: '8-10' }] }).success).toBe(true)

    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetRestSeconds: -1 }] }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetRestSeconds: 0 }] }).success).toBe(true)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetRestSeconds: 32767 }] }).success).toBe(true)

    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetDurationSeconds: 0 }] }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, exercises: [{ exerciseId: EX, targetDurationSeconds: 1 }] }).success).toBe(true)
  })

  it('accepts targetWeightKg on a new entry and refuses a negative or three-decimal one', () => {
    // Given
    const valid40_1 = { ...validCreate, exercises: [{ exerciseId: EX, targetWeightKg: 40.1 }] }
    const valid61_23 = { ...validCreate, exercises: [{ exerciseId: EX, targetWeightKg: 61.23 }] }
    const negative = { ...validCreate, exercises: [{ exerciseId: EX, targetWeightKg: -1 }] }
    const threeDecimals = { ...validCreate, exercises: [{ exerciseId: EX, targetWeightKg: 1.234 }] }
    const tooLarge = { ...validCreate, exercises: [{ exerciseId: EX, targetWeightKg: 10000 }] }

    // When / Then
    expect(full.safeParse(valid40_1).success).toBe(true)
    expect(full.safeParse(valid61_23).success).toBe(true)
    expect(full.safeParse(negative).success).toBe(false)
    expect(full.safeParse(threeDecimals).success).toBe(false)
    expect(full.safeParse(tooLarge).success).toBe(false)
  })

  it('accepts targetSetReps and targetSetWeightsKg on a new entry and validates bounds', () => {
    // Given
    const valid = {
      ...validCreate,
      exercises: [{
        exerciseId: EX,
        targetSetReps: ['12', '10', '8'],
        targetSetWeightsKg: [60, null, 70.5],
      }],
    }
    const emptyReps = { ...validCreate, exercises: [{ exerciseId: EX, targetSetReps: [] }] }
    const badRepElement = { ...validCreate, exercises: [{ exerciseId: EX, targetSetReps: [''] }] }
    const tooLongRepElement = { ...validCreate, exercises: [{ exerciseId: EX, targetSetReps: ['x'.repeat(21)] }] }
    const emptyWeights = { ...validCreate, exercises: [{ exerciseId: EX, targetSetWeightsKg: [] }] }
    const negativeWeight = { ...validCreate, exercises: [{ exerciseId: EX, targetSetWeightsKg: [-1] }] }
    const threeDecWeight = { ...validCreate, exercises: [{ exerciseId: EX, targetSetWeightsKg: [1.234] }] }

    // When / Then
    expect(full.safeParse(valid).success).toBe(true)
    expect(full.safeParse(emptyReps).success).toBe(false)
    expect(full.safeParse(badRepElement).success).toBe(false)
    expect(full.safeParse(tooLongRepElement).success).toBe(false)
    expect(full.safeParse(emptyWeights).success).toBe(false)
    expect(full.safeParse(negativeWeight).success).toBe(false)
    expect(full.safeParse(threeDecWeight).success).toBe(false)
  })

  it('should_refusePlaceAndPlaceIdTogether_when_creating', () => {
    // Given
    const both = { ...validCreate, placeId: PLACE, place: 'Home Gym' }
    // When / Then
    expect(full.safeParse(both).success).toBe(false)
    expect(full.safeParse({ ...validCreate, placeId: PLACE }).success).toBe(true)
    expect(full.safeParse({ ...validCreate, place: 'Home Gym' }).success).toBe(true)
    expect(idOnly.safeParse({ ...validCreate, place: 'Home Gym' }).success).toBe(false)
    expect(idOnly.safeParse({ ...validCreate, placeId: PLACE }).success).toBe(true)
  })

  it('should_refuseInvalidName_when_creating', () => {
    // Given / When / Then
    expect(full.safeParse({ ...validCreate, name: 'x'.repeat(121) }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, name: 'x'.repeat(120) }).success).toBe(true)
    expect(full.safeParse({ ...validCreate, name: '   ' }).success).toBe(false)
    expect(full.safeParse({ ...validCreate, name: '' }).success).toBe(false)
  })
})

describe('routineUpdateSchema', () => {
  const idOnly = routineUpdateSchema(false, false)
  const full = routineUpdateSchema(true, true)

  it('should_acceptRoutineIdAndName_when_updating', () => {
    // Given
    const input = { routineId: ROUTINE, name: 'Upper Body B' }
    // When
    const result = full.safeParse(input)
    // Then
    expect(result.success).toBe(true)
    if (result.success) {
      expect(result.data.dryRun).toBe(true)
      expect(result.data.name).toBe('Upper Body B')
    }
  })

  it('should_refuseRoutineIdAlone_when_noFieldIsNamed', () => {
    // Given
    const input = { routineId: ROUTINE }
    // When
    const result = full.safeParse(input)
    // Then
    expect(result.success).toBe(false)
    expect(result.error?.issues[0]?.message).toBe('Name at least one field to change.')
  })

  it('should_refuseRemoveExercisesWithoutExercises_when_updating', () => {
    // Given
    const input = { routineId: ROUTINE, name: 'Upper Body', removeExercises: [1] }
    // When
    const result = full.safeParse(input)
    // Then
    expect(result.success).toBe(false)
    expect(result.error?.issues[0]?.message).toBe('To remove entries, give the full exercises list too.')
    expect(full.safeParse({ routineId: ROUTINE, removeExercises: [1] }).error?.issues.some((i) => i.message === 'To remove entries, give the full exercises list too.')).toBe(true)
  })

  it('should_refuseDuplicatePositionsInRemoveExercises_when_updating', () => {
    // Given
    const input = { routineId: ROUTINE, exercises: [{ from: 1 }], removeExercises: [2, 2] }
    // When
    const result = full.safeParse(input)
    // Then
    expect(result.success).toBe(false)
    expect(result.error?.issues[0]?.message).toBe('A position is listed twice in removeExercises.')
  })

  it('should_refuseKeptEntryCarryingExerciseId_when_updating', () => {
    // Given
    const input = { routineId: ROUTINE, exercises: [{ from: 1, exerciseId: EX }] }
    // When
    const result = full.safeParse(input)
    // Then
    expect(result.success).toBe(false)
  })

  it('should_acceptKeptEntryWithNullableFields_when_updating', () => {
    // Given
    const input = { routineId: ROUTINE, exercises: [{ from: 1, targetSets: null, note: null }] }
    // When
    const result = full.safeParse(input)
    // Then
    expect(result.success).toBe(true)
  })

  it('should_acceptTargetWeightKgOnKeptAndNewEntries_when_updating', () => {
    // Kept entry with starting weight or clearing it
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetWeightKg: 40.1 }] }).success).toBe(true)
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetWeightKg: null }] }).success).toBe(true)
    // New entry with starting weight
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ exerciseId: EX, targetWeightKg: 61.23 }] }).success).toBe(true)
    // Refuses invalid decimals or bounds on kept and new
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetWeightKg: 1.234 }] }).success).toBe(false)
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetWeightKg: -0.01 }] }).success).toBe(false)
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ exerciseId: EX, targetWeightKg: 1.234 }] }).success).toBe(false)
  })

  it('should_acceptTargetSetRepsAndTargetSetWeightsKgOnKeptAndNewEntries_when_updating', () => {
    // Kept entry with per-set targets or clearing them
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetSetReps: ['12', '10', '8'] }] }).success).toBe(true)
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetSetReps: null }] }).success).toBe(true)
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetSetWeightsKg: [60, null, 70] }] }).success).toBe(true)
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetSetWeightsKg: null }] }).success).toBe(true)
    // New entry with per-set targets
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ exerciseId: EX, targetSetReps: ['8', '8'], targetSetWeightsKg: [50, 50] }] }).success).toBe(true)
    // Refuses invalid bounds
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetSetReps: [] }] }).success).toBe(false)
    expect(full.safeParse({ routineId: ROUTINE, exercises: [{ from: 1, targetSetWeightsKg: [-1] }] }).success).toBe(false)
  })

  it('should_refuseInvalidFromIndex_when_updating', () => {
    // Given
    const input = { routineId: ROUTINE, exercises: [{ from: 0 }] }
    // When
    const result = full.safeParse(input)
    // Then
    expect(result.success).toBe(false)
  })

  it('should_refuseTooManyNewEntries_when_updating', () => {
    // Given
    const newEntries = (n: number) => Array.from({ length: n }, () => ({ exerciseId: EX }))
    // When / Then
    expect(full.safeParse({ routineId: ROUTINE, exercises: newEntries(MAX_NEW_ENTRIES) }).success).toBe(true)
    expect(full.safeParse({ routineId: ROUTINE, exercises: newEntries(MAX_NEW_ENTRIES + 1) }).success).toBe(false)
    // Kept entries do not count towards the new entries limit
    const mixed = [{ from: 1 }, ...newEntries(MAX_NEW_ENTRIES)]
    expect(full.safeParse({ routineId: ROUTINE, exercises: mixed }).success).toBe(true)
  })

  it('should_refuseConfirmWithoutExpectedVersion_when_dryRunIsFalse', () => {
    // Given
    const noVersion = { routineId: ROUTINE, name: 'New Name', dryRun: false }
    const withVersion = { routineId: ROUTINE, name: 'New Name', dryRun: false, expectedVersion: 3 }
    // When / Then
    const result = full.safeParse(noVersion)
    expect(result.success).toBe(false)
    expect(result.error?.issues[0]?.message).toBe(EXPECTED_VERSION_MESSAGE)
    expect(full.safeParse(withVersion).success).toBe(true)
  })

  it('should_refuseNullForNonNullableFields_when_updating', () => {
    // Given / When / Then
    expect(full.safeParse({ routineId: ROUTINE, name: null }).success).toBe(false)
    expect(full.safeParse({ routineId: ROUTINE, archived: null }).success).toBe(false)
  })

  it('should_acceptNullForNullableFields_when_updating', () => {
    // Given / When / Then
    expect(full.safeParse({ routineId: ROUTINE, description: null }).success).toBe(true)
    expect(full.safeParse({ routineId: ROUTINE, placeId: null }).success).toBe(true)
  })

  it('should_refusePlaceAndPlaceIdTogether_when_updating', () => {
    // Given / When / Then
    expect(full.safeParse({ routineId: ROUTINE, place: 'Home Gym', placeId: PLACE }).success).toBe(false)
    expect(full.safeParse({ routineId: ROUTINE, place: 'Home Gym', placeId: null }).success).toBe(false)
    expect(full.safeParse({ routineId: ROUTINE, place: 'Home Gym' }).success).toBe(true)
    expect(full.safeParse({ routineId: ROUTINE, placeId: PLACE }).success).toBe(true)
  })

  it('should_rejectPlace_when_placesReadScopeIsAbsent', () => {
    // Given / When / Then
    expect(idOnly.safeParse({ routineId: ROUTINE, place: 'Home Gym' }).success).toBe(false)
    expect(idOnly.safeParse({ routineId: ROUTINE, placeId: PLACE }).success).toBe(true)
  })
})

describe('routineDeleteSchema', () => {
  it('should_refuseConfirmWithoutExpectedVersion_when_deleting', () => {
    // Given
    const input = { routineId: ROUTINE, dryRun: false }
    // When
    const result = routineDeleteSchema.safeParse(input)
    // Then
    expect(result.success).toBe(false)
    expect(result.error?.issues[0]?.message).toBe(EXPECTED_VERSION_MESSAGE)
  })

  it('should_defaultToPreviewAndAcceptNoVersion_when_previewing', () => {
    // Given
    const input = { routineId: ROUTINE }
    // When
    const result = routineDeleteSchema.safeParse(input)
    // Then
    expect(result.success).toBe(true)
    expect(result.data?.dryRun).toBe(true)
    expect(result.data?.expectedVersion).toBeUndefined()
  })

  it('should_acceptConfirmWithExpectedVersion_when_deleting', () => {
    // Given
    const input = { routineId: ROUTINE, dryRun: false, expectedVersion: 2 }
    // When
    const result = routineDeleteSchema.safeParse(input)
    // Then
    expect(result.success).toBe(true)
  })
})

describe('routineFromSessionSchema', () => {
  it('should_refuseBlankName_when_fromSession', () => {
    // Given / When / Then
    expect(routineFromSessionSchema.safeParse({ sessionId: SESSION, name: '' }).success).toBe(false)
    expect(routineFromSessionSchema.safeParse({ sessionId: SESSION, name: '   ' }).success).toBe(false)
  })

  it('should_acceptSessionIdAlone_when_fromSession', () => {
    // Given
    const input = { sessionId: SESSION }
    // When
    const result = routineFromSessionSchema.safeParse(input)
    // Then
    expect(result.success).toBe(true)
    expect(result.data?.dryRun).toBe(true)
    expect(result.data?.sessionId).toBe(SESSION)
  })

  it('should_acceptValidNameAndDescription_when_fromSession', () => {
    // Given
    const input = { sessionId: SESSION, name: 'Leg Day', description: 'From heavy session' }
    // When
    const result = routineFromSessionSchema.safeParse(input)
    // Then
    expect(result.success).toBe(true)
    expect(result.data?.name).toBe('Leg Day')
    expect(result.data?.description).toBe('From heavy session')
  })
})

describe('isKept', () => {
  it('should_distinguishKeptFromNew_when_isKeptIsCalled', () => {
    // Given
    const kept = { from: 1 }
    const newlyAdded = { exerciseId: EX }
    // When / Then
    expect(isKept(kept)).toBe(true)
    expect(isKept(newlyAdded)).toBe(false)
  })
})

describe('UPDATE_ROUTINE_FIELDS', () => {
  it('should_listEveryUpdatableField_when_read', () => {
    // Given / When / Then
    expect(UPDATE_ROUTINE_FIELDS).toEqual(['name', 'description', 'placeId', 'place', 'archived', 'exercises'])
  })
})
