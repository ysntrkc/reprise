import { describe, expect, it } from 'vitest'
import { BODY_REGIONS, symptomLogSchema } from './symptomSchemas.js'

const base = { occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4 }

describe('symptomLogSchema', () => {
  it('should_listTheApis29Regions_when_defined', () => {
    // Given / When / Then: the copy of BodyRegion.java
    expect(BODY_REGIONS).toHaveLength(29)
    expect(BODY_REGIONS).toContain('ANKLE_FOOT_RIGHT')
    expect(BODY_REGIONS).toContain('OTHER')
  })

  it('should_defaultToAPreview_when_dryRunIsOmitted', () => {
    // Given / When
    const parsed = symptomLogSchema(true).parse(base)
    // Then
    expect(parsed.dryRun).toBe(true)
  })

  it.each([
    ['an unknown region', { bodyRegion: 'KNEE' }],
    ['severity above 10', { severity: 11 }],
    ['severity below 0', { severity: -1 }],
    ['a fractional severity', { severity: 4.5 }],
    ['an empty description', { description: '' }],
    ['a 2001-character description', { description: 'x'.repeat(2001) }],
    ['a 121-character custom exercise', { customExerciseName: 'x'.repeat(121) }],
    ['a non-date', { occurredOn: '2026-02-30' }],
    ['an unknown key', { tags: ['knee'] }],
    ['two exercise fields', { exerciseId: '0199a1b2-c3d4-7000-8000-000000000001', customExerciseName: 'Sled' }],
  ])('should_refuse_%s', (_label, change) => {
    // Given / When / Then
    expect(symptomLogSchema(true).safeParse({ ...base, ...change }).success).toBe(false)
  })

  it('should_refuseAnExerciseName_when_exercisesReadIsNotHeld', () => {
    // Given / When / Then
    expect(symptomLogSchema(false).safeParse({ ...base, exerciseName: 'Squat' }).success).toBe(false)
    expect(symptomLogSchema(true).safeParse({ ...base, exerciseName: 'Squat' }).success).toBe(true)
  })

  it('should_acceptTheBoundaries_when_atTheLimits', () => {
    // Given / When / Then
    expect(symptomLogSchema(false).safeParse({ ...base, severity: 0, description: 'x'.repeat(2000), customExerciseName: 'x'.repeat(120) }).success).toBe(true)
    expect(symptomLogSchema(false).safeParse({ ...base, severity: 10 }).success).toBe(true)
  })

  it('should_requireId_when_dryRunIsFalse', () => {
    // Given / When / Then
    expect(symptomLogSchema(true).safeParse({ ...base, dryRun: false }).success).toBe(false)
    expect(symptomLogSchema(true).safeParse({ ...base, dryRun: false, id: '0199a1b2-c3d4-7000-8000-000000000001' }).success).toBe(true)
  })
})
