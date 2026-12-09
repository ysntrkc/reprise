import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { computeBalance } from './balance'
import { CANONICAL_MUSCLES, muscleLabel } from './muscles'

const X = '018f0000-0000-7000-8000-000000000001'
const Y = '018f0000-0000-7000-8000-000000000002'
const Z = '018f0000-0000-7000-8000-000000000003'
const mirrored = (id: string, data: Record<string, unknown>): MirroredRow => ({
  id, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data,
})
const sets = (setType: string, count: number) => Array.from({ length: count }, () => ({ setType, completed: true }))
const entry = (exerciseId: string | null, kind: string, values: unknown[]) => ({ exerciseId, kind, sets: values })

// Shared fixture: 28 days 2026-09-08..2026-10-05; X chest/Triceps /shoulders,
// Y quadriceps/glutes/hamstrings, Z no muscles; S3 has no sets.
describe('training summary parity', () => {
  it('should_matchThePwaBalanceFixture_when_givenTheSharedFixture', () => {
    // Given
    const exercises = new Map([
      [X, mirrored(X, { primaryMuscles: ['chest', 'Triceps '], secondaryMuscles: ['shoulders'] })],
      [Y, mirrored(Y, { primaryMuscles: ['quadriceps'], secondaryMuscles: ['glutes', 'hamstrings'] })],
      [Z, mirrored(Z, { primaryMuscles: [], secondaryMuscles: [] })],
    ])
    const sessions = [
      mirrored('S1', { status: 'COMPLETED', performedOn: '2026-09-10', exercises: [
        entry(X, 'STRENGTH', [...sets('WORKING', 3), ...sets('WARMUP', 1)]),
        entry(Y, 'STRENGTH', [...sets('WORKING', 2), ...sets('FAILURE', 1)]),
      ] }),
      mirrored('S2', { status: 'COMPLETED', performedOn: '2026-09-24', exercises: [
        entry(X, 'STRENGTH', sets('DROP', 2)), entry(Y, 'CARDIO', sets('WORKING', 2)),
        entry(null, 'STRENGTH', sets('WORKING', 1)), entry(Z, 'STRENGTH', sets('WORKING', 1)),
      ] }),
      mirrored('S3', { status: 'COMPLETED', performedOn: '2026-10-05', exercises: [] }),
    ]
    // When
    const result = computeBalance(sessions, exercises, { year: 2026, month: 10, day: 5 }, 28)
    // Then
    expect(result.sessionsCounted).toBe(3)
    expect(result.ranked.map(({ muscle, setsPerWeek }) => [muscle, Number((setsPerWeek * 4).toFixed(1))]))
      .toEqual([['chest', 5], ['triceps', 5], ['quadriceps', 3], ['shoulders', 2.5], ['glutes', 1.5], ['hamstrings', 1.5]])
    expect(result.ranked.map(({ setsPerWeek }) => Number(setsPerWeek.toFixed(1)))).toEqual([1.3, 1.3, 0.8, 0.6, 0.4, 0.4])
    expect(result.unattributedSetsPerWeek * 4).toBe(2)
  })
})

describe('canonical muscles shared with the server', () => {
  it('should_matchJavaCanonicalMuscles_when_eitherCopyChanges', () => {
    // given: the server's copy, which decides the training summary's not-trained list
    const java = readFileSync(
      join(import.meta.dirname, '../../../../api/src/main/java/com/reprise/analytics/CanonicalMuscles.java'),
      'utf8',
    )
    const listBody = java.slice(java.indexOf('List.of('), java.indexOf(');', java.indexOf('List.of(')))
    // when
    const names = [...listBody.matchAll(/"([^"]+)"/g)].map((m) => m[1])
    // then: same names in the same order as the PWA's copy
    expect(names).toEqual([...CANONICAL_MUSCLES])
  })
})

type BalanceCase = {
  name: string
  sessions: MirroredRow[]
  exercises: Record<string, MirroredRow>
  today: Parameters<typeof computeBalance>[2]
  window: Parameters<typeof computeBalance>[3]
  expected: ReturnType<typeof computeBalance>
  roundedSetsPerWeek?: number[]
}

describe('contract/balance.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/balance.json'), 'utf8')) as {
    computeBalance: BalanceCase[]
    CANONICAL_MUSCLES: { name: string; expected: string[] }[]
    muscleLabel: { name: string; muscle: string; expected: string }[]
  }

  it.each(cases.computeBalance)('$name', ({ sessions, exercises, today, window, expected, roundedSetsPerWeek }) => {
    // Given / When
    const result = computeBalance(sessions, new Map(Object.entries(exercises)), today, window)
    // Then
    expect(result).toEqual(expected)
    if (roundedSetsPerWeek !== undefined) {
      expect(result.ranked.map(({ setsPerWeek }) => Number(setsPerWeek.toFixed(1)))).toEqual(roundedSetsPerWeek)
    }
  })

  it.each(cases.CANONICAL_MUSCLES)('$name', ({ expected }) => {
    expect(CANONICAL_MUSCLES).toEqual(expected)
  })

  it.each(cases.muscleLabel)('$name', ({ muscle, expected }) => {
    expect(muscleLabel(muscle)).toBe(expected)
  })
})
