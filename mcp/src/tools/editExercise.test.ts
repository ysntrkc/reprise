import { describe, expect, it } from 'vitest'
import { EXPECTED_VERSION_MESSAGE } from './confirm.js'
import { rejected, setup as harness, stubHandler, textOf } from '../testing/harness.js'
import { registerDeleteCustomExercise, registerUpdateCustomExercise } from './editExercise.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const PATH = `/api/v1/exercises/${ID}`

const OWN = { id: ID, name: 'Sled Push', defaultKind: 'STRENGTH', equipment: 'sled', source: 'USER', version: 3 }
const CATALOGUE = { ...OWN, source: 'FREE_EXERCISE_DB' }

type Responder = (url: string, init?: RequestInit) => Response
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

interface Overrides {
  get?: () => Response
  patch?: () => Response
  del?: () => Response
}

const api = (o: Overrides = {}): Responder => (_url, init) => {
  if (init?.method === 'PATCH') return (o.patch ?? (() => json({ ...OWN, name: 'Prowler Push', version: 4 })))()
  if (init?.method === 'DELETE') return (o.del ?? (() => new Response(null, { status: 204 })))()
  return (o.get ?? (() => json(OWN)))()
}

const setup = (respond: Responder = api()) =>
  harness((server, client) => {
    registerUpdateCustomExercise(server, client)
    registerDeleteCustomExercise(server, client)
  }, respond)

type Setup = Awaited<ReturnType<typeof setup>>
const callUpdate = (client: Setup['client'], args: Record<string, unknown>) =>
  client.callTool({ name: 'update_custom_exercise', arguments: args })
const callDelete = (client: Setup['client'], args: Record<string, unknown>) =>
  client.callTool({ name: 'delete_custom_exercise', arguments: args })
const methods = (fetchFn: Setup['fetchFn']) => fetchFn.mock.calls.map(([, init]) => init?.method ?? 'GET')

describe('update_custom_exercise preview', () => {
  it('should_readOnlyAndShowDiffAndConfirmPrompt_when_previewing', async () => {
    // Given
    const { client, fetchFn, posts } = await setup()
    // When
    const text = textOf(await callUpdate(client, { id: ID, name: 'Prowler Push' }))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(posts()).toEqual([])
    expect(text).toContain('Name: Sled Push → Prowler Push')
    expect(
      text.trimEnd().endsWith(
        'To apply it, call update_custom_exercise again with the same arguments plus dryRun: false and expectedVersion: 3',
      ),
    ).toBe(true)
  })

  it('should_refuseCatalogueExerciseInPreview_when_sourceIsNotUser', async () => {
    // Given
    const { client, posts } = await setup(api({ get: () => json(CATALOGUE) }))
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push' })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Catalogue exercises cannot be changed; create_custom_exercise makes your own copy.')
    expect(posts()).toEqual([])
  })

  it('should_offerNoConfirm_when_previewHasNoVersion', async () => {
    // Given
    const { client } = await setup(api({ get: () => json({ ...OWN, version: undefined }) }))
    // When
    const text = textOf(await callUpdate(client, { id: ID, name: 'Prowler Push' }))
    // Then
    expect(text).toContain(
      'The server did not report a version for this exercise, so it cannot be changed safely; nothing was written.',
    )
    expect(text).not.toContain('dryRun: false')
  })

  it('should_showFormattedArrayDiffs_when_updatingLists', async () => {
    // Given
    const existing = {
      ...OWN,
      primaryMuscles: ['quadriceps', 'glutes'],
      secondaryMuscles: undefined,
      instructions: ['Drive hard'],
    }
    const { client } = await setup(api({ get: () => json(existing) }))
    // When
    const text = textOf(
      await callUpdate(client, {
        id: ID,
        primaryMuscles: ['hamstrings'],
        secondaryMuscles: ['calves', 'core'],
        instructions: ['Step 1', 'Step 2'],
      }),
    )
    // Then
    expect(text).toContain('Primary muscles: quadriceps, glutes → hamstrings')
    expect(text).toContain('Secondary muscles: (none) → calves, core')
    expect(text).toContain('Instructions: Drive hard → Step 1, Step 2')
  })

  it('should_nameReadScope_when_previewReadFails', async () => {
    // Given
    const { client } = await setup(api({ get: () => json({ code: 'INSUFFICIENT_SCOPE' }, 403) }))
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push' })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('exercises:read')
  })
})

