import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { parseExercise, parseExercises } from './catalogue'

const ID = '018f0000-0000-7000-8000-000000000001'

function row(data: Record<string, unknown>, id = ID, version = 3): MirroredRow {
  return { id, version, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null, data }
}

const FULL = {
  id: ID,
  name: 'Barbell Squat',
  force: 'push',
  level: 'intermediate',
  mechanic: 'compound',
  equipment: 'barbell',
  category: 'strength',
  primaryMuscles: ['quadriceps'],
  secondaryMuscles: ['glutes', 'hamstrings'],
  instructions: ['Set the bar.', 'Descend.'],
  source: 'CATALOGUE',
  ownerId: null,
}

describe('parseExercise', () => {
  it('should_returnEveryField_when_theRowIsComplete', () => {
    // given / when
    const parsed = parseExercise(row(FULL))

    // then
    expect(parsed).toEqual({
      id: ID,
      name: 'Barbell Squat',
      force: 'push',
      level: 'intermediate',
      mechanic: 'compound',
      equipment: 'barbell',
      category: 'strength',
      primaryMuscles: ['quadriceps'],
      secondaryMuscles: ['glutes', 'hamstrings'],
      instructions: ['Set the bar.', 'Descend.'],
      source: 'CATALOGUE',
      ownerId: null,
      defaultKind: 'STRENGTH',
      licenseCode: null,
      licenseAuthor: null,
      sourceUrl: null,
      imagePaths: [],
      version: 3,
    })
  })

  it('should_returnImagePaths_when_theRowCarriesThem', () => {
    // given / when
    const parsed = parseExercise(row({ ...FULL, imagePaths: ['A/0.jpg'] }))

    // then
    expect(parsed?.imagePaths).toEqual(['A/0.jpg'])
  })

  it('should_returnNoImagePaths_when_anOldMirrorRowLacksTheField', () => {
    // given: an old mirror holds no `imagePaths`, so the value arrives as undefined
    const parsed = parseExercise(row({ ...FULL, imagePaths: undefined }))

    // then
    expect(parsed?.imagePaths).toEqual([])
  })

  it('should_returnNoImagePaths_when_theFieldIsNull', () => {
    // given / when
    const parsed = parseExercise(row({ ...FULL, imagePaths: null }))

    // then
    expect(parsed?.imagePaths).toEqual([])
  })

  it('should_takeIdAndVersionFromTheEnvelope_when_theyAlsoAppearInData', () => {
    // given: the envelope is what the mirror maintains; `version` is what If-Match must carry.
    const stale = { ...FULL, id: 'not-a-uuid-the-envelope-has', version: 99 }

    // when
    const parsed = parseExercise(row(stale, ID, 7))

    // then
    expect(parsed?.id).toBe(ID)
    expect(parsed?.version).toBe(7)
  })

  it('should_defaultToNullAndEmptyArrays_when_optionalFieldsAreAbsent', () => {
    // given / when
    const parsed = parseExercise(row({ name: 'Plank' }))

    // then
    expect(parsed).toMatchObject({
      name: 'Plank',
      force: null,
      level: null,
      mechanic: null,
      equipment: null,
      category: null,
      primaryMuscles: [],
      secondaryMuscles: [],
      instructions: [],
      ownerId: null,
      defaultKind: 'STRENGTH',
    })
  })

  it('should_keepTheServerDefaultKind_when_theMirroredRowCarriesAKnownValue', () => {
    // given / when
    const parsed = parseExercise(row({ name: 'Dead Hang', defaultKind: 'HOLD' }))

    // then: a hold must seed an entry whose sets ask for duration rather than reps.
    expect(parsed?.defaultKind).toBe('HOLD')
  })

  it('should_defaultToStrength_when_theMirroredRowPredatesDefaultKind', () => {
    // given / when
    const parsed = parseExercise(row({ name: 'Barbell Squat' }))

    // then: clients may still hold rows pulled before the server added this response field.
    expect(parsed?.defaultKind).toBe('STRENGTH')
  })

  it('should_keepTheExerciseAndDefaultToStrength_when_theServerSendsAnUnknownKind', () => {
    // given / when
    const parsed = parseExercise(row({ name: 'Future Exercise', defaultKind: 'YOGA' }))

    // then: an added server value must not hide an otherwise readable catalogue exercise.
    expect(parsed).toMatchObject({ name: 'Future Exercise', defaultKind: 'STRENGTH' })
  })

  it('should_tolerateAnUnmodelledField_when_theServerAddsOne', () => {
    // given: a field this client does not know about must not make the row unreadable.
    // when
    const parsed = parseExercise(row({ ...FULL, imageUrls: ['/media/1.png'] }))

    // then
    expect(parsed?.name).toBe('Barbell Squat')
  })

  it('reads attribution when a wger row carries it', () => {
    const parsed = parseExercise(row({
      name: 'Couch Stretch',
      source: 'WGER',
      licenseCode: 'CC-BY-SA-4.0',
      licenseAuthor: 'deusinvictus',
      sourceUrl: 'https://wger.de/exercise/2525/view/',
    }))
    expect(parsed).toMatchObject({
      licenseCode: 'CC-BY-SA-4.0',
      licenseAuthor: 'deusinvictus',
      sourceUrl: 'https://wger.de/exercise/2525/view/',
    })
  })

  it('reads a row without attribution as nulls', () => {
    // a row mirrored before sub-project 15, and every free-exercise-db row
    expect(parseExercise(row({ name: 'Plank' }))).toMatchObject({
      licenseCode: null,
      licenseAuthor: null,
      sourceUrl: null,
    })
  })

  it('should_returnNull_when_theRowHasNoName', () => {
    // given / when: name is the one field the library cannot render without.
    const parsed = parseExercise(row({ equipment: 'barbell' }))

    // then
    expect(parsed).toBeNull()
  })
})

describe('parseExercises', () => {
  it('should_skipTheMalformedRowAndKeepTheRest_when_oneRowIsUnreadable', () => {
    // given
    const rows = [row(FULL), row({ equipment: 'cable' }, '018f0000-0000-7000-8000-000000000002')]

    // when
    const parsed = parseExercises(rows)

    // then: one bad row from a feed the client does not control must not blank the library.
    expect(parsed).toHaveLength(1)
    expect(parsed[0]!.name).toBe('Barbell Squat')
  })
})
