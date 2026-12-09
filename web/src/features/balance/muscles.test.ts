import { describe, expect, it } from 'vitest'
import { CANONICAL_MUSCLES, muscleLabel } from './muscles'

describe('muscles', () => {
  it('should_holdTheSeventeenCatalogueMuscles_when_read', () => {
    // Given / When / Then — the server-side pin is ExerciseFiltersIT.MUSCLES
    expect(CANONICAL_MUSCLES).toEqual([
      'abdominals', 'abductors', 'adductors', 'biceps', 'calves', 'chest', 'forearms', 'glutes',
      'hamstrings', 'lats', 'lower back', 'middle back', 'neck', 'quadriceps', 'shoulders', 'traps',
      'triceps',
    ])
  })

  it('should_capitaliseTheFirstLetter_when_labelling', () => {
    // Given / When / Then
    expect(muscleLabel('middle back')).toBe('Middle back')
    expect(muscleLabel('rotator cuff')).toBe('Rotator cuff')
    expect(muscleLabel('')).toBe('')
  })
})
