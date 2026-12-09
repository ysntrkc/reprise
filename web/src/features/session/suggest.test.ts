import { describe, expect, it } from 'vitest'
import { parseExercise } from '../exercise/catalogue'
import { swapSuggestions } from './suggest'

const entry = (id: string, name: string, equipment: string, primaryMuscles = ['chest'], secondaryMuscles = ['triceps']) => parseExercise({
  id, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data: { name, equipment, primaryMuscles, secondaryMuscles },
})!

describe('swapSuggestions', () => {
  it('should_preferMatchingMovementAndGymEquipment_after_sharedMuscleCount', () => {
    const current = { ...entry('bench', 'Barbell Bench Press - Medium Grip', 'barbell', ['chest'], ['shoulders', 'triceps']), force: 'push', mechanic: 'compound' }
    const row = (id: string, name: string, equipment: string, force: string | null, mechanic: string | null, secondary = ['shoulders', 'triceps']) => ({
      ...entry(id, name, equipment, ['chest'], secondary), force, mechanic,
    })
    const catalogue = [current,
      row('pullover', 'Bent-Arm Dumbbell Pullover', 'dumbbell', 'pull', 'isolation'),
      row('bands', 'Bench Press - With Bands', 'bands', 'push', 'compound'),
      row('floor', 'Alternating Floor Press', 'kettlebells', 'push', 'compound'),
      row('dumbbell', 'Dumbbell Bench Press', 'dumbbell', 'push', 'compound'),
      row('machine', 'Machine Bench Press', 'machine', 'push', 'compound'),
      row('weak', 'A Chest Press', 'cable', 'push', 'compound', []),
      row('missing', 'A Missing Movement', 'cable', null, null),
      row('one', 'A One Match', 'body only', 'push', 'isolation'),
    ]
    expect(swapSuggestions(current, catalogue).map((e) => e.id)).toEqual(['dumbbell', 'machine', 'floor'])
    expect(swapSuggestions(current, catalogue.filter((e) => ['bands', 'one', 'missing', 'pullover', 'weak'].includes(e.id))).map((e) => e.id)).toEqual(['bands', 'one', 'missing'])
  })
  it('should_rankSharedMusclesThenNamesAndLimit_when_otherEquipmentSharesFirstMuscle', () => {
    // Given
    const current = entry('current', 'Bench', 'barbell')
    const catalogue = [current, entry('same', 'Same', 'barbell'), entry('wrong', 'Wrong', 'cable', ['back']), entry('z', 'Zulu', 'cable'), entry('a', 'Alpha', 'dumbbell'), entry('weak', 'Weak', 'machine', ['chest'], [])]
    // When / Then
    expect(swapSuggestions(current, catalogue).map((e) => e.id)).toEqual(['a', 'z', 'weak'])
    expect(swapSuggestions(null, catalogue)).toEqual([])
    expect(swapSuggestions({ ...current, primaryMuscles: [] }, catalogue)).toEqual([])
  })
})
