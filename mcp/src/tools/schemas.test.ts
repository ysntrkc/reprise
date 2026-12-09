import { describe, expect, it } from 'vitest'
import * as z from 'zod/v4'
import {
  daysBefore,
  dryRunField,
  EXACTLY_ONE_EXERCISE,
  exactlyOneExercise,
  exerciseNameField,
  placeNameField,
  PREVIEW_ID_MESSAGE,
  previewIdField,
  requirePreviewId,
  utcToday,
} from './schemas.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'

describe('dryRunField', () => {
  it('should_defaultToTrueAndDescribeSaving_when_givenNoWording', () => {
    // Given
    const field = dryRunField()
    // When / Then
    expect(field.parse(undefined)).toBe(true)
    expect(field.description).toBe('True (the default) previews without saving. Set false to save.')
  })

  it('should_useTheToolsWording_when_given', () => {
    // Given / When
    const field = dryRunField('without deleting', 'delete')
    // Then
    expect(field.description).toBe('True (the default) previews without deleting. Set false to delete.')
  })
})

describe('previewIdField', () => {
  it('should_beAnOptionalUuidNamingTheRecord_when_built', () => {
    // Given
    const field = previewIdField('Session')
    // When / Then
    expect(field.parse(undefined)).toBeUndefined()
    expect(field.safeParse('not-a-uuid').success).toBe(false)
    expect(field.description).toBe('Session id. Use the id from a preview when confirming; omit it to have one generated.')
  })
})

describe('requirePreviewId', () => {
  it('should_refuseOnlyAConfirmWithoutAnId_when_refining', () => {
    // Given
    const schema = z.strictObject({ id: previewIdField('Entry'), dryRun: dryRunField() }).refine(requirePreviewId, PREVIEW_ID_MESSAGE)
    // When / Then
    expect(schema.safeParse({}).success).toBe(true)
    expect(schema.safeParse({ dryRun: false, id: ID }).success).toBe(true)
    expect(schema.safeParse({ dryRun: false }).error?.issues[0]?.message).toBe('To save, pass the id from the preview (dryRun: false needs id).')
  })
})

describe('exactlyOneExercise', () => {
  it('should_acceptExactlyOneOfIdOrName_when_refining', () => {
    // Given / When / Then
    expect(exactlyOneExercise({ exerciseId: ID })).toBe(true)
    expect(exactlyOneExercise({ exerciseName: 'Row' })).toBe(true)
    expect(exactlyOneExercise({})).toBe(false)
    expect(exactlyOneExercise({ exerciseId: ID, exerciseName: 'Row' })).toBe(false)
    expect(EXACTLY_ONE_EXERCISE).toBe('Give exactly one of exerciseId or exerciseName.')
  })
})

describe('name fields', () => {
  it('should_boundAndDescribeByNameInput_when_shared', () => {
    // Given / When / Then
    expect(exerciseNameField.description).toBe('Exercise name to look up; use exerciseId when you have it.')
    expect(placeNameField.description).toBe('Place name to look up; use placeId when you have it.')
    expect(exerciseNameField.safeParse('').success).toBe(false)
    expect(placeNameField.safeParse('x'.repeat(101)).success).toBe(false)
    expect(placeNameField.parse(undefined)).toBeUndefined()
  })
})

describe('UTC calendar days', () => {
  it('should_countBackWholeUtcDays_when_crossingAMonthAndALeapDay', () => {
    // Given / When / Then
    expect(daysBefore('2024-03-01', 1)).toBe('2024-02-29')
    expect(daysBefore('2026-10-13', 29)).toBe('2026-09-14')
    expect(daysBefore('2026-10-13', 0)).toBe('2026-10-13')
  })

  it('should_giveTodayAsAnIsoDate_when_asked', () => {
    // Given / When / Then
    expect(utcToday()).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(utcToday()).toBe(new Date().toISOString().slice(0, 10))
  })
})
