import { describe, expect, it } from 'vitest'
import { EXPECTED_VERSION_MESSAGE } from './confirm.js'
import { setEditSchema } from './setEditSchemas.js'

const S = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f6001'
const parse = (a: Record<string, unknown>) => setEditSchema.safeParse({ sessionId: S, ...a })
const messages = (r: ReturnType<typeof parse>) => (r.success ? [] : r.error.issues.map((i) => i.message))

describe('setEditSchema', () => {
  it('should_defaultToDryRun_when_aChangeIsGiven', () => {
    // Given / When
    const r = parse({ changeSets: [{ exercise: 1, set: 2, weightKg: 85 }] })
    // Then
    expect(r.success && r.data.dryRun).toBe(true)
  })

  it('should_acceptNullAsClear_when_aClearableFieldIsNamed', () => {
    // Given / When / Then
    expect(parse({ changeSets: [{ exercise: 1, set: 1, rir: null, note: null, weightKg: null }] }).success).toBe(true)
  })

  it('should_refuseNull_when_setTypePerSideOrCompletedIsCleared', () => {
    // Given / When / Then
    for (const field of ['setType', 'perSide', 'completed']) {
      expect(parse({ changeSets: [{ exercise: 1, set: 1, [field]: null }] }).success).toBe(false)
    }
  })

  it('should_refuse_when_noListHasAnEntry', () => {
    // Given / When / Then
    expect(parse({}).success).toBe(false)
    expect(parse({ changeSets: [], addSets: [], removeSets: [] }).success).toBe(false)
  })

  it('should_refuse_when_aChangeNamesNoField', () => {
    // Given / When / Then
    expect(parse({ changeSets: [{ exercise: 1, set: 1 }] }).success).toBe(false)
  })

  it('should_refuse_when_aChangeOrAddGivesBothRirAndRpe', () => {
    // Given / When / Then
    expect(parse({ changeSets: [{ exercise: 1, set: 1, rir: 2, rpe: 8 }] }).success).toBe(false)
    expect(parse({ addSets: [{ exercise: 1, rir: 2, rpe: 8 }] }).success).toBe(false)
  })

  it('should_refuseOutOfRangeValues_when_editing', () => {
    // Given / When / Then
    for (const bad of [{ reps: -1 }, { weightKg: 10000 }, { weightKg: 80.123 }, { rpe: 5 }, { rir: 11 }, { repsLabel: '' }, { repsLabel: 'x'.repeat(21) }, { note: 'x'.repeat(256) }]) {
      expect(parse({ addSets: [{ exercise: 1, ...bad }] }).success).toBe(false)
    }
    expect(parse({ removeSets: [{ exercise: 0, set: 1 }] }).success).toBe(false)
  })

  it('should_refuseMoreThanFiftyEntries_when_aListIsTooLong', () => {
    // Given
    const many = Array.from({ length: 51 }, (_, i) => ({ exercise: 1, set: i + 1 }))
    // When / Then
    expect(parse({ removeSets: many }).success).toBe(false)
  })

  it('should_requireExpectedVersion_when_confirming', () => {
    // Given / When
    const r = parse({ dryRun: false, removeSets: [{ exercise: 1, set: 1 }] })
    // Then
    expect(messages(r)).toContain(EXPECTED_VERSION_MESSAGE)
  })

  it('should_refuseUnknownKeys_when_parsing', () => {
    // Given / When / Then
    expect(parse({ addSets: [{ exercise: 1, reps: 5, weight: 80 }] }).success).toBe(false)
  })
})
