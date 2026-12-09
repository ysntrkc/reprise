import { describe, expect, it } from 'vitest'
import type { components } from '../api/types.js'
import { rejected, setup as harness, stubHandler, textOf } from '../testing/harness.js'
import { EXPECTED_VERSION_MESSAGE } from './confirm.js'
import { registerDeleteRoutine, registerUpdateRoutine } from './editRoutines.js'

type Routine = components['schemas']['RoutineDetailResponse']

const R = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5001'
const SQUAT = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5011'
const CURL = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5012'
const LUNGE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5013'
const NORDIC = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5014'
const E1 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5021'
const E2 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5022'
const E3 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5023'
const GROUP = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f5031'
const NOW = Date.UTC(2026, 9, 2, 10, 30, 0)
const ALL = new Set(['routines:write', 'routines:read', 'exercises:read', 'places:read'])

const routine = (version: number | null = 4, extra: Record<string, unknown> = {}): Routine & { exercises: NonNullable<Routine['exercises']> } => ({
  id: R,
  name: 'Lower B',
  ...(version === null ? {} : { version }),
  archived: false,
  exercises: [
    { id: E1, exerciseId: SQUAT, customName: 'Squat', orderIndex: 0, kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: '5', supersetGroup: GROUP },
    { id: E2, exerciseId: CURL, customName: 'Leg curl', orderIndex: 1, kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: '10', supersetGroup: GROUP },
    { id: E3, exerciseId: LUNGE, customName: 'Lunge', orderIndex: 2, kind: 'STRENGTH', bodyweight: false, targetSets: 2, targetReps: '8' },
  ],
  ...extra,
})

type Responder = (url: string, init?: RequestInit) => Response
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

interface State { current: ReturnType<typeof routine>; put?: () => Response; del?: () => Response }
const api = (s: State): Responder => (url, init) => {
  const u = new URL(url)
  if (init?.method === 'PUT') return (s.put ?? (() => json({ ...routine(5), name: 'Lower B2' })))()
  if (init?.method === 'DELETE') return (s.del ?? (() => new Response(null, { status: 204 })))()
  if (u.pathname.endsWith('/places')) return json([{ id: R, name: 'Gym' }])
  if (u.pathname.endsWith('/exercises')) return json({ items: u.searchParams.get('q')?.toLowerCase() === 'nordic curl' ? [{ id: NORDIC, name: 'Nordic curl' }] : [], hasMore: false })
  return json(s.current)
}

const setup = (s: State) => harness((server, client) => { registerUpdateRoutine(server, client, ALL, () => NOW) }, api(s))
type Setup = Awaited<ReturnType<typeof setup>>
const call = (client: Setup['client'], args: Record<string, unknown>) => client.callTool({ name: 'update_routine', arguments: args })
const methods = (fetchFn: Setup['fetchFn']) => fetchFn.mock.calls.map(([, init]) => init?.method ?? 'GET')

const change = {
  routineId: R,
  name: 'Lower B2',
  exercises: [{ from: 3 }, { exerciseName: 'Nordic curl', targetSets: 3, targetReps: '6' }, { from: 1, targetSets: 5 }],
  removeExercises: [2],
}

