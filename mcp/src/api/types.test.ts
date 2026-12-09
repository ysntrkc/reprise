import { describe, expect, it } from 'vitest'
import type { components } from './types.js'

type Schemas = components['schemas']

describe('generated API contract', () => {
  it('should_keep_cursor_page_shape_when_exercise_page_is_typed', () => {
    // Given
    const page: Schemas['CursorPageExerciseResponse'] = {
      items: [
        {
          id: '0195f0a0-0000-7000-8000-000000000001',
          name: 'Bench Press',
          equipment: 'barbell',
          category: 'strength',
          defaultKind: 'STRENGTH',
          level: 'intermediate',
          primaryMuscles: ['chest'],
          secondaryMuscles: ['triceps'],
          source: 'FREE_EXERCISE_DB',
        },
      ],
      nextCursor: 'abc',
      hasMore: true,
    }
    // When
    const first = page.items?.[0]
    // Then
    expect(first?.defaultKind).toBe('STRENGTH')
    expect(first?.source).toBe('FREE_EXERCISE_DB')
    expect(page.hasMore).toBe(true)
    expect(page.nextCursor).toBe('abc')
  })

  it('should_keep_last_values_shape_when_last_values_are_typed', () => {
    // Given
    const last: Schemas['LastValuesResponse'] = {
      items: [
        {
          exerciseId: '0195f0a0-0000-7000-8000-000000000001',
          sessionId: '0195f0a0-0000-7000-8000-000000000002',
          performedOn: '2026-09-01',
          sets: [],
        },
      ],
    }
    // When
    const item = last.items?.[0]
    // Then
    expect(item?.performedOn).toBe('2026-09-01')
    expect(item?.sets).toEqual([])
  })

  it('should_keep_progression_shape_when_progression_is_typed', () => {
    // Given
    const progression: Schemas['ProgressionResponse'] = {
      exerciseId: '0195f0a0-0000-7000-8000-000000000001',
      exerciseName: 'Bench Press',
      metric: 'TOP_SET_WEIGHT',
      unit: 'kg',
      points: [{ date: '2026-09-01', value: 80, sessionId: '0195f0a0-0000-7000-8000-000000000002' }],
      trend: { direction: 'UP', totalChange: 5, totalChangePercent: 6.7 },
    }
    // When
    const point = progression.points?.[0]
    // Then
    expect(progression.metric).toBe('TOP_SET_WEIGHT')
    expect(point?.value).toBe(80)
    expect(progression.trend?.direction).toBe('UP')
  })
})