describe('update_custom_exercise confirmation', () => {
  it('should_patchOnlyNamedFieldsWithIfMatchAndNoRead_when_confirming', async () => {
    // Given
    const { client, fetchFn, posts } = await setup()
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push', dryRun: false, expectedVersion: 3 })
    // Then
    expect(methods(fetchFn)).toEqual(['PATCH'])
    expect(new URL(posts()[0]?.url ?? '').pathname).toBe(PATH)
    expect(posts()[0]?.body).toEqual({ name: 'Prowler Push' })
    expect(posts()[0]?.headers['if-match']).toBe('3')
    expect(textOf(result)).toContain(`Updated Prowler Push (id ${ID}), STRENGTH. Version 4.`)
    expect(textOf(result)).toContain('The Reprise app shows this after its next sync.')
  })

  it('should_refuseBeforeAnyRequest_when_noEditableFieldsGiven', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const isRejected = await rejected(client, 'update_custom_exercise', { id: ID })
    // Then
    expect(isRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_refuseBeforeAnyRequest_when_dryRunFalseWithoutExpectedVersion', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const isRejected = await rejected(client, 'update_custom_exercise', { id: ID, name: 'Prowler Push', dryRun: false })
    // Then
    expect(isRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_makeOneDiagnosticReadAndSayItChanged_when_confirmMeets409VersionConflict', async () => {
    // Given
    let reads = 0
    const respond = api({
      patch: () => json({ code: 'VERSION_CONFLICT', status: 409 }, 409),
      get: () => {
        reads++
        return json({ ...OWN, version: 5 })
      },
    })
    const { client, fetchFn, posts } = await setup(respond)
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push', dryRun: false, expectedVersion: 3 })
    // Then
    expect(methods(fetchFn)).toEqual(['PATCH', 'GET'])
    expect(posts()).toHaveLength(1)
    expect(reads).toBe(1)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe(
      'The exercise changed since it was previewed; nothing was written. It is now version 5. Preview again before confirming.',
    )
  })

  it('should_fallBackToLeadSentence_when_diagnosticGetFailsAfter409', async () => {
    // Given
    const respond = api({
      patch: () => json({ code: 'VERSION_CONFLICT', status: 409 }, 409),
      get: () => json({ code: 'INTERNAL', status: 500 }, 500),
    })
    const { client, posts } = await setup(respond)
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push', dryRun: false, expectedVersion: 3 })
    // Then
    expect(posts()).toHaveLength(1)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('The exercise changed since it was previewed; nothing was written. Preview again before confirming.')
  })

  it('should_nameSearchExercisesAndNotRetry_when_confirmMeetsDuplicateName', async () => {
    // Given
    const respond = api({
      patch: () => json({ code: 'DUPLICATE_RESOURCE', status: 409, detail: 'An exercise with that name already exists' }, 409),
    })
    const { client, posts } = await setup(respond)
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push', dryRun: false, expectedVersion: 3 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('An exercise with that name already exists')
    expect(textOf(result)).toContain('search_exercises')
    expect(posts()).toHaveLength(1)
  })

  it('should_sayWriteMayOrMayNotHaveBeenSaved_when_confirmMeets503', async () => {
    // Given
    const respond = api({
      patch: () => json({ code: 'INTERNAL', status: 503 }, 503),
    })
    const { client, posts } = await setup(respond)
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push', dryRun: false, expectedVersion: 3 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
    expect(posts()).toHaveLength(1)
  })

  it('should_refuseCatalogueModificationWithoutClaimingMissingScope_when_confirmReceives403ForbiddenOperation', async () => {
    // Given (Review Focus 5)
    const respond = api({
      patch: () => json({ code: 'INSUFFICIENT_SCOPE', status: 403, detail: 'Catalogue exercises cannot be modified' }, 403),
    })
    const { client, fetchFn, posts } = await setup(respond)
    // When
    const result = await callUpdate(client, { id: ID, name: 'Prowler Push', dryRun: false, expectedVersion: 0 })
    // Then
    expect(methods(fetchFn)).toEqual(['PATCH'])
    expect(posts()).toHaveLength(1)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Catalogue exercises cannot be changed; create_custom_exercise makes your own copy.')
    expect(textOf(result)).not.toContain('lacks the scope')
  })
})

describe('update_custom_exercise clearing', () => {
  it('should_showClearedAndUnchanged_when_previewingClearFields', async () => {
    // Given
    const existing = { ...OWN, equipment: 'cable', instructions: undefined }
    const { client, fetchFn, posts } = await setup(api({ get: () => json(existing) }))
    // When
    const text = textOf(await callUpdate(client, { id: ID, clearFields: ['equipment', 'instructions'] }))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(posts()).toEqual([])
    expect(text).toContain('Equipment: cable → (cleared)')
    expect(text).toContain('Instructions: (none) (unchanged)')
    expect(text).toContain(
      'To apply it, call update_custom_exercise again with the same arguments plus dryRun: false and expectedVersion: 3',
    )
  })

  it('should_previewCleared_when_equipmentIsLiteralStringNone', async () => {
    // Given
    const existing = { ...OWN, equipment: '(none)' }
    const { client } = await setup(api({ get: () => json(existing) }))
    // When
    const text = textOf(await callUpdate(client, { id: ID, clearFields: ['equipment'] }))
    // Then
    expect(text).toContain('Equipment: (none) → (cleared)')
  })

  it('should_sendClearFieldsAndEmptyListsWithIfMatch_when_confirmingClear', async () => {
    // Given
    const { client, fetchFn, posts } = await setup()
    // When
    const result = await callUpdate(client, {
      id: ID,
      clearFields: ['equipment', 'instructions'],
      dryRun: false,
      expectedVersion: 3,
    })
    // Then
    expect(methods(fetchFn)).toEqual(['PATCH'])
    expect(posts()[0]?.headers['if-match']).toBe('3')
    expect(posts()[0]?.body).toEqual({ clearFields: ['equipment'], instructions: [] })
    expect(textOf(result)).toContain(`Updated Prowler Push (id ${ID}), STRENGTH. Version 4.`)
  })

  it('should_deduplicateClearFields_when_multipleOccurrencesPassed', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    await callUpdate(client, {
      id: ID,
      clearFields: ['equipment', 'equipment'],
      dryRun: false,
      expectedVersion: 3,
    })
    // Then
    expect(posts()[0]?.body).toEqual({ clearFields: ['equipment'] })
  })

  it('should_refuseBeforeAnyRequest_when_fieldIsBothSetAndCleared', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const textRejected = await rejected(client, 'update_custom_exercise', {
      id: ID,
      equipment: 'cable',
      clearFields: ['equipment'],
    })
    const listRejected = await rejected(client, 'update_custom_exercise', {
      id: ID,
      instructions: ['Step 1'],
      clearFields: ['instructions'],
    })
    // Then
    expect(textRejected).toBe(true)
    expect(listRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_refuseBeforeAnyRequest_when_clearFieldsIsEmptyArray', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const emptyRejected = await rejected(client, 'update_custom_exercise', { id: ID, clearFields: [] })
    // Then
    expect(emptyRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_refuseBeforeAnyRequest_when_unknownClearFieldNameGiven', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const forceRejected = await rejected(client, 'update_custom_exercise', { id: ID, clearFields: ['force'] })
    const unknownRejected = await rejected(client, 'update_custom_exercise', { id: ID, clearFields: ['bogus'] })
    // Then
    expect(forceRejected).toBe(true)
    expect(unknownRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })
})

describe('delete_custom_exercise', () => {
  it('should_showNameIdVersionAndDeletionImpact_when_previewing', async () => {
    // Given
    const { client, fetchFn, posts } = await setup()
    // When
    const text = textOf(await callDelete(client, { id: ID }))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(posts()).toEqual([])
    expect(text).toContain('Sled Push')
    expect(text).toContain(ID)
    expect(text).toContain('version 3')
    expect(text).toContain(
      'Deleting removes it from your exercise list and search; past sessions and routines that used it stay readable. Nothing in Reprise can restore it.',
    )
    expect(
      text.trimEnd().endsWith(
        'To delete it, call delete_custom_exercise again with the same arguments plus dryRun: false and expectedVersion: 3',
      ),
    ).toBe(true)
  })

  it('should_refuseCatalogueExerciseInPreview_when_sourceIsNotUser', async () => {
    // Given
    const { client, posts } = await setup(api({ get: () => json(CATALOGUE) }))
    // When
    const result = await callDelete(client, { id: ID })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Catalogue exercises cannot be deleted.')
    expect(posts()).toEqual([])
  })

  it('should_deleteWithIfMatchAndNoRead_when_confirming', async () => {
    // Given
    const { client, fetchFn, posts } = await setup()
    // When
    const result = await callDelete(client, { id: ID, dryRun: false, expectedVersion: 3 })
    // Then
    expect(methods(fetchFn)).toEqual(['DELETE'])
    expect(posts()[0]?.headers['if-match']).toBe('3')
    expect(textOf(result)).toBe(`Deleted exercise ${ID}. The Reprise app removes it after its next sync.`)
  })

  it('should_notClaimDeletion_when_confirmMeets404', async () => {
    // Given
    const { client, posts } = await setup(api({ del: () => json({}, 404) }))
    // When
    const result = await callDelete(client, { id: ID, dryRun: false, expectedVersion: 3 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe(
      'Not found, or not visible to this account. This call deleted nothing; if an earlier confirm timed out, the exercise may already be gone.',
    )
    expect(posts()).toHaveLength(1)
  })

  it('should_refuseCatalogueDeletionWithoutClaimingMissingScope_when_confirmReceives403ForbiddenOperation', async () => {
    // Given (Review Focus 5)
    const respond = api({
      del: () => json({ code: 'INSUFFICIENT_SCOPE', status: 403, detail: 'Catalogue exercises cannot be modified' }, 403),
    })
    const { client, fetchFn, posts } = await setup(respond)
    // When
    const result = await callDelete(client, { id: ID, dryRun: false, expectedVersion: 0 })
    // Then
    expect(methods(fetchFn)).toEqual(['DELETE'])
    expect(posts()).toHaveLength(1)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Catalogue exercises cannot be deleted.')
    expect(textOf(result)).not.toContain('lacks the scope')
  })

  it('should_makeOneDiagnosticReadAndSayItChanged_when_deleteConfirmMeets409VersionConflict', async () => {
    // Given
    let reads = 0
    const respond = api({
      del: () => json({ code: 'VERSION_CONFLICT', status: 409 }, 409),
      get: () => {
        reads++
        return json({ ...OWN, version: 5 })
      },
    })
    const { client, fetchFn, posts } = await setup(respond)
    // When
    const result = await callDelete(client, { id: ID, dryRun: false, expectedVersion: 3 })
    // Then
    expect(methods(fetchFn)).toEqual(['DELETE', 'GET'])
    expect(posts()).toHaveLength(1)
    expect(reads).toBe(1)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe(
      'The exercise changed since it was previewed; nothing was written. It is now version 5. Preview again before confirming.',
    )
  })

  it('should_offerNoConfirm_when_deletePreviewHasNoVersion', async () => {
    // Given
    const { client } = await setup(api({ get: () => json({ ...OWN, version: undefined }) }))
    // When
    const text = textOf(await callDelete(client, { id: ID }))
    // Then
    expect(text).toContain(
      'The server did not report a version for this exercise, so it cannot be changed safely; nothing was written.',
    )
    expect(text).not.toContain('dryRun: false')
  })

  it('should_sayWriteMayOrMayNotHaveBeenSaved_when_deleteConfirmMeets503', async () => {
    // Given
    const respond = api({ del: () => json({ code: 'INTERNAL', status: 503 }, 503) })
    const { client, posts } = await setup(respond)
    // When
    const result = await callDelete(client, { id: ID, dryRun: false, expectedVersion: 3 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
    expect(posts()).toHaveLength(1)
  })

  it('should_fallBackToLeadSentence_when_deleteDiagnosticGetFailsAfter409', async () => {
    // Given
    const respond = api({
      del: () => json({ code: 'VERSION_CONFLICT', status: 409 }, 409),
      get: () => json({ code: 'INTERNAL', status: 500 }, 500),
    })
    const { client, posts } = await setup(respond)
    // When
    const result = await callDelete(client, { id: ID, dryRun: false, expectedVersion: 3 })
    // Then
    expect(posts()).toHaveLength(1)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('The exercise changed since it was previewed; nothing was written. Preview again before confirming.')
  })

  it('should_nameReadScope_when_deletePreviewReadFails', async () => {
    // Given
    const { client } = await setup(api({ get: () => json({ code: 'INSUFFICIENT_SCOPE' }, 403) }))
    // When
    const result = await callDelete(client, { id: ID })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('exercises:read')
  })
})

describe('handler guard wiring', () => {
  it('should_sendNothing_when_updateHandlerGetsConfirmWithoutVersion', async () => {
    // Given
    const { handler, fetchFn } = stubHandler(registerUpdateCustomExercise)
    // When
    const result = await handler({ id: ID, name: 'Prowler Push', dryRun: false })
    // Then
    expect((result as { isError?: boolean }).isError).toBe(true)
    expect(textOf(result)).toBe(EXPECTED_VERSION_MESSAGE)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_sendNothing_when_deleteHandlerGetsConfirmWithoutVersion', async () => {
    // Given
    const { handler, fetchFn } = stubHandler(registerDeleteCustomExercise)
    // When
    const result = await handler({ id: ID, dryRun: false })
    // Then
    expect((result as { isError?: boolean }).isError).toBe(true)
    expect(textOf(result)).toBe(EXPECTED_VERSION_MESSAGE)
    expect(fetchFn).not.toHaveBeenCalled()
  })
})
