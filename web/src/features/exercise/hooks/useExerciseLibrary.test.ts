import { beforeEach, describe, expect, it } from 'vitest'
import 'fake-indexeddb/auto'
import { RepriseDb, type MirroredRow } from '../../../db/schema'
import { EMPTY_CRITERIA } from '../filter'
import { readLibrary } from './useExerciseLibrary'

let db: RepriseDb

function row(id: string, data: Record<string, unknown>): MirroredRow {
  return { id, version: 0, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null, data }
}

beforeEach(async () => {
  db = new RepriseDb(`library-${crypto.randomUUID()}`)
  await db.open()
  await db.exercises.bulkPut([
    row('a', { name: 'Barbell Squat', equipment: 'barbell', primaryMuscles: ['quadriceps'], category: 'strength', level: 'intermediate' }),
    row('b', { name: 'Cable Curl', equipment: 'cable', primaryMuscles: ['biceps'], category: 'strength', level: 'beginner' }),
  ])
})

describe('readLibrary', () => {
  it('should_returnEveryMirroredRow_when_theCriteriaAreEmpty', async () => {
    // given / when
    const view = await readLibrary(db, EMPTY_CRITERIA)

    // then
    expect(view.exercises.map((e) => e.name)).toEqual(['Barbell Squat', 'Cable Curl'])
  })

  it('should_narrowTheResults_when_aFacetIsChosen', async () => {
    // given / when
    const view = await readLibrary(db, { ...EMPTY_CRITERIA, equipment: 'cable' })

    // then
    expect(view.exercises.map((e) => e.name)).toEqual(['Cable Curl'])
  })

  it('should_keepEveryFacetOption_when_aFilterHasNarrowedTheResults', async () => {
    // given / when: facets come from ALL rows, never from the filtered result — otherwise
    // choosing one option empties the others and the filter cannot be widened again.
    const view = await readLibrary(db, { ...EMPTY_CRITERIA, equipment: 'cable' })

    // then
    expect(view.facets.equipment).toEqual(['barbell', 'cable'])
    expect(view.exercises).toHaveLength(1)
  })
})
