import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import * as writes from './writes'
import { prescribe } from '../progression/prescribe'
import { effectivePlaceId } from './start'
import { useStartSession } from './useStartSession'
import { useRoutines } from '../routine/hooks/useRoutines'
import { useNavigate } from 'react-router'

function StartHarness() {
  const { startBlank, startFrom, ready, error } = useStartSession()
  const routines = useRoutines()
  const go = useNavigate()
  const open = async (pending: Promise<string | null>) => { const id = await pending; if (id) void go(`/sessions/${id}`) }
  return <>{error && <p role="alert">{error}</p>}
    <button onClick={() => void open(startBlank(null))}>Start blank</button>
    {routines?.map((routine) => <button key={routine.id} disabled={!ready} onClick={() => void open(startFrom(routine.id))}>{String(routine.data.name)}</button>)}
  </>
}

const navigate = vi.fn()
vi.mock('react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('react-router')>()),
  useNavigate: () => navigate,
}))

vi.mock('../progression/prescribe', () => ({
  prescribe: vi.fn(() => ({
    rule: 'NONE',
    weightKg: null,
    reps: null,
    durationSeconds: null,
    reason: { code: 'NO_RULE' },
    evidence: null,
  })),
}))

// Both write paths below call the real `createSession` by default — only the two failure tests
// override it for one call, with `mockRejectedValueOnce`.
vi.mock('./writes', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./writes')>()
  return { ...actual, createSession: vi.fn(actual.createSession) }
})

// Correction 1: real hex UUIDs. `composeFromRoutine` copies `routine.id` straight into
// `SessionDraft.routineId`, which `parseSessionDraft` validates as `z.string().uuid()` — a
// non-hex fixture id throws inside `createSession` the moment the routine is chosen.
const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000d1'
const ROUTINE_EXERCISE_ID = '018f0000-0000-7000-8000-0000000000a1'
const CATALOGUE_EXERCISE_ID = '018f0000-0000-7000-8000-0000000000b1'
const PLACE_ID = '018f0000-0000-7000-8000-0000000000c1'

beforeEach(async () => {
  await db.open()
  await db.routines.clear()
  await db.places.clear()
  await db.exercises.clear()
  await db.workoutSessions.clear()
  await db.outbox.clear()
  navigate.mockClear()
  vi.mocked(prescribe).mockClear()
  vi.setSystemTime(new Date('2026-08-27T10:00:00Z'))
})

async function givenARoutine() {
  await db.routines.put({
    id: ROUTINE_ID,
    version: 2,
    updatedAt: '2026-08-20T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: {
      name: 'Push Day',
      placeId: '018f0000-0000-7000-8000-0000000000d7',
      exercises: [
        { id: ROUTINE_EXERCISE_ID, exerciseId: CATALOGUE_EXERCISE_ID, orderIndex: 0,
          kind: 'STRENGTH', targetSets: 3, targetReps: '10', targetRestSeconds: 90 },
      ],
    },
  })
}

