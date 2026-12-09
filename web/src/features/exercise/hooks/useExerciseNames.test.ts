import { describe, expect, it } from 'vitest'
import { exerciseHeading } from './useExerciseNames'
import type { CatalogueExercise } from '../catalogue'

const dummyCatalogue: CatalogueExercise = {
  id: '018f0000-0000-7000-8000-000000000001',
  name: 'Barbell Bench Press',
  equipment: 'barbell',
  primaryMuscles: ['chest'],
  secondaryMuscles: ['triceps'],
  instructions: [],
  category: 'strength',
  level: 'intermediate',
  force: 'push',
  mechanic: 'compound',
  source: null,
  ownerId: null,
  defaultKind: 'STRENGTH',
  licenseCode: null,
  licenseAuthor: null,
  sourceUrl: null,
  imagePaths: [],
  version: 1,
}

describe('exerciseHeading', () => {
  it('should_returnCustomName_when_noExerciseIdIsPresent', () => {
    expect(exerciseHeading({ exerciseId: null, customName: 'My Special Press' }, {}, true)).toBe(
      'My Special Press',
    )
  })

  it('should_returnExerciseFallback_when_noExerciseIdAndNoCustomName', () => {
    expect(exerciseHeading({ exerciseId: null, customName: null }, {}, true)).toBe('Exercise')
  })

  it('should_returnResolving_when_exerciseIdPresentAndNotLoaded', () => {
    expect(
      exerciseHeading(
        { exerciseId: '018f0000-0000-7000-8000-000000000001', customName: null },
        {},
        false,
      ),
    ).toBe('Resolving exercise name…')
  })

  it('should_returnCatalogueName_when_loaded', () => {
    expect(
      exerciseHeading(
        { exerciseId: '018f0000-0000-7000-8000-000000000001', customName: null },
        { '018f0000-0000-7000-8000-000000000001': dummyCatalogue },
        true,
      ),
    ).toBe('Barbell Bench Press')
  })

  it('should_fallbackToCustomNameOrExercise_when_loadedButMissingFromCatalogue', () => {
    expect(
      exerciseHeading(
        { exerciseId: 'missing-id', customName: 'Fallback Custom' },
        {},
        true,
      ),
    ).toBe('Fallback Custom')
    expect(
      exerciseHeading(
        { exerciseId: 'missing-id', customName: null },
        {},
        true,
      ),
    ).toBe('Exercise')
  })
})
