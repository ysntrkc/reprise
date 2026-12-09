import { describe, expect, it } from 'vitest'
import type { CatalogueExercise } from './catalogue'
import { deriveFacets } from './facets'

function exercise(overrides: Partial<CatalogueExercise>): CatalogueExercise {
  return {
    id: 'a',
    name: 'X',
    force: null,
    level: 'beginner',
    mechanic: null,
    equipment: 'barbell',
    category: 'strength',
    primaryMuscles: ['quadriceps'],
    secondaryMuscles: ['glutes'],
    instructions: [],
    source: 'CATALOGUE',
    ownerId: null,
    defaultKind: 'STRENGTH',
    licenseCode: null,
    licenseAuthor: null,
    sourceUrl: null,
    imagePaths: [],
    version: 0,
    ...overrides,
  }
}

describe('deriveFacets', () => {
  it('should_listEachValueOnce_when_rowsRepeatIt', () => {
    // given / when
    const facets = deriveFacets([exercise({}), exercise({ id: 'b' })])

    // then
    expect(facets.equipment).toEqual(['barbell'])
    expect(facets.categories).toEqual(['strength'])
  })

  it('should_sortEachListAlphabetically_when_severalValuesExist', () => {
    // given / when
    const facets = deriveFacets([
      exercise({ id: 'a', equipment: 'sled' }),
      exercise({ id: 'b', equipment: 'barbell' }),
      exercise({ id: 'c', equipment: 'cable' }),
    ])

    // then
    expect(facets.equipment).toEqual(['barbell', 'cable', 'sled'])
  })

  it('should_omitNulls_when_aRowHasNoValueForAFacet', () => {
    // given / when
    const facets = deriveFacets([exercise({ equipment: null, level: null })])

    // then
    expect(facets.equipment).toEqual([])
    expect(facets.levels).toEqual([])
  })

  it('should_listPrimaryMusclesOnly_when_rowsAlsoCarrySecondaries', () => {
    // given: `filterExercises` matches primaries only, so a secondary offered here would be a
    // facet option that always returns nothing.
    // when
    const facets = deriveFacets([exercise({ primaryMuscles: ['quadriceps'], secondaryMuscles: ['glutes'] })])

    // then
    expect(facets.muscles).toEqual(['quadriceps'])
  })

  it('should_returnEmptyLists_when_thereAreNoRows', () => {
    // given / when: a device that has not pulled yet.
    const facets = deriveFacets([])

    // then
    expect(facets).toEqual({ equipment: [], muscles: [], categories: [], levels: [] })
  })

  it('should_listEachLevelOnceSorted_when_rowsCarryDifferentLevels', () => {
    // given
    const rows = [
      exercise({ id: 'a', level: 'intermediate' }),
      exercise({ id: 'b', level: 'beginner' }),
      exercise({ id: 'c', level: 'intermediate' }),
    ]

    // when
    const facets = deriveFacets(rows)

    // then
    expect(facets.levels).toEqual(['beginner', 'intermediate'])
  })
})