describe('update_routine preview', () => {
  it('should_readOnceAndShowChangesOriginsAndConfirm_when_previewing', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: routine() })
    // When
    const text = textOf(await call(client, change))
    // Then
    expect(methods(fetchFn).filter((m) => m !== 'GET')).toEqual([])
    for (const part of [
      'Preview — nothing has been changed.',
      'Name: Lower B → Lower B2',
      '#1 (was #3) Lunge (unchanged)',
      '#2 new Nordic curl',
      '#3 (was #1) Squat',
      'STRENGTH | target: 3 x 5 → STRENGTH | target: 5 x 5',
      'Removed: #2 Leg curl',
      'nothing in Reprise restores them',
    ]) expect(text).toContain(part)
    expect(text.trimEnd().endsWith('call update_routine again with the same arguments plus dryRun: false and expectedVersion: 4')).toBe(true)
  })

  it('should_refuseWithoutAnyWrite_when_aPositionIsUnaccounted', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: routine() })
    // When
    const result = await call(client, { routineId: R, exercises: [{ from: 1 }], removeExercises: [] })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('not accounted for')
    expect(methods(fetchFn).every((m) => m === 'GET')).toBe(true)
  })

  it('should_refuseIncompatibleEditOnVariedEntry_when_previewing', async () => {
    // Given: an exercise with targetSetReps
    const r = routine()
    r.exercises[0]!.targetSetReps = ['12', '10', '8']
    const { client, fetchFn } = await setup({ current: r })
    // When
    const result = await call(client, {
      routineId: R,
      exercises: [{ from: 1, targetSets: 4 }, { from: 2 }, { from: 3 }],
    })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Exercise 1 has 3 per-set reps but targetSets 4: send targetSetReps with 4 values, or targetReps to make every set the same.')
    expect(methods(fetchFn).every((m) => m === 'GET')).toBe(true)
  })

  it('should_allowReorderOfVariedEntry_when_previewing', async () => {
    // Given: an exercise with targetSetReps
    const r = routine()
    r.exercises[0]!.targetSetReps = ['12', '10', '8']
    const { client } = await setup({ current: r })
    // When
    const result = await call(client, {
      routineId: R,
      exercises: [{ from: 2 }, { from: 1 }, { from: 3 }],
    })
    // Then
    expect(result.isError).not.toBe(true)
    expect(textOf(result)).toContain('#2 (was #1) Squat (unchanged)')
  })

  it('should_warnOfALostSuperset_when_aReorderBreaksAdjacency', async () => {
    // Given
    const { client } = await setup({ current: routine() })
    // When
    const text = textOf(await call(client, { routineId: R, exercises: [{ from: 1 }, { from: 3 }, { from: 2 }] }))
    // Then
    expect(text).toContain('Superset: #1 loses its superset pairing')
  })

  it('should_sayNothingWouldChange_when_everythingMatches', async () => {
    // Given
    const { client } = await setup({ current: routine() })
    // When
    const text = textOf(await call(client, { routineId: R, name: 'Lower B', archived: false }))
    // Then
    expect(text).toContain('Name: Lower B → Lower B (unchanged)')
    expect(text).toContain('Nothing would change.')
  })

  it('should_sayCannotChangeSafely_when_theReadHasNoVersion', async () => {
    // Given
    const { client } = await setup({ current: routine(null) })
    // When
    const text = textOf(await call(client, { routineId: R, name: 'X' }))
    // Then
    expect(text).toContain("did not report a version for this routine")
    expect(text).not.toContain('dryRun: false')
  })

  it('should_sendNothingAndListCandidates_when_aNameIsUnknown', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: routine() })
    // When
    const text = textOf(await call(client, { routineId: R, exercises: [{ exerciseName: 'Zzz' }, { from: 1 }, { from: 2 }, { from: 3 }] }))
    // Then
    expect(text).toContain('Nothing was changed.')
    expect(methods(fetchFn).every((m) => m === 'GET')).toBe(true)
  })

  it('should_showPlaceAndDescriptionChanges_when_namedInTheArgs', async () => {
    // Given
    const { client } = await setup({ current: routine(4, { description: 'old' }) })
    // When
    const text = textOf(await call(client, { routineId: R, place: 'Gym', description: null, archived: true }))
    // Then
    expect(text).toContain('Description: old → (cleared)')
    expect(text).toContain('Place: (none) → Gym')
    expect(text).toContain('Archived: no → yes')
  })

  it('should_nameTheReadScope_when_theReadIs403', async () => {
    // Given
    const { client } = await harness((server, c) => { registerUpdateRoutine(server, c, ALL, () => NOW) }, () => json({ code: 'INSUFFICIENT_SCOPE' }, 403))
    // When
    const result = await call(client, { routineId: R, name: 'X' })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('routines:read')
  })

  it('should_showPerSetRepsAndWeights_when_previewingUpdate', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: routine() })
    // When
    const text = textOf(await call(client, {
      routineId: R,
      exercises: [
        { from: 1, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, 65, 70] },
        { from: 2 },
        { from: 3 },
      ],
    }))
    // Then
    expect(methods(fetchFn).every((m) => m === 'GET')).toBe(true)
    expect(text).toContain('target: 12 / 10 / 8')
    expect(text).toContain('start: 60 / 65 / 70 kg')
  })
})

