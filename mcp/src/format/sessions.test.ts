import { describe, expect, it } from 'vitest'
import { formatLastValues, formatSession, formatSessionPage, formatSet } from './sessions.js'

const A = '0199aaaa-0000-7000-8000-00000000000a'
const B = '0199aaaa-0000-7000-8000-00000000000b'
const S = '0199aaaa-0000-7000-8000-0000000000ff'

function clean(t: string) {
  expect(t).not.toContain('undefined')
  expect(t).not.toContain('null')
  expect(t).not.toContain('{')
}

describe('formatSessionPage', () => {
  it('should_say_none_found_when_empty', () => {
    // Given / When / Then
    expect(formatSessionPage({ items: [], hasMore: false })).toBe('No workout sessions found.')
  })

  it('should_list_sessions_with_cue_when_more', () => {
    // Given
    const t = formatSessionPage({
      items: [{ id: S, performedOn: '2026-09-01', status: 'COMPLETED', exerciseCount: 4 }, { id: B }],
      nextCursor: 'C9', hasMore: true,
    })
    // Then
    expect(t).toContain(S)
    expect(t).toContain('2026-09-01')
    expect(t).toContain('COMPLETED')
    expect(t).toContain('4 exercises')
    expect(t).toContain('cursor: "C9"')
    clean(t)
  })
})

describe('formatSession', () => {
  it('should_numberExercisesAndShowVersion_when_detail', () => {
    // Given: exercises out of orderIndex order in the payload
    const t = formatSession({
      id: S, performedOn: '2026-09-01', version: 7,
      exercises: [
        { id: 'e2', exerciseId: B, customName: 'Row', orderIndex: 1, sets: [] },
        { id: 'e1', exerciseId: A, customName: 'Bench', orderIndex: 0, sets: [{ setIndex: 1, reps: 5 }, { setIndex: 0, reps: 8 }] },
      ],
    })
    // Then: the header carries the version, exercises are numbered in orderIndex order, sets in setIndex order
    expect(t.split('\n')[0]).toBe(`Session 2026-09-01 (id ${S}), version 7`)
    expect(t).toContain('#1 Bench')
    expect(t).toContain('#2 Row')
    expect(t.indexOf('#1 Bench')).toBeLessThan(t.indexOf('#2 Row'))
    expect(t).toContain('set 1: 8')
    expect(t).toContain('set 2: 5')
    expect(t.indexOf('set 1: 8')).toBeLessThan(t.indexOf('set 2: 5'))
  })

  it('should_sayVersionUnknown_when_theReadHasNoVersion', () => {
    // Given / When
    const t = formatSession({ id: S, performedOn: '2026-09-01' })
    // Then
    expect(t.split('\n')[0]).toBe(`Session 2026-09-01 (id ${S}), version unknown`)
  })

  it('should_render_ordered_exercises_and_sets_when_detail', () => {
    // Given
    const t = formatSession({
      id: S, performedOn: '2026-09-01', status: 'COMPLETED', durationSeconds: 3600, perceivedEffort: 7, note: 'felt fine',
      exercises: [
        { id: 'e1', exerciseId: A, customName: 'Bench', orderIndex: 0, kind: 'STRENGTH', targetSets: 3, targetReps: 5, targetWeightKg: 80, note: 'slow',
          sets: [
            { setIndex: 0, setType: 'WARMUP', reps: 8, weightKg: 40, perSide: true, completed: true },
            { setIndex: 1, setType: 'WORKING', reps: 5, weightKg: 82.5, rir: 2, completed: true },
          ] },
        { id: 'e2', exerciseId: B, orderIndex: 1, kind: 'CARDIO', sets: [{ setIndex: 0, durationSeconds: 600, distanceKm: 2.5, completed: true }] },
      ],
    })
    // Then
    expect(t).toContain(S)
    expect(t).toContain('3600 s')
    expect(t).toContain('felt fine')
    expect(t.indexOf('Bench')).toBeLessThan(t.indexOf(B))
    expect(t.indexOf('8 x 40 kg')).toBeLessThan(t.indexOf('5 x 82.5 kg'))
    expect(t).toContain('per side')
    expect(t).toContain('2.5 km')
    expect(t).toContain('600 s')
    clean(t)
  })

  it('should_number_sets_from_one_when_the_server_indexes_from_zero', () => {
    // Given the server renumbers sets densely from 0
    const t = formatSession({
      id: S,
      exercises: [{ id: 'e1', exerciseId: A, sets: [{ setIndex: 0, reps: 8 }, { setIndex: 1, reps: 5 }] }],
    })
    // Then the text counts the way the preview and a person do
    expect(t).toContain('set 1: 8')
    expect(t).toContain('set 2: 5')
    expect(t).not.toContain('set 0:')
  })

  it('should_printPerSetPlan_when_anExerciseHasTargetSetReps', () => {
    // Given
    const t = formatSession({
      id: S,
      performedOn: '2026-09-01',
      exercises: [
        { id: 'e1', exerciseId: A, customName: 'Bench', orderIndex: 0, kind: 'STRENGTH', targetSetReps: ['12', '10', '8'], sets: [] },
      ],
    })
    // Then
    expect(t).toContain('plan 12 / 10 / 8')
    clean(t)
  })

  it('should_render_header_only_when_no_exercises', () => {
    // Given / When
    const t = formatSession({ id: S })
    // Then
    expect(t).toContain(S)
    clean(t)
  })
})

describe('formatSet', () => {
  it('should_say_the_server_default_when_a_previewed_set_leaves_perSide_out', () => {
    // Given a set to be written without perSide, which the server makes per hand on a dumbbell exercise
    // When / Then
    expect(formatSet({ reps: 5, weightKg: 20 })).toContain('5 x 20 kg (per hand if a dumbbell exercise)')
    expect(formatSet({ reps: 5, weightKg: 20, perSide: false })).not.toContain('per hand')
  })
})

describe('formatLastValues', () => {
  it('should_follow_requested_order_and_match_by_exercise_id', () => {
    // Given
    const t = formatLastValues(
      { items: [
        { exerciseId: B, sessionId: S, performedOn: '2026-08-30', topSet: { reps: 5, weightKg: 100 }, sets: [{ reps: 5, weightKg: 100 }, { reps: 3, weightKg: 110 }] },
      ] },
      [A, B],
    )
    // Then
    expect(t.indexOf(A)).toBeLessThan(t.indexOf(B))
    expect(t).toContain('2026-08-30')
    expect(t).toContain('5 x 100 kg')
    expect(t).toContain('3 x 110 kg')
    clean(t)
  })

  it('should_say_no_visible_completed_history_when_id_absent', () => {
    // Given / When
    const t = formatLastValues({ items: [] }, [A])
    // Then
    expect(t).toContain(A)
    expect(t).toContain('no visible completed history')
    expect(t).not.toContain('no history')
  })

  it('should_handle_missing_items_when_bare', () => {
    // Given / When / Then
    expect(formatLastValues({}, [A])).toContain('no visible completed history')
  })
})
