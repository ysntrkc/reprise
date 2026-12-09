import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerCreateCustomExercise } from './createExercise.js'

const CHOSEN_ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4aaa'
const OTHER_ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4bbb'
const UUIDV7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })
const CREATED = { id: CHOSEN_ID, name: 'Sled Push', defaultKind: 'STRENGTH', equipment: 'sled', source: 'USER', version: 0 }
const EMPTY = { items: [], hasMore: false }
const base = { name: 'Sled Push', equipment: 'sled' }

const setup = (respond: (url: string, init?: RequestInit) => Response = (url) => (url.includes('?') ? json(EMPTY) : json(CREATED, 201)), hasExercisesRead = true) =>
  harness((server, client) => { registerCreateCustomExercise(server, client, hasExercisesRead) }, respond)

const call = async (client: Awaited<ReturnType<typeof setup>>['client'], args: Record<string, unknown>) =>
  textOf(await client.callTool({ name: 'create_custom_exercise', arguments: args }))

describe('create_custom_exercise', () => {
  it('should_previewTheExactBodyAndPostNothing_when_dryRunIsDefault', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const text = await call(client, { ...base, primaryMuscles: ['quadriceps', 'rotator cuff'], instructions: ['Lean in', 'Drive'] })
    // Then
    expect(posts()).toEqual([])
    expect(text.startsWith('Preview — nothing has been saved.')).toBe(true)
    expect(text).toContain('Exercise: Sled Push (STRENGTH)')
    expect(text).toContain('Equipment: sled')
    expect(text).toContain('Primary muscles: quadriceps, rotator cuff')
    expect(text).toContain('Instructions:\n1. Lean in\n2. Drive')
    const generated = /Exercise id: (\S+)/.exec(text)?.[1] ?? ''
    expect(generated).toMatch(UUIDV7)
    expect(text).toContain(`To save, call create_custom_exercise again with the same arguments plus dryRun: false, id: "${generated}"`)
  })

  it('should_postOnceWithThePreviewedBody_when_roundTrip', async () => {
    // Given
    const args = { ...base, defaultKind: 'CARDIO', category: 'conditioning', primaryMuscles: ['quadriceps'], secondaryMuscles: ['calves'], instructions: ['Drive'] }
    const { client, posts } = await setup()
    // When
    const id = /Exercise id: (\S+)/.exec(await call(client, args))?.[1] ?? ''
    const text = await call(client, { ...args, dryRun: false, id })
    // Then
    expect(posts()).toEqual([
      expect.objectContaining({
        url: 'http://localhost:8080/api/v1/exercises',
        method: 'POST',
        body: { id, name: 'Sled Push', defaultKind: 'CARDIO', equipment: 'sled', category: 'conditioning', primaryMuscles: ['quadriceps'], secondaryMuscles: ['calves'], instructions: ['Drive'] },
      }),
    ])
    expect(text).toContain('Saved.')
    expect(text).toContain(`Sled Push (id ${CHOSEN_ID}), STRENGTH`)
    expect(text).toContain('Version 0.')
    expect(text).toContain('The Reprise app shows this after its next sync.')
  })

  it('should_defaultToStrength_when_defaultKindIsOmitted', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    await call(client, { name: 'Sled Push', dryRun: false, id: CHOSEN_ID })
    // Then
    expect(posts()[0]?.body).toEqual({ id: CHOSEN_ID, name: 'Sled Push', defaultKind: 'STRENGTH' })
  })

  it('should_refuseDryRunFalse_when_idIsOmitted', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const isRejected = await rejected(client, 'create_custom_exercise', { ...base, dryRun: false })
    // Then
    expect(isRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it.each([
    ['an empty name', { name: '' }],
    ['a blank name', { name: '   ' }],
    ['a name over 160', { name: 'x'.repeat(161) }],
    ['an unknown kind', { ...base, defaultKind: 'POWER' }],
    ['equipment over 40', { ...base, equipment: 'x'.repeat(41) }],
    ['category over 30', { ...base, category: 'x'.repeat(31) }],
    ['eleven muscles', { ...base, primaryMuscles: Array.from({ length: 11 }, (_, i) => `m${String(i)}`) }],
    ['a muscle over 40', { ...base, secondaryMuscles: ['x'.repeat(41)] }],
    ['twenty-one instructions', { ...base, instructions: Array.from({ length: 21 }, () => 'step') }],
    ['an instruction over 500', { ...base, instructions: ['x'.repeat(501)] }],
    ['an unknown key', { ...base, force: 'push' }],
  ])('should_refuseBeforeAnyRequest_when_givenThe_%s', async (_label, args) => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const isRejected = await rejected(client, 'create_custom_exercise', args)
    // Then
    expect(isRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_warnOfARefusal_when_theUserAlreadyOwnsThatName', async () => {
    // Given
    const { client, requested } = await setup((url) =>
      url.includes('?') ? json({ items: [{ id: OTHER_ID, name: 'Sled Push', source: 'USER' }], hasMore: false }) : json(CREATED, 201),
    )
    // When
    const text = await call(client, base)
    // Then
    expect(requested()).toEqual(['http://localhost:8080/api/v1/exercises?q=Sled+Push&limit=50'])
    expect(text).toContain(`You already have an exercise named Sled Push (id ${OTHER_ID}); saving will be refused as a duplicate. Use that id instead.`)
  })

  it('should_warnOfAmbiguity_when_theCatalogueHasThatName', async () => {
    // Given
    const { client } = await setup((url) =>
      url.includes('?') ? json({ items: [{ id: OTHER_ID, name: 'Sled Push', source: 'FREE_EXERCISE_DB' }], hasMore: false }) : json(CREATED, 201),
    )
    // When
    const text = await call(client, base)
    // Then
    expect(text).toContain(`The catalogue already has Sled Push (id ${OTHER_ID}). Saving is allowed, but a later lookup by this name will ask which one you mean; prefer the catalogue id unless the user wants their own.`)
  })

  it('should_trimTheNameAndMatchCaseInsensitively_when_checkingCollisions', async () => {
    // Given
    const { client, requested } = await setup((url) =>
      url.includes('?') ? json({ items: [{ id: OTHER_ID, name: 'sled push', source: 'WGER' }], hasMore: false }) : json(CREATED, 201),
    )
    // When
    const text = await call(client, { name: '  Sled Push ' })
    // Then
    expect(requested()).toEqual(['http://localhost:8080/api/v1/exercises?q=Sled+Push&limit=50'])
    expect(text).toContain('Exercise: Sled Push (STRENGTH)')
    expect(text).toContain(`The catalogue already has sled push (id ${OTHER_ID})`)
  })

  it('should_sayTheCheckWasPartial_when_morePagesExistWithoutAnExactMatch', async () => {
    // Given
    const { client } = await setup((url) =>
      url.includes('?') ? json({ items: [{ id: OTHER_ID, name: 'Sled Push Heavy', source: 'USER' }], hasMore: true, nextCursor: 'c1' }) : json(CREATED, 201),
    )
    // When
    const text = await call(client, base)
    // Then
    expect(text).toContain('Only the first 50 matches were checked.')
    expect(text).not.toContain('already')
  })

  it('should_sayNothingAboutDuplicates_when_noExactMatch', async () => {
    // Given
    const { client } = await setup((url) =>
      url.includes('?') ? json({ items: [{ id: OTHER_ID, name: 'Sled Pull', source: 'USER' }], hasMore: false }) : json(CREATED, 201),
    )
    // When
    const text = await call(client, base)
    // Then
    expect(text).not.toContain('already')
    expect(text).not.toContain('Only the first')
  })

  it('should_makeNoSearch_when_exercisesReadIsNotHeld', async () => {
    // Given
    const { client, fetchFn } = await setup(undefined, false)
    // When
    const text = await call(client, base)
    // Then
    expect(fetchFn).not.toHaveBeenCalled()
    expect(text.startsWith('Preview — nothing has been saved.')).toBe(true)
  })

  it('should_failWithoutPosting_when_theCollisionSearchFails', async () => {
    // Given
    const { client, posts } = await setup((url) => (url.includes('?') ? json({ code: 'INTERNAL', status: 500 }, 500) : json(CREATED, 201)))
    // When
    const result = await client.callTool({ name: 'create_custom_exercise', arguments: base })
    // Then
    expect(result.isError).toBe(true)
    expect(posts()).toEqual([])
  })

  it('should_neverSearchOnConfirm_when_dryRunIsFalse', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    await call(client, { ...base, dryRun: false, id: CHOSEN_ID })
    // Then
    expect(requested()).toEqual(['http://localhost:8080/api/v1/exercises'])
  })

  it('should_nameSearchExercisesAndNotRetry_when_theNameIsADuplicate', async () => {
    // Given
    const { client, posts } = await setup(() => json({ code: 'DUPLICATE_RESOURCE', status: 409, detail: 'An exercise with that name already exists' }, 409))
    // When
    const result = await client.callTool({ name: 'create_custom_exercise', arguments: { ...base, dryRun: false, id: CHOSEN_ID } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('An exercise with that name already exists')
    expect(textOf(result)).toContain('search_exercises')
    expect(posts()).toHaveLength(1)
  })

  it('should_postOnceAndSayItMayHaveBeenSaved_when_theServerFails', async () => {
    // Given
    const { client, posts } = await setup(() => json({ code: 'INTERNAL', status: 503 }, 503))
    // When
    const result = await client.callTool({ name: 'create_custom_exercise', arguments: { ...base, dryRun: false, id: CHOSEN_ID } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
    expect(posts()).toHaveLength(1)
  })
})
