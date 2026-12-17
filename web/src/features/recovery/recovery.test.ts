import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { computeRecovery, recoveryState } from './recovery'

type Row = Pick<MirroredRow, 'id' | 'data'> & Partial<Pick<MirroredRow, 'deletedAt'>>
type RecoveryCase = {
  name: string
  now: string
  sessions: Row[]
  exercises: Row[]
  expected: {
    fatigue: Record<string, number>
    muscles?: Record<string, Record<string, number | boolean | string | null>>
    suggestions?: string[]
    hasRecentSession?: boolean
  }
}

const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/recovery.json'), 'utf8')) as {
  computeRecovery: RecoveryCase[]
  recoveryState: { name: string; fatigue: number; expected: string }[]
}
const mirror = (row: Row): MirroredRow => ({ version: 1, updatedAt: '', clientUpdatedAt: null, deletedAt: null, ...row })

describe('contract/recovery.json', () => {
  it.each(cases.computeRecovery)('$name', ({ sessions, exercises, now, expected }) => {
    // Given / When
    const byId = new Map(exercises.map((row) => [row.id, mirror(row)]))
    const result = computeRecovery(sessions.map(mirror), byId, new Date(now))
    // Then
    for (const [muscle, fatigue] of Object.entries(expected.fatigue)) {
      expect(result.muscles.find((row) => row.muscle === muscle)?.fatigue).toBeCloseTo(fatigue, 12)
    }
    for (const [muscle, metrics] of Object.entries(expected.muscles ?? {})) {
      expect(result.muscles.find((row) => row.muscle === muscle)).toMatchObject(metrics)
    }
    if (expected.suggestions !== undefined) expect(result).toMatchObject({ suggestions: expected.suggestions })
    if (expected.hasRecentSession !== undefined) expect(result).toMatchObject({ hasRecentSession: expected.hasRecentSession })
  })

  it.each(cases.recoveryState)('$name', ({ fatigue, expected }) => {
    expect(recoveryState(fatigue)).toBe(expected)
  })
})