describe('StartHarness', () => {
  it('should_composeAndOpenTheSession_when_aRoutineIsChosen', async () => {
    // given
    await givenARoutine()
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(await screen.findByRole('button', { name: /push day/i }))

    // then: no network was involved at any point — this is the tap the feature exists to make cheap
    await vi.waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))
    const [session] = await db.workoutSessions.toArray()
    expect(session?.data.routineId).toBe(ROUTINE_ID)
    expect(session?.data.exercises as unknown[]).toHaveLength(1)
    expect(navigate).toHaveBeenCalledWith(`/sessions/${session?.id}`)
  })

  it('should_queueTheNewSession_when_composedOffline', async () => {
    // given
    await givenARoutine()
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(await screen.findByRole('button', { name: /push day/i }))

    // then
    await vi.waitFor(async () => expect(await db.outbox.count()).toBe(1))
  })

  it('should_openAnEmptySession_when_startedBlank', async () => {
    // given
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(screen.getByRole('button', { name: /start blank/i }))

    // then
    await vi.waitFor(async () => {
      const [session] = await db.workoutSessions.toArray()
      expect(session?.data.exercises).toEqual([])
      expect(session?.data.routineId).toBeNull()
    })
  })

  // Important 2 — both write paths on this screen ran `createSession` (which can throw) as a bare
  // `void` with no `.catch`: a failure showed the user nothing at all.
  it('should_showAnErrorMessage_when_startingBlankFails', async () => {
    // given
    vi.mocked(writes.createSession).mockRejectedValueOnce(new Error('Could not reach storage'))
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(screen.getByRole('button', { name: /start blank/i }))

    // then: a real message, not silence
    expect(await screen.findByText('Could not reach storage')).toBeInTheDocument()
    expect(navigate).not.toHaveBeenCalled()
  })

  // Important 3 — a screen reader must be told a save failed, not just a sighted user.
  it('should_announceTheErrorToAssistiveTech_when_startingBlankFails', async () => {
    // given
    vi.mocked(writes.createSession).mockRejectedValueOnce(new Error('Could not reach storage'))
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(screen.getByRole('button', { name: /start blank/i }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not reach storage')
  })

  it('should_showAnErrorMessage_when_startingFromARoutineFails', async () => {
    // given
    await givenARoutine()
    vi.mocked(writes.createSession).mockRejectedValueOnce(new Error('Could not reach storage'))
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(await screen.findByRole('button', { name: /push day/i }))

    // then
    expect(await screen.findByText('Could not reach storage')).toBeInTheDocument()
    expect(navigate).not.toHaveBeenCalled()
  })

  // Important 2 — a routine deleted on another device mid-sync (or a genuine Dexie read failure)
  // must not leave the tap doing nothing: that is the worst outcome on this screen.
  it('should_showAnErrorMessage_when_theRoutineNoLongerExistsOnThisDevice', async () => {
    // given: the list (a separate live query) still shows the routine, but a direct lookup for
    // it comes back empty — exactly what a deletion racing in from another device looks like
    await givenARoutine()
    const getSpy = vi.spyOn(db.routines, 'get').mockResolvedValueOnce(undefined)
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(await screen.findByRole('button', { name: /push day/i }))

    // then: a real message, not silence
    expect(await screen.findByText(/no longer/i)).toBeInTheDocument()
    expect(navigate).not.toHaveBeenCalled()
    getSpy.mockRestore()
  })

  it('should_showAnErrorMessage_when_theRoutineLookupFails', async () => {
    // given: a Dexie read failure, not a business rejection
    await givenARoutine()
    const getSpy = vi.spyOn(db.routines, 'get').mockRejectedValueOnce(new Error('Could not reach storage'))
    render(<MemoryRouter><StartHarness /></MemoryRouter>)

    // when
    await userEvent.click(await screen.findByRole('button', { name: /push day/i }))

    // then
    expect(await screen.findByText('Could not reach storage')).toBeInTheDocument()
    expect(navigate).not.toHaveBeenCalled()
    getSpy.mockRestore()
  })
})

const mirrored = (id: string, data: Record<string, unknown>) => ({
  id,
  version: 1,
  updatedAt: '',
  deletedAt: null,
  clientUpdatedAt: null,
  data,
})

