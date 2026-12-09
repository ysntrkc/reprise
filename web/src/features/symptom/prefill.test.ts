import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import {
  customNameSnapshot,
  CUSTOM_NAME_MAX,
  type ExerciseLinkable,
  sessionPrefill,
} from './prefill'
import { symptomEntryInput } from './model'

describe('customNameSnapshot', () => {
  it('should_fitTheSymptomLimit_when_theSessionNameIsLongerThan120', () => {
    // Given: the longest name a session exercise may carry.
    const name = 'x'.repeat(160)

    // When
    const snapshot = customNameSnapshot(name)

    // Then: it is cut to the limit, and the form schema accepts it.
    expect(snapshot).toHaveLength(CUSTOM_NAME_MAX)
    expect(symptomEntryInput.safeParse({
      occurredOn: '2020-01-01',
      bodyRegion: 'KNEE_LEFT',
      severity: 2,
      customExerciseName: snapshot,
    }).success).toBe(true)
  })

  it('should_keepShortNamesAndNull_when_nothingNeedsCutting', () => {
    // Given/When/Then
    expect(customNameSnapshot('Rehab knee raise')).toBe('Rehab knee raise')
    expect(customNameSnapshot(undefined)).toBeNull()
    expect(customNameSnapshot(null)).toBeNull()
  })
})

describe('sessionPrefill', () => {
  const sessionId = '018f0000-0000-7000-8000-0000000000a1'
  const performedOn = '2026-09-23'
  const catalogueId = '018f0000-0000-7000-8000-0000000000c1'

  it('should_prefillSessionAndOccurredOn_when_linkingSessionAlone', () => {
    // Given/When
    const prefill = sessionPrefill(sessionId, performedOn)

    // Then
    expect(prefill).toEqual({
      occurredOn: performedOn,
      relatedSessionId: sessionId,
    })
  })

  it('should_prefillCatalogueExercise_when_exerciseHasExerciseId', () => {
    // Given
    const exercise = { exerciseId: catalogueId, customName: null }

    // When
    const prefill = sessionPrefill(sessionId, performedOn, exercise)

    // Then
    expect(prefill).toEqual({
      occurredOn: performedOn,
      relatedSessionId: sessionId,
      relatedExerciseId: catalogueId,
      customExerciseName: null,
    })
  })

  it('should_prefillCustomExerciseNameSnapshot_when_exerciseIsFreeText', () => {
    // Given
    const exercise = { exerciseId: null, customName: 'Uncatalogued carry' }

    // When
    const prefill = sessionPrefill(sessionId, performedOn, exercise)

    // Then
    expect(prefill).toEqual({
      occurredOn: performedOn,
      relatedSessionId: sessionId,
      relatedExerciseId: null,
      customExerciseName: 'Uncatalogued carry',
    })
  })

  it('should_cutLongCustomExerciseName_when_linkingFreeTextExerciseOver120Chars', () => {
    // Given
    const exercise = { exerciseId: null, customName: 'y'.repeat(160) }

    // When
    const prefill = sessionPrefill(sessionId, performedOn, exercise)

    // Then
    expect(prefill.customExerciseName).toHaveLength(CUSTOM_NAME_MAX)
    expect(prefill.relatedExerciseId).toBeNull()
  })
})

describe('contract/symptom-writes.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/symptom-writes.json'), 'utf8',
  )) as {
    customNameSnapshot: { name: string; input?: string | null; expected: string | null }[]
    sessionPrefill: {
      name: string; sessionId: string; performedOn: string
      exercise?: ExerciseLinkable | null; expected: unknown
    }[]
  }

  it.each(cases.customNameSnapshot)('customNameSnapshot: $name', ({ input, expected }) => {
    // When / Then
    expect(customNameSnapshot(input)).toBe(expected)
  })

  it.each(cases.sessionPrefill)('sessionPrefill: $name', ({ sessionId, performedOn, exercise, expected }) => {
    // When / Then
    expect(sessionPrefill(sessionId, performedOn, exercise)).toStrictEqual(expected)
  })
})