describe('update_routine confirm', () => {
  const confirm = { ...change, dryRun: false, expectedVersion: 4 }

  it('should_readThenPutOnceWithIfMatch_when_theVersionStillMatches', async () => {
    // Given
    const { client, fetchFn, posts } = await setup({ current: routine() })
    // When
    const result = await call(client, confirm)
    // Then
    expect(methods(fetchFn).slice(-2)).toEqual(['GET', 'PUT'])
    expect(posts()).toHaveLength(1)
    expect(posts()[0]?.headers['if-match']).toBe('4')
    const body = posts()[0]?.body as { exercises: { id: string; kind?: string; bodyweight?: boolean }[] }
    expect(body.exercises.map((e) => e.id).filter((id) => id === E3 || id === E1)).toEqual([E3, E1])
    expect(body.exercises).toHaveLength(3)
    for (const e of body.exercises.filter((x) => x.id === E1 || x.id === E3)) {
      expect(e.kind).toBe('STRENGTH')
      expect(e.bodyweight).toBe(false)
    }
    expect(textOf(result)).toContain('Saved.')
  })

  it('should_keepPerSetArraysAndStampPerSetTargets_when_confirmingNameOnlyChange', async () => {
    // Given
    const r = routine()
    r.exercises[0]!.targetSetReps = ['12', '10', '8']
    r.exercises[0]!.targetSetWeightsKg = [60, null, 80]
    const { client, posts } = await setup({ current: r })
    // When
    const result = await call(client, { routineId: R, name: 'Lower B2', dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(1)
    const body = posts()[0]?.body as { perSetTargets?: boolean; exercises: { targetSetReps?: string[]; targetSetWeightsKg?: (number | null)[] }[] }
    expect(body.perSetTargets).toBe(true)
    expect(body.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])
    expect(body.exercises[0]?.targetSetWeightsKg).toEqual([60, null, 80])
  })

  it('should_refuseIncompatibleEditOnVariedEntry_when_confirming', async () => {
    // Given
    const r = routine()
    r.exercises[0]!.targetSetReps = ['12', '10', '8']
    const { client, posts } = await setup({ current: r })
    // When
    const result = await call(client, {
      routineId: R,
      exercises: [{ from: 1, targetSets: 4 }, { from: 2 }, { from: 3 }],
      dryRun: false,
      expectedVersion: 4,
    })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Exercise 1 has 3 per-set reps but targetSets 4: send targetSetReps with 4 values, or targetReps to make every set the same.')
    expect(posts()).toHaveLength(0)
  })

  it('should_sendTargetSetRepsAndTargetRepsNull_when_confirmingTargetSetRepsOnUniformEntry', async () => {
    // Given
    const { client, posts } = await setup({ current: routine() })
    // When
    const result = await call(client, {
      routineId: R,
      exercises: [{ from: 1, targetSetReps: ['12', '10', '8'] }, { from: 2 }, { from: 3 }],
      dryRun: false,
      expectedVersion: 4,
    })
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(1)
    const body = posts()[0]?.body as { exercises: { targetReps?: string | null; targetSetReps?: string[] | null }[] }
    expect(body.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])
    expect(body.exercises[0]?.targetReps).toBeNull()
  })

  it('should_sendTargetRepsAndTargetSetRepsNull_when_confirmingScalarOnStoredArrayEntry', async () => {
    // Given
    const r = routine()
    r.exercises[0]!.targetSetReps = ['12', '10', '8']
    delete r.exercises[0]!.targetReps
    const { client, posts } = await setup({ current: r })
    // When
    const result = await call(client, {
      routineId: R,
      exercises: [{ from: 1, targetReps: '8' }, { from: 2 }, { from: 3 }],
      dryRun: false,
      expectedVersion: 4,
    })
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(1)
    const body = posts()[0]?.body as { exercises: { targetReps?: string | null; targetSetReps?: string[] | null }[] }
    expect(body.exercises[0]?.targetReps).toBe('8')
    expect(body.exercises[0]?.targetSetReps).toBeNull()
  })

  it('should_clearTargetSetRepsAndSetScalar_when_confirmingTargetSetRepsNullWithTargetReps', async () => {
    // Given
    const r = routine()
    r.exercises[0]!.targetSetReps = ['12', '10', '8']
    const { client, posts } = await setup({ current: r })
    // When
    const result = await call(client, {
      routineId: R,
      exercises: [{ from: 1, targetSetReps: null, targetReps: '10' }, { from: 2 }, { from: 3 }],
      dryRun: false,
      expectedVersion: 4,
    })
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(1)
    const body = posts()[0]?.body as { exercises: { targetReps?: string | null; targetSetReps?: string[] | null }[] }
    expect(body.exercises[0]?.targetReps).toBe('10')
    expect(body.exercises[0]?.targetSetReps).toBeNull()
  })

  it('should_refuseKindHoldOnStoredArrayEntry_unless_bothArraysNull', async () => {
    // Given
    const r = routine()
    r.exercises[0]!.targetSetReps = ['12', '10', '8']
    const { client, posts } = await setup({ current: r })
    // When
    const refused = await call(client, {
      routineId: R,
      exercises: [{ from: 1, kind: 'HOLD' }, { from: 2 }, { from: 3 }],
      dryRun: false,
      expectedVersion: 4,
    })
    // Then
    expect(refused.isError).toBe(true)
    expect(textOf(refused)).toBe('Exercise 1 has per-set targets; clear targetSetReps and targetSetWeightsKg to change kind to HOLD.')
    expect(posts()).toHaveLength(0)

    // And allowed when cleared
    const allowed = await call(client, {
      routineId: R,
      exercises: [{ from: 1, kind: 'HOLD', targetSetReps: null, targetSetWeightsKg: null }, { from: 2 }, { from: 3 }],
      dryRun: false,
      expectedVersion: 4,
    })
    expect(allowed.isError).not.toBe(true)
    expect(posts()).toHaveLength(1)
  })

  it('should_sendNoPut_when_theConfirmReadShowsAnotherVersion', async () => {
    // Given
    const { client, posts } = await setup({ current: routine(5) })
    // When
    const result = await call(client, confirm)
    // Then
    expect(posts()).toHaveLength(0)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('The routine changed since it was previewed; nothing was written. It is now version 5. Preview again before confirming.')
  })

  it('should_makeOneDiagnosticReadAndStop_when_putAnswers409', async () => {
    // Given
    const { client, fetchFn, posts } = await setup({ current: routine(), put: () => json({ code: 'VERSION_CONFLICT' }, 409) })
    // When
    const result = await call(client, confirm)
    // Then
    expect(posts()).toHaveLength(1)
    expect(methods(fetchFn).slice(-3)).toEqual(['GET', 'PUT', 'GET'])
    expect(result.isError).toBe(true)
  })

  it('should_notRetry_when_putAnswers500', async () => {
    // Given
    const { client, posts } = await setup({ current: routine(), put: () => json({}, 500) })
    // When
    const result = await call(client, confirm)
    // Then
    expect(posts()).toHaveLength(1)
    expect(textOf(result)).toContain('may or may not have been saved')
  })

  it('should_refuseBeforeAnyRequest_when_confirmLacksExpectedVersion', async () => {
    // Given
    const { handler, fetchFn } = stubHandler((s, c) => { registerUpdateRoutine(s, c, ALL, () => NOW) })
    // When
    const result = await handler({ routineId: R, name: 'X', dryRun: false })
    // Then
    expect(textOf(result)).toBe(EXPECTED_VERSION_MESSAGE)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_sendNoPut_when_theConfirmReadFails', async () => {
    // Given
    const { client, posts } = await harness((server, c) => { registerUpdateRoutine(server, c, ALL, () => NOW) }, () => json({}, 404))
    // When
    const result = await call(client, confirm)
    // Then
    expect(posts()).toHaveLength(0)
    expect(result.isError).toBe(true)
  })
})

