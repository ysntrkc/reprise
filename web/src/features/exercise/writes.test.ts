import { describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import type { ApiClient } from '../../api/client'
import { db } from '../../db/schema'
import { ProblemError } from '../../api/problem'
import { createExercise, deleteExercise, OfflineError, updateExercise, type ExerciseDraft } from './writes'

const DRAFT: ExerciseDraft = {
  name: 'Sled Drag',
  defaultKind: 'STRENGTH',
  force: null,
  level: null,
  mechanic: null,
  equipment: 'sled',
  category: null,
  primaryMuscles: ['quadriceps'],
  secondaryMuscles: [],
  instructions: ['Load the sled.'],
}

function clientReturning(value: unknown = {}): ApiClient & { request: ReturnType<typeof vi.fn> } {
  return { request: vi.fn().mockResolvedValue(value) } as never
}

describe('createExercise', () => {
  it('should_preserveNonblankText_when_creatingPaddedValues', async () => {
    // Given
    const api = clientReturning()

    // When
    await createExercise(api, { ...DRAFT, name: ' Sled Drag ', equipment: ' sled ', category: '\uFEFF ' })

    // Then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body.name).toBe(' Sled Drag ')
    expect(body.equipment).toBe(' sled ')
    expect(body).not.toHaveProperty('category')
  })

  it('should_sendSelectedKind_when_creating', async () => {
    // Given
    const api = clientReturning()

    // When
    await createExercise(api, { ...DRAFT, defaultKind: 'CARDIO' })

    // Then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body.defaultKind).toBe('CARDIO')
  })

  it('should_postAClientMintedId_when_creating', async () => {
    // given
    const api = clientReturning()

    // when
    const id = await createExercise(api, DRAFT)

    // then
    const [path, init] = api.request.mock.calls[0] as [string, RequestInit]
    expect(path).toBe('/exercises')
    expect(init.method).toBe('POST')
    expect(JSON.parse(init.body as string)).toMatchObject({ id, name: 'Sled Drag', equipment: 'sled' })
  })

  it('should_sendNeitherExternalIdNorSourceNorOwnerId_when_creating', async () => {
    // given: externalId is @Null and is refused if present; source and ownerId are not accepted
    // at all — the server sets both.
    const api = clientReturning()

    // when
    await createExercise(api, DRAFT)

    // then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body).not.toHaveProperty('externalId')
    expect(body).not.toHaveProperty('source')
    expect(body).not.toHaveProperty('ownerId')
  })

  it('should_surfaceTheRefusal_when_theIdIsAlreadyTaken', async () => {
    // given: a UUIDv7 collision means something is wrong that a silent retry would hide.
    const api = { request: vi.fn().mockRejectedValue(new ProblemError({ status: 409, title: 'Conflict', detail: 'taken', errors: [] })) } as never as ApiClient

    // when / then
    await expect(createExercise(api, DRAFT)).rejects.toBeInstanceOf(ProblemError)
  })

  it('should_writeNeitherTheOutboxNorTheMirror_when_creating', async () => {
    // given: EXERCISE is pushable = false and ExerciseSyncHandler.apply returns forbidden()
    // unconditionally. A queued exercise mutation comes back FORBIDDEN, which 5a's routing treats
    // as permanent — it dead-letters rather than retrying, and the user's work is destroyed. The
    // mirror (db.exercises) has exactly one writer, the pull path in db/sync.ts; a second writer
    // here would race the change feed. So this path must leave both tables untouched, and asserting
    // that behaviourally catches a queue-through-the-imported-singleton bug that an arity check misses.
    await db.open()
    await db.outbox.clear()
    await db.exercises.clear()
    const api = clientReturning()

    // when
    await createExercise(api, DRAFT)

    // then
    expect(await db.outbox.count()).toBe(0)
    expect(await db.exercises.count()).toBe(0)
  })

  it('should_keepDroppingBlanks_when_creating', async () => {
    // given: createExercise keeps withoutBlanks — nothing to clear on create.
    const api = clientReturning()

    // when
    await createExercise(api, {
      ...DRAFT,
      category: null,
      equipment: '',
      force: '   ',
      instructions: [],
      secondaryMuscles: [],
    })

    // then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body).not.toHaveProperty('category')
    expect(body).not.toHaveProperty('equipment')
    expect(body).not.toHaveProperty('force')
    expect(body).not.toHaveProperty('instructions')
    expect(body).not.toHaveProperty('secondaryMuscles')
    expect(body).not.toHaveProperty('clearFields')
    expect(body.name).toBe('Sled Drag')
  })
})

describe('updateExercise', () => {
  it('should_trimOptionalText_when_editingPaddedValues', async () => {
    // Given
    const api = clientReturning()

    // When
    await updateExercise(api, 'row-1', { ...DRAFT, force: ' push ', equipment: ' sled ', category: '\uFEFF ' }, 1)

    // Then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body.force).toBe('push')
    expect(body.equipment).toBe('sled')
    expect(body.clearFields).toEqual(['level', 'mechanic', 'category'])
  })

  it('should_sendSelectedKind_when_editing', async () => {
    // Given
    const api = clientReturning()

    // When
    await updateExercise(api, 'row-1', { ...DRAFT, defaultKind: 'HOLD' }, 4)

    // Then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body.defaultKind).toBe('HOLD')
  })

  it('should_sendIfMatchAsABareInteger_when_editing', async () => {
    // given: ExerciseController binds @RequestHeader(IF_MATCH) to an Integer, not a quoted ETag.
    const api = clientReturning()

    // when
    await updateExercise(api, 'row-1', DRAFT, 4)

    // then
    const [path, init] = api.request.mock.calls[0] as [string, RequestInit]
    expect(path).toBe('/exercises/row-1')
    expect(init.method).toBe('PATCH')
    expect(new Headers(init.headers).get('If-Match')).toBe('4')
  })

  it('should_sendClearFieldsForBlankTextAndEmptyListsAsArrays_when_updating', async () => {
    // given: a text field left blank or null is sent in clearFields, while an empty list is
    // sent as [] rather than dropped — the API clears lists on [] and texts on clearFields.
    const api = clientReturning()

    // when
    await updateExercise(
      api,
      'row-1',
      {
        ...DRAFT,
        level: 'beginner',
        mechanic: 'compound',
        category: null,
        equipment: '',
        force: '   ',
        instructions: [],
        secondaryMuscles: [],
      },
      1,
    )

    // then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body).not.toHaveProperty('category')
    expect(body).not.toHaveProperty('equipment')
    expect(body).not.toHaveProperty('force')
    expect(body.level).toBe('beginner')
    expect(body.mechanic).toBe('compound')
    expect(body.instructions).toEqual([])
    expect(body.secondaryMuscles).toEqual([])
    expect(body.primaryMuscles).toEqual(['quadriceps'])
    expect(body.name).toBe('Sled Drag')
    expect(body.defaultKind).toBe('STRENGTH')
    expect((body.clearFields as string[]).slice().sort()).toEqual(['category', 'equipment', 'force'])
    expect(body.clearFields).toHaveLength(3)
  })

  it('should_clearEquipment_when_itWasAlreadyNull', async () => {
    // given: Review Focus 4 — equipment: null → clearFields includes equipment.
    const api = clientReturning()

    // when
    await updateExercise(api, 'row-1', { ...DRAFT, equipment: null }, 1)

    // then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body).not.toHaveProperty('equipment')
    expect(body.clearFields).toEqual(expect.arrayContaining(['equipment']))
  })

  it('should_omitClearFields_when_nothingIsBlank', async () => {
    // given
    const api = clientReturning()
    const fullDraft: ExerciseDraft = {
      name: 'Bench Press',
      defaultKind: 'STRENGTH',
      force: 'push',
      level: 'intermediate',
      mechanic: 'compound',
      equipment: 'barbell',
      category: 'strength',
      primaryMuscles: ['chest'],
      secondaryMuscles: ['triceps'],
      instructions: ['Lower bar to chest and press.'],
    }

    // when
    await updateExercise(api, 'row-1', fullDraft, 2)

    // then
    const body = JSON.parse((api.request.mock.calls[0] as [string, RequestInit])[1].body as string) as Record<string, unknown>
    expect(body).not.toHaveProperty('clearFields')
    expect(body.force).toBe('push')
    expect(body.level).toBe('intermediate')
    expect(body.mechanic).toBe('compound')
    expect(body.equipment).toBe('barbell')
    expect(body.category).toBe('strength')
    expect(body.primaryMuscles).toEqual(['chest'])
    expect(body.secondaryMuscles).toEqual(['triceps'])
    expect(body.instructions).toEqual(['Lower bar to chest and press.'])
  })

  it('should_surfaceTheRefusal_when_theServerVersionDoesNotMatch', async () => {
    // given: the contract names a version mismatch on edit as a surfaced failure, never swallowed
    // — the code has no catch, and this pins that. Built the same way as the create-side 409 test.
    const api = { request: vi.fn().mockRejectedValue(new ProblemError({ status: 409, title: 'Conflict', detail: 'stale version', errors: [] })) } as never as ApiClient

    // when / then
    await expect(updateExercise(api, 'row-1', DRAFT, 1)).rejects.toBeInstanceOf(ProblemError)
  })

  it('should_beRefused_when_theDeviceIsOffline', async () => {
    // given: updateExercise calls requireOnline() — a PATCH has nowhere to go with no network,
    // and it must never fall through to the outbox as a substitute.
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)

    // when / then
    await expect(updateExercise(clientReturning(), 'row-1', DRAFT, 1)).rejects.toBeInstanceOf(OfflineError)
    vi.restoreAllMocks()
  })

  it('should_surfaceTheRefusal_when_theServerForbidsEditingACatalogueRow', async () => {
    // given: BR-05 — a catalogue row is immutable and PATCH /exercises/{id} on one answers 403.
    // Spec §8 names this failure mode; it must propagate, never be swallowed. `writes.ts` has no
    // catch, and this pins that — the same shape as the create-side 409 and edit-side mismatch tests.
    const api = { request: vi.fn().mockRejectedValue(new ProblemError({ status: 403, title: 'Forbidden', detail: 'not your exercise', errors: [] })) } as never as ApiClient

    // when / then: the status is asserted, not merely the class. `instanceof ProblemError` alone
    // holds for every refusal this path can raise — a 409 version mismatch, a 404, a 400 — so it
    // would pass whatever the server answered and pin nothing about BR-05 in particular.
    await expect(updateExercise(api, 'row-1', DRAFT, 1)).rejects.toMatchObject({
      problem: { status: 403 },
    })
  })
})

describe('deleteExercise', () => {
  it('should_sendIfMatch_when_deleting', async () => {
    // given
    const api = clientReturning()

    // when
    await deleteExercise(api, 'row-1', 9)

    // then
    const [path, init] = api.request.mock.calls[0] as [string, RequestInit]
    expect(path).toBe('/exercises/row-1')
    expect(init.method).toBe('DELETE')
    expect(new Headers(init.headers).get('If-Match')).toBe('9')
  })

  it('should_beRefused_when_theDeviceIsOffline', async () => {
    // given: deleteExercise calls requireOnline() — a DELETE has nowhere to go with no network,
    // and it must never fall through to the outbox as a substitute.
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)

    // when / then
    await expect(deleteExercise(clientReturning(), 'row-1', 1)).rejects.toBeInstanceOf(OfflineError)
    vi.restoreAllMocks()
  })
})

describe('OfflineError', () => {
  it('should_beThrown_when_theDeviceIsOffline', async () => {
    // given
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)

    // when / then: a catalogue row cannot be created without a network, and saying so beats a
    // fetch that fails with a message about the network stack.
    await expect(createExercise(clientReturning(), DRAFT)).rejects.toBeInstanceOf(OfflineError)
    vi.restoreAllMocks()
  })
})
