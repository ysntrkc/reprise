import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { parseIsoDate } from '../stats/dates'
import { strengthAfterBreak, type StrengthAfterBreak } from './retention'

type Row = Pick<MirroredRow, 'id' | 'data'> & Partial<Pick<MirroredRow, 'deletedAt'>>
type RetentionCase = { name: string; today: string; exerciseId: string; sessions: Row[]; expected: StrengthAfterBreak }

const cases = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../../contract/strength-retention.json'), 'utf8'),
) as { strengthAfterBreak: RetentionCase[] }
const mirror = (row: Row): MirroredRow => ({ version: 1, updatedAt: '', clientUpdatedAt: null, deletedAt: null, ...row })

describe('contract/strength-retention.json', () => {
  it.each(cases.strengthAfterBreak)('$name', ({ today, exerciseId, sessions, expected }) => {
    // Given
    const day = parseIsoDate(today)
    if (day === null) throw new Error(`bad case date ${today}`)
    // When
    const result = strengthAfterBreak(sessions.map(mirror), exerciseId, day)
    // Then
    expect(result).toEqual(expected)
  })
})

describe('strengthAfterBreak', () => {
  it('should_skipASessionWhoseShapeIsBroken_when_otherSessionsAreFine', () => {
    // Given: one row whose exercises are not a list, beside a valid session six weeks back
    const data = { status: 'COMPLETED', performedOn: '2026-12-10', exercises: 'x' } as unknown as MirroredRow['data']
    const broken = mirror({ id: 'broken', data })
    const fine = mirror({
      id: 'fine',
      data: {
        status: 'COMPLETED',
        performedOn: '2026-11-06',
        exercises: [{ exerciseId: 'press', sets: [{ weightKg: 100, reps: 1 }] }],
      },
    })
    // When
    const result = strengthAfterBreak([broken, fine], 'press', { year: 2026, month: 12, day: 18 })
    // Then: the broken row neither crashes the read nor counts as training
    expect(result).toMatchObject({ kind: 'RANGE', daysOff: 42, lowPercent: 85 })
  })
})