describe('StartHarness progression context', () => {
  it('should_useExplicitPlaceOverRoutine_andSkipBothTiersWithoutAnyPlace', () => {
    // Given / When / Then: review focus 3, including the vice-versa case
    expect(effectivePlaceId('other', 'home')).toBe('other')
    expect(effectivePlaceId('other', null)).toBe('other')
    expect(effectivePlaceId(undefined, 'home')).toBe('home')
    expect(effectivePlaceId(undefined, null)).toBeNull()
  })

  it('should_useTheRoutinePlace_when_noOverrideWasChosen', async () => {
    // Given: a routine with Home, and a mirror containing Home
    await db.routines.put(
      mirrored(ROUTINE_ID, {
        name: 'Push',
        placeId: PLACE_ID,
        exercises: [{ exerciseId: CATALOGUE_EXERCISE_ID, kind: 'STRENGTH', targetReps: '5' }],
      }),
    )
    await db.places.put(mirrored(PLACE_ID, { name: 'Home', mode: 'DESCRIBED', equipment: [] }))
    // When
    render(<MemoryRouter><StartHarness /></MemoryRouter>)
    await userEvent.click(await screen.findByRole('button', { name: 'Push' }))
    // Then: the composed draft's effective place, not a global/default place
    await waitFor(() => expect(vi.mocked(prescribe)).toHaveBeenCalled())
    expect(vi.mocked(prescribe).mock.calls[0]?.[1]).toMatchObject({ placeId: PLACE_ID })

    await waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))
    const [session] = await db.workoutSessions.toArray()
    expect(session?.data.placeId).toBe(PLACE_ID)
  })

  it('should_skipPlaceTiers_when_routineHasNoPlace', async () => {
    // Given / When / Then: review focus 3
    await db.routines.put(
      mirrored(ROUTINE_ID, {
        name: 'Push',
        placeId: null,
        exercises: [{ exerciseId: CATALOGUE_EXERCISE_ID, kind: 'STRENGTH', targetReps: '5' }],
      }),
    )
    render(<MemoryRouter><StartHarness /></MemoryRouter>)
    await userEvent.click(await screen.findByRole('button', { name: 'Push' }))
    await waitFor(() => expect(vi.mocked(prescribe)).toHaveBeenCalled())
    expect(vi.mocked(prescribe).mock.calls[0]?.[1]).toMatchObject({ placeId: null })

    await waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))
    const [session] = await db.workoutSessions.toArray()
    expect(session?.data.placeId).toBeNull()
  })

  it('should_applyLinearPrescriptionToComposedDraft_when_prescribed', async () => {
    vi.mocked(prescribe).mockReturnValueOnce({
      rule: 'LINEAR',
      weightKg: 102.5,
      setWeightsKg: null,
      reps: 5,
      durationSeconds: null,
      reason: {
        code: 'LINEAR_UP',
        fromKg: 100,
        toKg: 102.5,
        reps: 5,
        date: '2026-08-20',
        source: { tier: 'DEFAULT', equipment: null },
      },
      evidence: null,
    })
    await db.routines.put(
      mirrored(ROUTINE_ID, {
        name: 'Push',
        placeId: PLACE_ID,
        exercises: [
          {
            exerciseId: CATALOGUE_EXERCISE_ID,
            kind: 'STRENGTH',
            targetSets: 3,
            targetReps: '5',
          },
        ],
      }),
    )
    await db.places.put(mirrored(PLACE_ID, { name: 'Home', mode: 'DESCRIBED', equipment: [] }))

    render(<MemoryRouter><StartHarness /></MemoryRouter>)
    await userEvent.click(await screen.findByRole('button', { name: 'Push' }))

    await waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))
    const [session] = await db.workoutSessions.toArray()
    const sessionExercises = session?.data.exercises as Array<{
      targetWeightKg: number | null
      sets: Array<{ weightKg: number | null }>
    }>
    expect(sessionExercises[0]?.targetWeightKg).toBe(102.5)
    expect(sessionExercises[0]?.sets.map((s) => s.weightKg)).toEqual([102.5, 102.5, 102.5])
  })

  it('should_prescribeInTheAccountUnit_when_theAccountShowsPounds', async () => {
    // given: a pound account and a routine to start
    localStorage.setItem('reprise.units', 'lb')
    await givenARoutine()

    try {
      // when: the routine is started
      render(<MemoryRouter><StartHarness /></MemoryRouter>)
      await userEvent.click(await screen.findByRole('button', { name: 'Push Day' }))
      await waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))

      // then: progression was asked in pounds, so its default tier steps in whole pounds
      expect(vi.mocked(prescribe).mock.calls.at(-1)?.[1].unit).toBe('lb')
    } finally {
      localStorage.removeItem('reprise.units')
    }
  })

  it('should_disableRoutineButtons_until_mirrorsResolve', async () => {
    await db.routines.put(
      mirrored(ROUTINE_ID, {
        name: 'Push',
        placeId: null,
        exercises: [],
      }),
    )
    let resolvePlaces!: (val: unknown[]) => void
    const placesPromise = new Promise<unknown[]>((res) => {
      resolvePlaces = res
    })
    const placesSpy = vi.spyOn(db.places, 'toArray').mockImplementationOnce(() => placesPromise as never)

    render(<MemoryRouter><StartHarness /></MemoryRouter>)
    const button = await screen.findByRole('button', { name: 'Push' })
    expect(button).toBeDisabled()

    resolvePlaces([])
    await waitFor(() => expect(button).toBeEnabled())
    placesSpy.mockRestore()
  })

  it('should_excludeTomorrowSessionFromPrescriptionContext_when_sessionIsCompleted', async () => {
    // Given: a COMPLETED session dated tomorrow in the mirror
    await db.routines.put(
      mirrored(ROUTINE_ID, {
        name: 'Push',
        placeId: null,
        exercises: [{ exerciseId: CATALOGUE_EXERCISE_ID, kind: 'STRENGTH', targetReps: '5' }],
      }),
    )
    const tomorrow = mirrored('future-session', {
      status: 'COMPLETED',
      performedOn: '2026-08-28',
      exercises: [],
    })
    const past = mirrored('past-session', {
      status: 'COMPLETED',
      performedOn: '2026-08-26',
      exercises: [],
    })
    await db.workoutSessions.bulkPut([tomorrow, past])

    // When
    render(<MemoryRouter><StartHarness /></MemoryRouter>)
    await userEvent.click(await screen.findByRole('button', { name: 'Push' }))

    // Then: assert the sessions passed in the context exclude it
    await waitFor(() => expect(vi.mocked(prescribe)).toHaveBeenCalled())
    const calledSessions = vi.mocked(prescribe).mock.calls[0]?.[1]?.sessions
    expect(calledSessions?.map((s) => s.id)).toEqual(['past-session'])
  })
})