const setupDelete = (s: State) => harness((server, client) => { registerDeleteRoutine(server, client) }, api(s))
const callDelete = (client: Setup['client'], args: Record<string, unknown>) => client.callTool({ name: 'delete_routine', arguments: args })

describe('delete_routine', () => {
  it('should_previewWithCountAndArchiveHint_when_dryRun', async () => {
    // Given
    const { client, fetchFn } = await setupDelete({ current: routine() })
    // When
    const text = textOf(await callDelete(client, { routineId: R }))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(text).toContain('3 exercises')
    expect(text).toContain('archived: true')
    expect(text.trimEnd().endsWith('call delete_routine again with the same arguments plus dryRun: false and expectedVersion: 4')).toBe(true)
  })

  it('should_deleteWithIfMatchAndNoReadFirst_when_confirming', async () => {
    // Given
    const { client, fetchFn, posts } = await setupDelete({ current: routine() })
    // When
    const result = await callDelete(client, { routineId: R, dryRun: false, expectedVersion: 4 })
    // Then
    expect(methods(fetchFn)).toEqual(['DELETE'])
    expect(posts()[0]?.headers['if-match']).toBe('4')
    expect(textOf(result)).toBe(`Deleted routine ${R}. The Reprise app removes it after its next sync.`)
  })

  it('should_makeOneDiagnosticRead_when_deleteAnswers409', async () => {
    // Given
    const { client, fetchFn } = await setupDelete({ current: routine(6), del: () => json({ code: 'VERSION_CONFLICT' }, 409) })
    // When
    const result = await callDelete(client, { routineId: R, dryRun: false, expectedVersion: 4 })
    // Then
    expect(methods(fetchFn)).toEqual(['DELETE', 'GET'])
    expect(textOf(result)).toContain('version 6')
  })

  it('should_sayItMayAlreadyBeGone_when_deleteAnswers404', async () => {
    // Given
    const { client } = await setupDelete({ current: routine(), del: () => json({}, 404) })
    // When
    const result = await callDelete(client, { routineId: R, dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Not found, or not visible to this account. This call deleted nothing; if an earlier confirm timed out, the routine may already be gone.')
  })

  it('should_offerNoConfirm_when_previewHasNoVersion', async () => {
    // Given
    const { client } = await setupDelete({ current: routine(null) })
    // When
    const text = textOf(await callDelete(client, { routineId: R }))
    // Then
    expect(text).toContain("did not report a version for this routine")
    expect(text).not.toContain('dryRun: false')
  })

  it('should_useWriteWording_when_deleteFailsWith503', async () => {
    // Given
    const { client } = await setupDelete({ current: routine(), del: () => json({}, 503) })
    // When
    const result = await callDelete(client, { routineId: R, dryRun: false, expectedVersion: 4 })
    // Then
    expect(textOf(result)).toContain('may or may not have been saved')
  })

  it('should_refuseAndSendNothing_when_confirmLacksExpectedVersion', async () => {
    // Given
    const { client, fetchFn } = await setupDelete({ current: routine() })
    // When
    const outcome = await rejected(client, 'delete_routine', { routineId: R, dryRun: false })
    // Then
    expect(outcome).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })
})
