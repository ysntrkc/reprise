import { describe, expect, it } from 'vitest'
import { formatExercise, formatExercisePage } from './exercises.js'

const ID = '0199aaaa-0000-7000-8000-000000000001'

function clean(t: string) {
  expect(t).not.toContain('undefined')
  expect(t).not.toContain('null')
  expect(t).not.toContain('{')
}

describe('formatExercisePage', () => {
  it('should_say_none_found_when_page_is_empty', () => {
    // Given / When
    const t = formatExercisePage({ items: [], hasMore: false })
    // Then
    expect(t).toBe('No exercises found.')
  })

  it('should_list_one_line_per_exercise_with_id_when_populated', () => {
    // Given
    const t = formatExercisePage({
      items: [
        { id: ID, name: 'Bench Press', equipment: 'barbell', category: 'strength', level: 'beginner', primaryMuscles: ['chest'], secondaryMuscles: ['triceps'], defaultKind: 'STRENGTH', source: 'USER' },
        { id: 'x2', name: 'Plank' },
      ],
      hasMore: false,
    })
    // Then
    const lines = t.split('\n').filter((l) => l.includes(ID) || l.includes('x2'))
    expect(lines).toHaveLength(2)
    expect(lines[0]).toContain('Bench Press')
    expect(lines[0]).toContain('barbell')
    expect(lines[0]).toContain('chest')
    expect(lines[0]).toContain('triceps')
    clean(t)
  })

  it('should_end_with_cursor_cue_when_more_pages', () => {
    // Given / When
    const t = formatExercisePage({ items: [{ id: ID, name: 'Row' }], nextCursor: 'CUR', hasMore: true })
    // Then
    expect(t).toContain('cursor: "CUR"')
  })

  it('should_handle_missing_items_when_response_is_bare', () => {
    // Given / When / Then
    expect(formatExercisePage({})).toBe('No exercises found.')
  })
})

describe('formatExercise', () => {
  it('should_number_instructions_and_show_fields_when_detail', () => {
    // Given
    const t = formatExercise({
      id: ID, name: 'Squat', force: 'push', level: 'intermediate', mechanic: 'compound', equipment: 'barbell', category: 'strength',
      defaultKind: 'STRENGTH', primaryMuscles: ['quadriceps'], secondaryMuscles: ['glutes'],
      instructions: ['Set the bar.', 'Descend.'], source: 'FREE_EXERCISE_DB', licenseCode: 'CC0',
    })
    // Then
    expect(t).toContain(ID)
    expect(t).toContain('Squat')
    expect(t).toContain('1. Set the bar.')
    expect(t).toContain('2. Descend.')
    expect(t).toContain('quadriceps')
    expect(t).toContain('CC0')
    clean(t)
  })

  it('should_omit_absent_fields_when_sparse', () => {
    // Given / When
    const t = formatExercise({ id: ID, name: 'Custom' })
    // Then
    expect(t).toContain('Custom')
    expect(t).not.toMatch(/instructions/i)
    clean(t)
  })
})
