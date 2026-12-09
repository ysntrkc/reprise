import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { setWeightUnit } from '../theme/preferences'
import { db } from '../db/schema'
import { scheduleRestSound, unlockRestSound } from '../features/session/restSound'
import { createSession } from '../features/session/writes'
import * as writes from '../features/session/writes'
import type { SessionDraft, SessionExerciseDraft } from '../features/session/types'
import SessionPage from './SessionPage'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'

// A real tone needs a browser; the sound module's own tests cover it. Here only the calls matter.
vi.mock('../features/session/restSound', () => ({
  unlockRestSound: vi.fn(),
  scheduleRestSound: vi.fn(() => vi.fn()),
}))

// Every test but the deliberate failure cases below calls the real writes.
vi.mock('../features/session/writes', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../features/session/writes')>()
  return {
    ...actual,
    completeSession: vi.fn(actual.completeSession),
    deleteSession: vi.fn(actual.deleteSession),
    updateSession: vi.fn(actual.updateSession),
  }
})

// Correction 1: every id below is a real hex UUID. `validate.ts` runs `z.string().uuid()` on
// `id`, `exerciseId`, `routineId` and every set's `id`, and `SessionPage` writes through
// `updateSession`/`completeSession`, both of which call `parseSessionDraft` — a non-hex fixture
// id throws the moment a test in this file exercises a write.
const BENCH_ENTRY_ID = '018f0000-0000-7000-8000-0000000000e1'
const BENCH_SET_ID = '018f0000-0000-7000-8000-0000000000f1'
const CATALOGUE_EXERCISE_ID = '018f0000-0000-7000-8000-0000000000c1'
const CATALOGUE_ENTRY_ID = '018f0000-0000-7000-8000-0000000000c2'
const CATALOGUE_SET_ID = '018f0000-0000-7000-8000-0000000000c3'
const PICKED_EXERCISE_ID = '018f0000-0000-7000-8000-0000000000d1'
const MISSING_SESSION_ID = '018f0000-0000-7000-8000-000000000fff'
const SUPERSET_GROUP = '018f0000-0000-7000-8000-0000000000ab'
const ALPHA_ID = '018f0000-0000-7000-8000-0000000000a1'
const ALPHA_SET_ID = '018f0000-0000-7000-8000-0000000000a2'
const BRAVO_ID = '018f0000-0000-7000-8000-0000000000a3'
const BRAVO_SET_ID = '018f0000-0000-7000-8000-0000000000a4'
const CHARLIE_ID = '018f0000-0000-7000-8000-0000000000a5'

const draft = (overrides: Partial<SessionDraft> = {}): SessionDraft => ({
  performedOn: '2026-08-27', placeId: '018f0000-0000-7000-8000-0000000000d6', status: 'DRAFT', startedAt: null, completedAt: null,
  durationSeconds: null, perceivedEffort: null, note: null, routineId: null,
  exercises: [
    {
      id: BENCH_ENTRY_ID, exerciseId: null, customName: 'Bench Press',
      orderIndex: 0, kind: 'STRENGTH', bodyweight: false, supersetGroup: null, targetSets: 3,
      targetReps: 10, targetSetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: 90,
      note: null,
      sets: [{
        id: BENCH_SET_ID, setIndex: 0, setType: 'WORKING', reps: 10,
        repsLabel: null, weightKg: 60, perSide: false, durationSeconds: null, distanceKm: null,
        rpm: null, rir: null, rpe: null, restSeconds: 90, completed: false, note: null,
      }],
    },
  ],
  ...overrides,
})

function renderAt(id: string) {
  return render(
    <MemoryRouter initialEntries={[`/sessions/${id}`]}>
      <Routes>
        <Route path="/sessions/:id" element={<SessionPage />} />
        <Route path="/sessions" element={<p>History</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

async function openList() {
  const position = await screen.findByRole('button', { name: /^\d+ of \d+$/ })
  await userEvent.click(position)
}

async function openPicker() {
  await openList()
  await userEvent.click(screen.getByRole('button', { name: 'Add exercise' }))
}

beforeEach(async () => {
  await db.workoutSessions.clear()
  await db.outbox.clear()
  await db.exercises.clear()
  // `toFake: ['Date']` only: faking `setTimeout`/`setImmediate` too (the brief's
  // `shouldAdvanceTime: true`) breaks `fake-indexeddb`'s own transaction auto-commit, which is
  // scheduled through `setImmediate` — every Dexie write in this file then throws
  // `TransactionInactiveError`. Freezing only `Date` gives `useCorrectedClock`/BR-03's window a
  // fixed "now" while leaving IndexedDB's real task queue alone.
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-08-27T10:00:00Z'))
  // `useRestTimer` persists its end instant to the real `window.localStorage`, which — unlike
  // Dexie above — is not cleared between tests in this file by anything else. Left uncleared, a
  // rest started by one test is still "running" when the next test mounts.
  window.localStorage.clear()
  vi.mocked(unlockRestSound).mockClear()
  vi.mocked(scheduleRestSound).mockClear()
})

describe('SessionPage', () => {
  it('should_renderCompletedLedgersWithoutEquipmentOrPrescriptionReads_when_inList', async () => {
    const rack = await import('../features/equipment/useRack')
    const progression = await import('../features/progression/usePrescriptionReason')
    const rackRead = vi.spyOn(rack, 'useRack')
    const reasonRead = vi.spyOn(progression, 'usePrescriptionReason')
    const id = await createSession(db, draft({ status: 'COMPLETED', completedAt: '2026-08-27T09:30:00Z' }), '2026-08-27T09:00:00Z')
    renderAt(id)
    await screen.findByRole('region', { name: 'Bench Press' })
    expect(rackRead).not.toHaveBeenCalled()
    expect(reasonRead).not.toHaveBeenCalled()
    vi.restoreAllMocks()
  })

  it('should_openFocusAndShowHeaderBeforeRows_when_switchingToList', async () => {
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    expect(await screen.findByRole('button', { name: 'Log set 1' })).toHaveClass('min-h-14', 'bg-accent')
    expect(screen.queryByRole('button', { name: 'Complete session' })).not.toBeInTheDocument()
    await openList()
    const date = screen.getByLabelText('Date')
    const exercise = screen.getByRole('region', { name: 'Bench Press' })
    expect(date.compareDocumentPosition(exercise) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Complete session' })).not.toHaveClass('bg-accent')
  })

  it('should_startRestAndShowTheListWithCompletionNote_when_theOnlySetIsLogged', async () => {
    // given a quick-start session with one set
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)

    // when it is logged
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // then rest runs in the footer while the List shows the completion note and Complete
    expect(await screen.findByRole('status')).toHaveTextContent('Every set is logged. Complete the session when ready.')
    expect(screen.getByRole('button', { name: 'Skip' })).toBeInTheDocument()
    expect(screen.getByText('1:30')).toBeInTheDocument()
    expect(JSON.parse(localStorage.getItem('reprise.restTimer')!)).toMatchObject({ sessionId: id, totalMs: 90_000 })
    expect(screen.getByRole('button', { name: 'Complete session' })).toBeInTheDocument()
    expect((await db.workoutSessions.get(id))?.data.status).toBe('DRAFT')
  })

  it('should_nameNothingNext_when_restRunsAfterTheLastSet', async () => {
    // given every set logged
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // when / then the bar has no "next …" and neither has the full-screen rest
    expect(await screen.findByText('Rest')).toBeInTheDocument()
    expect(screen.queryByText(/Rest · next/)).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /1:30/ }))
    const dialog = screen.getByRole('dialog', { name: 'Rest' })
    expect(within(dialog).queryByText(/Next:/)).not.toBeInTheDocument()
  })

  it('should_notStartRest_when_theLastSetIsLoggedAndRestIsOff', async () => {
    // given no prescribed rest anywhere and the between-sets default off
    const base = draft()
    base.exercises[0]!.targetRestSeconds = null
    base.exercises[0]!.sets[0]!.restSeconds = null
    localStorage.setItem('reprise.rest.betweenSets', 'off')
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // then the list shows and nothing rests
    expect(await screen.findByRole('status')).toHaveTextContent('Every set is logged.')
    expect(screen.queryByRole('button', { name: 'Skip' })).not.toBeInTheDocument()
    expect(localStorage.getItem('reprise.restTimer')).toBeNull()
  })

  it('should_restSixtySeconds_when_aWarmupSetIsLogged', async () => {
    // given a warm-up set on an exercise that prescribes 90 s
    const base = draft()
    base.exercises[0]!.sets[0]!.setType = 'WARMUP'
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // then
    expect(await screen.findByText('1:00')).toBeInTheDocument()
  })

  it('should_readBackToTheExerciseName_when_noSetIsLive', async () => {
    // given every set logged on a catalogue exercise
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Barbell Bench Press - Medium Grip' } })
    const base = draft()
    base.exercises[0] = { ...base.exercises[0]!, exerciseId: CATALOGUE_EXERCISE_ID, customName: null }
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // when the rest is skipped and the footer returns to the List's action
    await userEvent.click(await screen.findByRole('button', { name: 'Skip' }))

    // then it names the exercise, with no "set —"
    expect(screen.getByRole('button', { name: 'Back to Barbell Bench Press - Medium Grip' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Back to set/ })).not.toBeInTheDocument()
  })

  it('should_showTheEarlierSessionsSetsAsLastTime_when_theCurrentSessionAlsoHasTheExercise', async () => {
    // given a completed earlier session and a current one planning 100 kg of the same exercise
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Barbell Bench Press - Medium Grip' } })
    const withBench = (setId: string, weightKg: number, status: 'DRAFT' | 'COMPLETED', performedOn: string) => {
      const base = draft({ performedOn, status, completedAt: status === 'COMPLETED' ? `${performedOn}T09:30:00Z` : null })
      const bench = base.exercises[0]!
      base.exercises[0] = { ...bench, exerciseId: CATALOGUE_EXERCISE_ID, customName: null,
        sets: [{ ...bench.sets[0]!, id: setId, weightKg, reps: 5, completed: status === 'COMPLETED' }] }
      return base
    }
    await createSession(db, withBench('018f0000-0000-7000-8000-0000000000b1', 80, 'COMPLETED', '2026-08-20'), '2026-08-20T09:00:00Z')
    const id = await createSession(db, withBench('018f0000-0000-7000-8000-0000000000b2', 100, 'DRAFT', '2026-08-27'), '2026-08-27T09:00:00Z')

    // when
    renderAt(id)

    // then only the earlier session is quoted
    expect(await screen.findByText(/Last time · 20 Aug:/)).toHaveTextContent('Last time · 20 Aug: 80×5')
    expect(screen.queryByText(/100×5/)).not.toBeInTheDocument()
  })

  it('should_hideTheLastTimeLine_when_noEarlierSessionHasTheExercise', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')

    // when
    renderAt(id)

    // then
    await screen.findByRole('button', { name: 'Log set 1' })
    expect(screen.queryByText(/Last time/)).not.toBeInTheDocument()
  })

  it('should_unlockRestSoundSynchronously_when_logSetIsClicked', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    const logSet = await screen.findByRole('button', { name: 'Log set 1' })
    vi.mocked(unlockRestSound).mockClear()

    // when the click is dispatched, with nothing awaited afterwards
    fireEvent.click(logSet)

    // then audio was already unlocked: iOS only allows it inside the tap itself
    expect(unlockRestSound).toHaveBeenCalledTimes(1)
    await screen.findByRole('button', { name: 'Skip' })
  })

  it('should_scheduleTheToneAtTheRestEnd_when_aSetIsLogged', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // then one tone is scheduled for the rest's end instant. The bar is on screen at the commit;
    // the tone is booked in an effect React runs in a later task, so the assertion waits for it.
    await screen.findByRole('button', { name: 'Skip' })
    await waitFor(() => expect(scheduleRestSound).toHaveBeenCalledExactlyOnceWith(Date.now() + 90_000, expect.any(Number)))
  })

  it('should_scheduleNoTone_when_theSoundPreferenceIsOff', async () => {
    // given the switch off in Settings
    localStorage.setItem('reprise.rest.sound', 'false')
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)

    // when a rest starts
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))
    await screen.findByRole('button', { name: 'Skip' })
    // The tone would be booked in an effect, in a later task than the commit that shows the bar.
    // Nothing on screen marks that task, so let it run: without this the absence proves nothing.
    await act(async () => {})

    // then no tone is scheduled
    expect(scheduleRestSound).not.toHaveBeenCalled()
  })

  it('should_keepTheWeight_when_logSetIsTappedWhileTheWeightWriteIsInFlight', async () => {
    // given: a set with no weight
    const base = draft()
    base.exercises[0]!.sets[0]!.weightKg = null
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: /^Weight \(kg\)/ }))
    await userEvent.type(screen.getByRole('textbox', { name: 'Weight (kg)' }), '60')

    // when: the weight write has started but not finished, and Log set is tapped
    fireEvent.click(screen.getByRole('button', { name: 'Use 60 kg' }))
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))

    // then: the logged set still carries the weight
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))!.data.exercises as SessionExerciseDraft[]
      expect(saved[0]!.sets[0]).toMatchObject({ weightKg: 60, completed: true })
    })
  })

  it('should_keepTheWeight_when_aSetIsAddedWhileTheWeightWriteIsInFlight', async () => {
    // given
    const base = draft()
    base.exercises[0]!.sets[0]!.weightKg = null
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: /^Weight \(kg\)/ }))
    await userEvent.type(screen.getByRole('textbox', { name: 'Weight (kg)' }), '60')

    // when
    fireEvent.click(screen.getByRole('button', { name: 'Use 60 kg' }))
    await userEvent.click(screen.getByRole('button', { name: 'Add set' }))

    // then: both sets exist and the first still has its weight
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))!.data.exercises as SessionExerciseDraft[]
      expect(saved[0]!.sets.map((s) => s.weightKg)).toEqual([60, 60])
    })
  })

  it.each([false, true])('should_offerWeightBasisOnBarbellOnly_when_perSideIs%s', async (perSide) => {
    // given
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Bench Press', equipment: 'barbell' } })
    const base = draft()
    base.exercises[0]!.exerciseId = CATALOGUE_EXERCISE_ID
    base.exercises[0]!.sets[0]!.perSide = perSide
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')

    // when
    renderAt(id)
    await screen.findByText(/20 kg bar · per side/)
    await userEvent.click(await screen.findByRole('button', { name: 'Set 1, working. Change type' }))

    // then
    if (perSide) {
      expect(screen.getByRole('button', { name: 'Per hand' })).toHaveAttribute('aria-pressed', 'true')
      await userEvent.click(screen.getByRole('button', { name: 'Total' }))
      await waitFor(() => expect(screen.queryByRole('group', { name: 'Weight is' })).not.toBeInTheDocument())
      expect(screen.getByRole('radio', { name: /Working/ })).toHaveFocus()
    } else {
      expect(screen.queryByRole('group', { name: 'Weight is' })).not.toBeInTheDocument()
    }
  })

  it('should_queueOnlyTheEditedSetsWeightBasis_when_totalIsTappedInFocus', async () => {
    // given
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Dumbbell Press', equipment: 'dumbbell' } })
    const base = draft()
    const exercise = base.exercises[0]!
    exercise.exerciseId = CATALOGUE_EXERCISE_ID
    exercise.sets[0]!.perSide = true
    exercise.sets.push({ ...exercise.sets[0]!, id: BRAVO_SET_ID, setIndex: 1 })
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    expect(await screen.findByText('60 kg · each hand · 120 kg total')).toBeInTheDocument()

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Set 1, working. Change type' }))
    await userEvent.click(screen.getByRole('button', { name: 'Total' }))

    // then
    await waitFor(async () => {
      const queued = await db.outbox.get(['WORKOUT_SESSION', id])
      expect((queued?.payload as SessionDraft).exercises[0]!.sets).toEqual([
        { ...exercise.sets[0], perSide: false }, exercise.sets[1],
      ])
    })
    expect(await screen.findByText('60 kg total · 30 kg each hand')).toBeInTheDocument()
  })

  it('should_offerPerHand_when_aDumbbellSetUsesTotal', async () => {
    // given
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Dumbbell Press', equipment: 'dumbbell' } })
    const base = draft()
    base.exercises[0]!.exerciseId = CATALOGUE_EXERCISE_ID
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)

    // when
    await screen.findByRole('button', { name: 'Dumbbell Press' })
    await userEvent.click(await screen.findByRole('button', { name: 'Set 1, working. Change type' }))

    // then
    expect(screen.getByRole('button', { name: 'Total' })).toHaveAttribute('aria-pressed', 'true')
    await userEvent.click(screen.getByRole('button', { name: 'Per hand' }))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Per hand' })).toHaveAttribute('aria-pressed', 'true'))
  })

  it('should_keepTheTagAndNote_when_theSetIsLoggedWhileTheyAreStillSaving', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Set 1, working. Change type' }))
    await userEvent.click(screen.getByRole('radio', { name: /Warm-up/ }))
    await userEvent.type(screen.getByLabelText('Note for this set'), 'empty bar')
    await userEvent.click(screen.getByRole('button', { name: 'Done' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))

    // then
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))!.data.exercises as SessionExerciseDraft[]
      expect(saved[0]!.sets[0]).toMatchObject({ setType: 'WARMUP', note: 'empty bar', completed: true })
    })
  })

  it('should_logTheSetOnce_when_logSetIsTappedTwiceBeforeTheWriteLands', async () => {
    // given
    const base = draft()
    base.exercises[0]!.sets.push({ ...base.exercises[0]!.sets[0]!, id: CATALOGUE_SET_ID, setIndex: 1 })
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    const logSet = await screen.findByRole('button', { name: 'Log set 1' })
    vi.mocked(writes.updateSession).mockClear()

    // when
    fireEvent.click(logSet)
    fireEvent.click(logSet)

    // then
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))!.data.exercises as SessionExerciseDraft[]
      expect(saved[0]!.sets.map((s) => s.completed)).toEqual([true, false])
    })
    expect(writes.updateSession).toHaveBeenCalledTimes(1)
  })

  it.each([false, true])('should_restoreExactDraftAtLiveVersion_when_removalOfCompleted%sIsUndone', async (completed) => {
    const original = draft()
    original.exercises[0]!.sets[0]!.completed = completed
    const id = await createSession(db, original, '2026-08-27T09:00:00Z')
    await db.workoutSessions.update(id, { version: 7 })
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.click(screen.getByRole('button', { name: 'Remove set 1 of Bench Press' }))
    expect(await screen.findByRole('status')).toHaveTextContent('Set 1 of Bench Press removed')
    await userEvent.click(screen.getByRole('button', { name: 'Undo' }))
    await vi.waitFor(async () => expect((await db.workoutSessions.get(id))?.data).toMatchObject(original))
    expect(writes.updateSession).toHaveBeenLastCalledWith(db, id, original, expect.any(String), 7)
    expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument()
  })

  it('should_dropUndoAndKeepPulledChanges_when_versionChangesDuringWindow', async () => {
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.click(screen.getByRole('button', { name: 'Remove set 1 of Bench Press' }))
    await screen.findByRole('button', { name: 'Undo' })
    const removed = (await db.workoutSessions.get(id))!
    const pulled = { ...removed.data, note: 'Edited on another device' }
    await act(async () => { await db.workoutSessions.update(id, { version: removed.version + 1, data: pulled }) })
    expect(await screen.findByText('This session changed since; undo is no longer available.')).toHaveAttribute('role', 'status')
    expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument()
    expect((await db.workoutSessions.get(id))?.data).toEqual(pulled)
  })

  it.each(['complete', 'delete'])('should_clearOwnedRest_when_sessionIs%s', async (operation) => {
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    localStorage.setItem('reprise.restTimer', JSON.stringify({ sessionId: id, endsAt: Date.now() + 90000, remainingMs: null, totalMs: 90000 }))
    renderAt(id)
    await screen.findByRole('button', { name: 'Skip' })
    await openList()
    if (operation === 'complete') await userEvent.click(screen.getByRole('button', { name: 'Complete session' }))
    else {
      await userEvent.click(screen.getByRole('button', { name: 'Delete session' }))
      await userEvent.click(screen.getByRole('button', { name: 'Confirm delete' }))
    }
    await vi.waitFor(() => expect(localStorage.getItem('reprise.restTimer')).toBeNull())
  })

  it('should_expireUndoAtSixSeconds_when_noLaterEditOccurs', async () => {
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'], shouldAdvanceTime: true })
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
    await user.click(screen.getByRole('button', { name: 'Remove set 1 of Bench Press' }))
    await vi.waitFor(() => expect(screen.getByRole('button', { name: 'Undo' })).toBeInTheDocument())
    // The button can be on screen before the passive effect that schedules its 6 s timeout has run;
    // under load the first advance below would then start before the timer exists. Flush it first.
    await act(async () => {})
    // `shouldAdvanceTime` also lets real time move the fake clock, so the "still there" check keeps
    // a second of slack for a loaded machine rather than sitting 100 ms before the deadline.
    await act(() => vi.advanceTimersByTime(5000))
    expect(screen.getByRole('button', { name: 'Undo' })).toBeInTheDocument()
    await act(() => vi.advanceTimersByTime(1000))
    expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument()
    vi.useRealTimers()
  })

  it('should_selectNextThenPreviousAndRestoreSelection_when_currentExerciseIsRemoved', async () => {
    const base = draft()
    const second = { ...base.exercises[0]!, id: BRAVO_ID, customName: 'Row', orderIndex: 1,
      sets: [{ ...base.exercises[0]!.sets[0]!, id: BRAVO_SET_ID }] }
    const id = await createSession(db, { ...base, exercises: [...base.exercises, second] }, '2026-08-27T09:00:00Z')
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.click(screen.getByRole('button', { name: 'Remove Bench Press' }))
    expect(await screen.findByRole('button', { name: 'Back to set 1 · Row' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Undo' }))
    expect(await screen.findByRole('button', { name: 'Back to set 1 · Bench Press' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Done editing' }))
    await userEvent.click(screen.getByRole('button', { name: /^Row/ }))
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.click(screen.getByRole('button', { name: 'Remove Row' }))
    expect(await screen.findByRole('button', { name: 'Back to set 1 · Bench Press' })).toBeInTheDocument()
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      expect(saved.exercises.map((e) => e.orderIndex)).toEqual([0])
    })
  })

  it('should_useBetweenExerciseDefaultAndShowRestInBothViews_when_unitFinishes', async () => {
    const base = draft()
    const second = { ...base.exercises[0]!, id: BRAVO_ID, customName: 'Row', orderIndex: 1,
      sets: [{ ...base.exercises[0]!.sets[0]!, id: BRAVO_SET_ID }] }
    localStorage.setItem('reprise.rest.betweenExercises', '180')
    const id = await createSession(db, { ...base, exercises: [...base.exercises, second] }, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))
    expect(await screen.findByText('3:00')).toBeInTheDocument()
    expect(screen.getByText('Rest · next Row · set 1')).toBeInTheDocument()
    await openList()
    expect(screen.getByRole('button', { name: 'Skip' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /3:00/ }))
    expect(screen.getByRole('dialog', { name: 'Rest' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Hide' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Skip' }))
    expect(screen.getByRole('button', { name: 'Back to set 1 · Row' })).toBeInTheDocument()
  })

  it('should_dropUndo_when_anotherEditIsSaved', async () => {
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.click(screen.getByRole('button', { name: 'Remove set 1 of Bench Press' }))
    await screen.findByRole('button', { name: 'Undo' })
    fireEvent.change(screen.getByLabelText('Date'), { target: { value: '2026-08-26' } })
    expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument()
    await vi.waitFor(async () => expect((await db.workoutSessions.get(id))?.data.performedOn).toBe('2026-08-26'))
  })

  it('should_keepHoldClockAndShowError_when_loggingFails', async () => {
    const base = draft()
    base.exercises[0]!.kind = 'HOLD'
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Start hold, set 1' }))
    vi.mocked(writes.updateSession).mockRejectedValueOnce(new Error('Could not save'))
    await userEvent.click(screen.getByRole('button', { name: /^Stop at/ }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not save')
    expect(localStorage.getItem('reprise.holdTimer')).not.toBeNull()
    expect(screen.getByRole('button', { name: /^Stop at/ })).toBeEnabled()
  })

  it('should_keepPersistedHoldThroughMirrorLoading_when_reopeningPage', async () => {
    const base = draft()
    base.exercises[0]!.kind = 'HOLD'
    base.exercises[0]!.sets[0] = { ...base.exercises[0]!.sets[0]!, reps: null, weightKg: null }
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    localStorage.setItem('reprise.holdTimer', JSON.stringify({ setId: BENCH_SET_ID, startedAt: Date.now() - 37_000 }))
    renderAt(id)
    expect(await screen.findByRole('button', { name: 'Stop at 0:37' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Stop at 0:37' }))
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      expect(saved.exercises[0]!.sets[0]).toMatchObject({ completed: true, durationSeconds: 37 })
    })
  })

  it('should_logHoldSecondsAndAdvance_when_holdIsStopped', async () => {
    const base = draft()
    base.exercises[0]!.kind = 'HOLD'
    base.exercises[0]!.sets[0] = { ...base.exercises[0]!.sets[0]!, reps: null, weightKg: null }
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Start hold, set 1' }))
    vi.setSystemTime(new Date('2026-08-27T10:00:37Z'))
    await userEvent.click(screen.getByRole('button', { name: /^Stop at/ }))
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      expect(saved.exercises[0]!.sets[0]).toMatchObject({ completed: true, durationSeconds: 37 })
    })
    expect(localStorage.getItem('reprise.holdTimer')).toBeNull()
  })

  it('should_keepCompletedSetsUnderOriginalAndClearWeights_when_swapping', async () => {
    const base = draft()
    base.exercises[0]!.sets[0]!.completed = true
    base.exercises[0]!.sets.push({ ...base.exercises[0]!.sets[0]!, id: CATALOGUE_SET_ID, setIndex: 1, completed: false })
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Swap' }))
    expect(screen.getByText(/1 logged sets stay under Bench Press/)).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText('Search exercises'), 'Cable Press')
    await userEvent.click(screen.getByRole('button', { name: 'Add “Cable Press” by name' }))
    expect(await screen.findByRole('button', { name: 'Cable Press' })).toBeInTheDocument()
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      expect(saved.exercises.map((e) => [e.customName, e.orderIndex])).toEqual([['Bench Press', 0], ['Cable Press', 1]])
      expect(saved.exercises[0]!.sets).toEqual([base.exercises[0]!.sets[0]])
      expect(saved.exercises[1]!.sets[0]).toMatchObject({ weightKg: null, reps: 10, completed: false, setIndex: 0 })
    })
  })

  it('should_useOneCatalogueLookupForLoadAndDetail_when_openingExercise', async () => {
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Squat', equipment: 'barbell', instructions: ['Brace first.'] } })
    const base = draft()
    base.exercises[0] = { ...base.exercises[0]!, exerciseId: CATALOGUE_EXERCISE_ID, customName: null }
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    expect(await screen.findByText(/20 kg bar · per side/)).toBeInTheDocument()
    const lookup = vi.spyOn(db.exercises, 'get')
    await userEvent.click(screen.getByRole('button', { name: 'Squat' }))
    expect(await screen.findByText('Brace first.')).toBeInTheDocument()
    expect(lookup).not.toHaveBeenCalled()
    lookup.mockRestore()
  })

  it('should_useMirroredRoutineName_when_sourceRoutineResolves', async () => {
    await db.routines.put({ id: PICKED_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Upper A' } })
    const id = await createSession(db, draft({ routineId: PICKED_EXERCISE_ID }), '2026-08-27T09:00:00Z')
    renderAt(id)
    await openList()
    expect(await screen.findByRole('heading', { name: 'Upper A' })).toBeInTheDocument()
    await db.routines.delete(PICKED_EXERCISE_ID)
    expect(await screen.findByRole('heading', { name: 'Workout' })).toBeInTheDocument()
  })

  it('should_renderTheSessionFromTheMirror_when_opened', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')

    // when
    renderAt(id)

    // then
    expect(await screen.findByText('Bench Press')).toBeInTheDocument()
  })

  // Correction 2: `useSessionDetail` returns `null` (settled, not mirrored) as a distinct state
  // from `undefined` (not settled yet) precisely so this screen can tell them apart. Rendering
  // "Loading…" for both would spin forever on a session that genuinely does not exist.
  it('should_showNotFound_when_theSessionIsNotMirroredOnThisDevice', async () => {
    // given: no session with this id was ever created locally
    // when
    renderAt(MISSING_SESSION_ID)

    // then
    expect(await screen.findByText(/not found/i)).toBeInTheDocument()
    expect(screen.queryByText(/^loading/i)).not.toBeInTheDocument()
  })

  // Correction 3: `ExerciseCard`'s `name` prop is required. A session composed from a routine
  // carries `exerciseId` and a null `customName`, so the caller must resolve the catalogue name
  // itself — otherwise every catalogue exercise renders the literal word "Exercise".
  it('should_resolveTheCatalogueName_when_theExerciseHasNoCustomName', async () => {
    // given: one catalogue exercise (mirrored locally) and one free-text exercise
    await db.exercises.put({
      id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Barbell Squat' },
    })
    const withCatalogueExercise: SessionExerciseDraft = {
      id: CATALOGUE_ENTRY_ID, exerciseId: CATALOGUE_EXERCISE_ID, customName: null,
      orderIndex: 1, kind: 'STRENGTH', bodyweight: false, supersetGroup: null, targetSets: null,
      targetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null,
      note: null,
      sets: [{
        id: CATALOGUE_SET_ID, setIndex: 0, setType: 'WORKING', reps: 5, repsLabel: null,
        weightKg: 80, perSide: false, durationSeconds: null, distanceKm: null, rpm: null,
        rir: null, rpe: null, restSeconds: null, completed: false, note: null,
      }],
    }
    const base = draft()
    const id = await createSession(
      db,
      { ...base, exercises: [...base.exercises, withCatalogueExercise] },
      '2026-08-27T09:00:00Z',
    )

    // when
    renderAt(id)

    // then: the resolved catalogue name appears, and the literal fallback never does
    await openList()
    expect(await screen.findByText('Barbell Squat')).toBeInTheDocument()
    expect(screen.queryByText('Exercise')).not.toBeInTheDocument()
  })

  // Important 5 — while the mirrored-name lookup is still in flight, and once it has genuinely
  // found nothing, both rendered the bare word "Exercise". A device that has not yet mirrored a
  // custom exercise showed that forever with no signal anything was missing.
  it('should_showAPendingName_when_theCatalogueLookupHasNotResolvedYet', async () => {
    // given: a catalogue exercise whose name lookup is deliberately held open
    type BulkGetResult = ReturnType<typeof db.exercises.bulkGet>
    let resolveLookup: (rows: Awaited<BulkGetResult>) => void = () => {}
    const bulkGetSpy = vi.spyOn(db.exercises, 'bulkGet').mockReturnValue(
      new Promise<Awaited<BulkGetResult>>((resolve) => {
        resolveLookup = resolve
      }) as BulkGetResult,
    )
    const withCatalogueExercise: SessionExerciseDraft = {
      id: CATALOGUE_ENTRY_ID, exerciseId: CATALOGUE_EXERCISE_ID, customName: null,
      orderIndex: 0, kind: 'STRENGTH', bodyweight: false, supersetGroup: null, targetSets: null,
      targetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null,
      note: null,
      sets: [{
        id: CATALOGUE_SET_ID, setIndex: 0, setType: 'WORKING', reps: 5, repsLabel: null,
        weightKg: 80, perSide: false, durationSeconds: null, distanceKm: null, rpm: null,
        rir: null, rpe: null, restSeconds: null, completed: false, note: null,
      }],
    }
    const id = await createSession(db, draft({ exercises: [withCatalogueExercise] }), '2026-08-27T09:00:00Z')

    // when
    renderAt(id)

    // then: while the lookup is in flight, this is told apart from a genuine miss
    expect(await screen.findByText(/resolving/i)).toBeInTheDocument()
    expect(screen.queryByText('Exercise')).not.toBeInTheDocument()

    // and: once it settles, the resolved name takes over
    resolveLookup([
      { id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
        clientUpdatedAt: null, data: { name: 'Barbell Squat' } },
    ])
    expect(await screen.findByText('Barbell Squat')).toBeInTheDocument()
    bulkGetSpy.mockRestore()
  })

  it('should_startTheRestTimer_when_aSetIsMarkedDone', async () => {
    // given
    const base = draft()
    base.exercises[0]!.sets.push({ ...base.exercises[0]!.sets[0]!, id: CATALOGUE_SET_ID, setIndex: 1 })
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // then: 90 seconds, from the set's own restSeconds
    expect(await screen.findByText('1:30')).toBeInTheDocument()
  })

  it('should_notStartTheRestTimer_when_theSetPrescribesNoRest', async () => {
    // given: a session with no rest anywhere — built as a fresh copy, never a mutation of `draft()`
    const original = draft()
    const noRestExercise: SessionExerciseDraft = {
      ...original.exercises[0]!,
      targetRestSeconds: null,
      sets: [{ ...original.exercises[0]!.sets[0]!, restSeconds: null }],
    }
    localStorage.setItem('reprise.rest.betweenSets', 'off')
    localStorage.setItem('reprise.rest.betweenExercises', 'off')
    noRestExercise.sets.push({ ...noRestExercise.sets[0]!, id: CATALOGUE_SET_ID, setIndex: 1 })
    const bare = draft({ exercises: [noRestExercise] })
    const id = await createSession(db, bare, '2026-08-27T09:00:00Z')
    renderAt(id)

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // then: an absent target is absent. A zero-second rest would invent a prescription.
    expect(screen.queryByRole('button', { name: 'Skip' })).not.toBeInTheDocument()
  })

  it('should_openTheFinishSummaryAndReturnToTheCompletedList_when_doneIsPressed', async () => {
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Complete session' }))
    const summary = await screen.findByRole('dialog', { name: 'Workout' })
    expect(within(summary).getByText('Session complete')).toBeInTheDocument()
    expect(within(summary).getByRole('heading', { name: 'Workout' })).toHaveFocus()
    await userEvent.click(within(summary).getByRole('button', { name: 'Done' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /reopen/i })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'View summary' })).toHaveFocus()
    await userEvent.click(screen.getByRole('button', { name: 'View summary' }))
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Save as routine' }))
    expect(await screen.findByRole('dialog', { name: 'Save as routine' })).toBeInTheDocument()
  })

  it.each([0, 1, 2])('should_pluraliseTheCompactSummary_when_theSessionHas%sWorkingSets', async (count) => {
    const base = draft({ status: 'COMPLETED', completedAt: '2026-08-27T10:00:00Z' })
    const working = base.exercises[0]!.sets[0]!
    base.exercises[0]!.sets = Array.from({ length: count }, (_, index) => ({
      ...working, id: index === 0 ? BENCH_SET_ID : BRAVO_SET_ID, setIndex: index, completed: true,
    }))
    const id = await createSession(db, base, '2026-08-27T09:00:00Z')
    renderAt(id)
    const summary = await screen.findByRole('region', { name: 'Session summary' })
    expect(summary).toHaveTextContent(`· ${count} ${count === 1 ? 'set' : 'sets'} ·`)
  })

  it('should_showHistoricalRecordsInTheSummary_when_openingAnOlderCompletedSession', async () => {
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-27T09:00:00Z',
      deletedAt: null, clientUpdatedAt: null, data: { name: 'Barbell Squat' } })
    const make = (performedOn: string, weightKg: number) => {
      const base = draft({ status: 'COMPLETED', performedOn, startedAt: `${performedOn}T09:00:00Z`, completedAt: `${performedOn}T10:00:00Z` })
      base.exercises[0]!.exerciseId = CATALOGUE_EXERCISE_ID
      base.exercises[0]!.customName = null
      base.exercises[0]!.sets[0] = { ...base.exercises[0]!.sets[0]!, weightKg, reps: 6, completed: true }
      return base
    }
    await createSession(db, make('2026-08-20', 77.5), '2026-08-20T09:00:00Z')
    const id = await createSession(db, make('2026-08-24', 80), '2026-08-24T09:00:00Z')
    await createSession(db, make('2026-08-26', 200), '2026-08-26T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: 'View summary' }))
    const summary = screen.getByRole('dialog')
    expect(within(summary).getByText('Barbell Squat')).toBeInTheDocument()
    expect(within(summary).getByText('96 kg')).toBeInTheDocument()
    expect(within(summary).getByText(/e1RM · was 93 kg/)).toBeInTheDocument()
  })

  it('should_leaveTheDraftAndShowNoSummary_when_completionFails', async () => {
    vi.mocked(writes.completeSession).mockRejectedValueOnce(new Error('Could not complete session'))
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Complete session' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not complete session')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect((await db.workoutSessions.get(id))?.data.status).toBe('DRAFT')
  })

  it('should_queueTheCompletion_when_theSessionIsCompleted', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    await db.outbox.clear()
    renderAt(id)

    // when
    await openList()
    await userEvent.click(await screen.findByRole('button', { name: /complete session/i }))

    // then: an ordinary aggregate UPSERT — the outbox cannot express a call to /complete
    await vi.waitFor(async () => {
      expect((await db.workoutSessions.get(id))?.data.status).toBe('COMPLETED')
      expect((await db.outbox.get(['WORKOUT_SESSION', id]))?.operation).toBe('UPSERT')
    })
  })

  it('should_offerReopen_when_theSessionCompletedInsideTheWindow', async () => {
    // given: a session completed an hour ago
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-27T09:00:00Z' }),
      '2026-08-27T09:00:00Z',
    )

    // when
    renderAt(id)

    // then
    expect(await screen.findByRole('button', { name: /reopen/i })).toBeInTheDocument()
    // and: the completion time reads as a clock time, never the stored ISO instant
    expect(screen.getByText(/^Completed \d{2}:\d{2}$/)).toBeInTheDocument()
  })

  it('should_notOfferReopen_when_theWindowHasPassed', async () => {
    // given: a session completed a week ago
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z' }),
      '2026-08-20T09:00:00Z',
    )

    // when
    renderAt(id)

    // then: BR-03; the server enforces the same window; the client checks it first so the
    // affordance is absent rather than refused.
    expect(await screen.findByText('Bench Press')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /reopen/i })).not.toBeInTheDocument()
  })

  it('should_notOfferEditing_when_theSessionIsCompleted', async () => {
    // given
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-27T09:00:00Z' }),
      '2026-08-27T09:00:00Z',
    )

    // when
    renderAt(id)

    // then
    await screen.findByText('Bench Press')
    expect(screen.queryByRole('spinbutton')).not.toBeInTheDocument()
  })

  // Correction 5: the spec promises "add and reorder exercises". A session in progress must be
  // able to reach both.
  it('should_notOfferAddingOrReordering_when_theSessionIsCompleted', async () => {
    // given
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-27T09:00:00Z' }),
      '2026-08-27T09:00:00Z',
    )

    // when
    renderAt(id)

    // then
    expect(await screen.findByText('Bench Press')).toBeInTheDocument()
    expect(screen.queryByLabelText(/add exercise/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /move exercise/i })).not.toBeInTheDocument()
  })

  it('should_addAnExerciseToTheSession_when_pickedFromThePicker', async () => {
    // given: a catalogue exercise the picker can find, and a session in progress
    await db.exercises.put({
      id: PICKED_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Deadlift' },
    })
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await screen.findByText('Bench Press')

    // when
    await openPicker()
    await userEvent.type(screen.getByLabelText('Search exercises'), 'Deadlift')
    await userEvent.click(await screen.findByRole('button', { name: 'Deadlift' }))

    // then: a dense, contiguous orderIndex and every SessionExerciseDraft field present, saved
    // through the same write path as every other edit
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      expect(saved.exercises).toHaveLength(2)
    })
    const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
    const added = saved.exercises.find((exercise) => exercise.exerciseId === PICKED_EXERCISE_ID)
    expect(added?.orderIndex).toBe(1)
    expect(added?.sets).toEqual([])
    expect(saved.exercises.map((exercise) => exercise.orderIndex).sort()).toEqual([0, 1])
  })

  it('should_showDurationAndNotReps_when_anAddedExerciseDefaultsToHold', async () => {
    // given: a hold's default kind arrives from the mirrored exercise response.
    await db.exercises.put({
      id: PICKED_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Dead Hang', defaultKind: 'HOLD' },
    })
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await screen.findByText('Bench Press')

    // when: the newly added entry receives its first set.
    await openPicker()
    await userEvent.type(screen.getByLabelText('Search exercises'), 'Dead Hang')
    await userEvent.click(await screen.findByRole('button', { name: 'Dead Hang' }))
    const holdCard = (await screen.findByText('Dead Hang')).closest('section')!
    await userEvent.click(within(holdCard).getByRole('button', { name: 'Add set' }))

    // then: SetRow consumes the seeded entry kind, so a hold asks for time and never reps.
    expect(await within(holdCard).findByLabelText('Duration (s)')).toBeInTheDocument()
    expect(within(holdCard).queryByLabelText('Reps')).not.toBeInTheDocument()
  })

  // Task 9 — the customName escape hatch: a session must be able to log an exercise the catalogue
  // does not have, offline, without a catalogue row. BR-01 accepts a customName alone.
  it('should_addAnEntryWithNoExerciseId_when_theUserLogsByName', async () => {
    // given: a session in progress
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    renderAt(id)
    await screen.findByText('Bench Press')

    // when
    await openPicker()
    await userEvent.type(await screen.findByLabelText('Search exercises'), 'Zercher Carry')
    await userEvent.click(
      await screen.findByRole('button', { name: 'Add “Zercher Carry” by name' }),
    )

    // then: the row reads as itself from its customName, with no catalogue lookup
    expect(await screen.findByText('Zercher Carry')).toBeInTheDocument()

    // and: it persists through the same write path with a null exerciseId and the customName —
    // if customName were dropped here the server's CHECK constraint would refuse the row
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      const added = saved.exercises.find((exercise) => exercise.customName === 'Zercher Carry')
      expect(added?.exerciseId).toBeNull()
    })
  })

  it('should_reorderExercises_when_moveDownIsClicked', async () => {
    // given: two exercises, Bench Press first and Squat second
    const squat: SessionExerciseDraft = {
      id: CATALOGUE_ENTRY_ID, exerciseId: null, customName: 'Squat',
      orderIndex: 1, kind: 'STRENGTH', bodyweight: false, supersetGroup: null, targetSets: null,
      targetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null,
      note: null,
      sets: [],
    }
    const base = draft()
    const id = await createSession(
      db,
      { ...base, exercises: [...base.exercises, squat] },
      '2026-08-27T09:00:00Z',
    )
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))

    // when: Bench Press, first in the list, is moved down past Squat
    await userEvent.click(screen.getByRole('button', { name: 'Move Bench Press down' }))

    // then: orderIndex stays dense and contiguous, and Squat now leads
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      const bySquat = saved.exercises.find((exercise) => exercise.customName === 'Squat')
      const byBench = saved.exercises.find((exercise) => exercise.customName === 'Bench Press')
      expect(bySquat?.orderIndex).toBe(0)
      expect(byBench?.orderIndex).toBe(1)
    })
  })

  it('should_keepBothEdits_when_exercisesAreReorderedWhileASetWriteIsInFlight', async () => {
    // given: two exercises, the first with an unweighted set, and a weight write that has not finished
    const squat: SessionExerciseDraft = {
      id: CATALOGUE_ENTRY_ID, exerciseId: null, customName: 'Squat',
      orderIndex: 1, kind: 'STRENGTH', bodyweight: false, supersetGroup: null, targetSets: null,
      targetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null,
      note: null, sets: [],
    }
    const base = draft()
    base.exercises[0]!.sets[0]!.weightKg = null
    const id = await createSession(db, { ...base, exercises: [...base.exercises, squat] }, '2026-08-27T09:00:00Z')
    renderAt(id)
    await userEvent.click(await screen.findByRole('button', { name: /^Weight \(kg\)/ }))
    await userEvent.type(screen.getByRole('textbox', { name: 'Weight (kg)' }), '60')
    let release!: () => void
    const gate = new Promise<void>((resolve) => { release = resolve })
    const real = vi.mocked(writes.updateSession).getMockImplementation()!
    vi.mocked(writes.updateSession).mockImplementationOnce(async (...args) => { await gate; return real(...args) })
    fireEvent.click(screen.getByRole('button', { name: 'Use 60 kg' }))

    // when: Bench Press is moved down before that write lands
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move Bench Press down' }))
    release()

    // then: the new order and the weight are both stored
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      const bench = saved.exercises.find((exercise) => exercise.customName === 'Bench Press')
      expect(saved.exercises.find((exercise) => exercise.customName === 'Squat')?.orderIndex).toBe(0)
      expect(bench?.orderIndex).toBe(1)
      expect(bench?.sets[0]?.weightKg).toBe(60)
    })
  })

  // Minor 2 — the regression guard for the reorder/superset interaction below: proves the rest
  // boundary at the page level, not just in `supersets.test.ts`'s unit tests.
  it('should_startRestOnlyAtTheEndOfASuperset_when_completingEachExercisesSet', async () => {
    // given: a two-exercise superset, both prescribing the same rest
    const first: SessionExerciseDraft = {
      id: ALPHA_ID, exerciseId: null, customName: 'Superset First', orderIndex: 0,
      kind: 'STRENGTH', bodyweight: false, supersetGroup: SUPERSET_GROUP, targetSets: null,
      targetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: 60,
      note: null,
      sets: [{
        id: ALPHA_SET_ID, setIndex: 0, setType: 'WORKING', reps: 10, repsLabel: null,
        weightKg: 20, perSide: false, durationSeconds: null, distanceKm: null, rpm: null,
        rir: null, rpe: null, restSeconds: null, completed: false, note: null,
      }],
    }
    const last: SessionExerciseDraft = {
      id: BRAVO_ID, exerciseId: null, customName: 'Superset Last', orderIndex: 1,
      kind: 'STRENGTH', bodyweight: false, supersetGroup: SUPERSET_GROUP, targetSets: null,
      targetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: 60,
      note: null,
      sets: [{
        id: BRAVO_SET_ID, setIndex: 0, setType: 'WORKING', reps: 10, repsLabel: null,
        weightKg: 20, perSide: false, durationSeconds: null, distanceKm: null, rpm: null,
        rir: null, rpe: null, restSeconds: null, completed: false, note: null,
      }],
    }
    first.sets.push({ ...first.sets[0]!, id: CATALOGUE_SET_ID, setIndex: 1 })
    last.sets.push({ ...last.sets[0]!, id: BENCH_SET_ID, setIndex: 1 })
    const id = await createSession(db, draft({ exercises: [first, last] }), '2026-08-27T09:00:00Z')
    renderAt(id)
    await screen.findByText('Superset First')

    // when: the first exercise's set is completed
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))

    // then: no rest — it is not the end of the superset
    // The bar renders null when it is not running, so its Skip button is the race-free test for
    // "no rest started". Querying the exact string '1:00' was not: a rest that HAD started and
    // ticked once already reads 0:59, and this assertion would have passed through it.
    expect(screen.queryByRole('button', { name: 'Skip' })).not.toBeInTheDocument()

    // Wait for the first save and its Focus advancement, rather than clicking the old disabled footer.
    await screen.findByRole('button', { name: 'Superset Last' })
    // when: the last exercise's set is completed
    await userEvent.click(await screen.findByRole('button', { name: 'Log set 1' }))

    // then: rest starts at the end of the unit
    expect(await screen.findByRole('button', { name: 'Skip' })).toBeInTheDocument()
    // The countdown runs on a real interval, so the exact second cannot be asserted — under load
    // a tick lands between the click and the query. The range still pins which duration seeded
    // it: 60s reads 1:00 or 0:5x, and the 45s case below reads 0:4x.
    expect(screen.getByText(/^(1:00|0:5\d)$/)).toBeInTheDocument()
  })

  it('should_keepSupersetsIntact_when_movingTheFollowingBlockUp', async () => {
    const base = draft()
    const alpha = { ...base.exercises[0]!, id: ALPHA_ID, customName: 'Alpha', supersetGroup: SUPERSET_GROUP }
    const bravo = { ...alpha, id: BRAVO_ID, customName: 'Bravo', orderIndex: 1, sets: [] }
    const charlie = { ...bravo, id: CHARLIE_ID, customName: 'Charlie', orderIndex: 2, supersetGroup: null }
    const id = await createSession(db, draft({ exercises: [alpha, bravo, charlie] }), '2026-08-27T09:00:00Z')
    renderAt(id)
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move Charlie up' }))
    await vi.waitFor(async () => {
      const saved = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
      expect(saved.exercises.map((e) => [e.customName, e.orderIndex, e.supersetGroup])).toEqual([
        ['Charlie', 0, null], ['Alpha', 1, SUPERSET_GROUP], ['Bravo', 2, SUPERSET_GROUP],
      ])
    })
  })

  // Important 3 — a failed save must be announced to assistive tech, not just shown to sighted
  // users. `RoutineEditorPage` already carries `role="alert"` on its own save-error banner.
  it('should_announceASaveFailureToAssistiveTech_when_completingFails', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    vi.mocked(writes.completeSession).mockRejectedValueOnce(new Error('Could not complete session'))
    renderAt(id)

    // when
    await openList()
    await userEvent.click(await screen.findByRole('button', { name: /complete session/i }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not complete session')
  })

  // Minor — the ↑/↓ buttons had no padding while every neighbouring control has p-3 or px-3 py-2;
  // for one-handed use between sets this was the one plausible mis-tap target.
  it('should_giveTheMoveButtonsAComparableHitArea_when_theSessionHasMultipleExercises', async () => {
    // given
    const squat: SessionExerciseDraft = {
      id: CATALOGUE_ENTRY_ID, exerciseId: null, customName: 'Squat',
      orderIndex: 1, kind: 'STRENGTH', bodyweight: false, supersetGroup: null, targetSets: null,
      targetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null,
      note: null,
      sets: [],
    }
    const base = draft()
    const id = await createSession(
      db,
      { ...base, exercises: [...base.exercises, squat] },
      '2026-08-27T09:00:00Z',
    )

    // when
    renderAt(id)

    // then
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    const moveButton = screen.getByRole('button', { name: 'Move Bench Press down' })
    // The intent is a touch target, not a padding class. `p-3` was the way it happened to be
    // expressed before the foundation existed; the floor is now a token.
    expect(moveButton).toHaveClass(TOUCH_MIN_CLASS)
  })

  it('should_notDelete_when_deleteIsTappedOnce', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    await db.outbox.clear()
    renderAt(id)
    await screen.findByText('Bench Press')

    // when
    await openList()
    await userEvent.click(await screen.findByRole('button', { name: /delete session/i }))

    // then
    expect(
      await screen.findByText('Delete this session? Its exercises and sets are deleted too.'),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /confirm delete/i })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /cancel/i })).toBeInTheDocument()
    expect(await db.workoutSessions.get(id)).toBeDefined()
    expect(await db.outbox.get(['WORKOUT_SESSION', id])).toBeUndefined()
  })

  it('should_keepTheSession_when_confirmIsCancelled', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    await db.outbox.clear()
    renderAt(id)
    await screen.findByText('Bench Press')
    await openList()
    await userEvent.click(await screen.findByRole('button', { name: /delete session/i }))
    expect(
      await screen.findByText('Delete this session? Its exercises and sets are deleted too.'),
    ).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: /cancel/i }))

    // then
    expect(
      screen.queryByText('Delete this session? Its exercises and sets are deleted too.'),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /delete session/i })).toBeInTheDocument()
    expect(await db.workoutSessions.get(id)).toBeDefined()
    expect(await db.outbox.get(['WORKOUT_SESSION', id])).toBeUndefined()
  })

  it('should_deleteAndReturnToHistory_when_confirmed', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    await db.outbox.clear()
    renderAt(id)
    await screen.findByText('Bench Press')

    // when
    await openList()
    await userEvent.click(await screen.findByRole('button', { name: /delete session/i }))
    await userEvent.click(await screen.findByRole('button', { name: /confirm delete/i }))

    // then
    expect(await screen.findByText('History')).toBeInTheDocument()
    expect(await db.workoutSessions.get(id)).toBeUndefined()
    const outboxEntry = await db.outbox.get(['WORKOUT_SESSION', id])
    expect(outboxEntry?.operation).toBe('DELETE')
    expect(await db.outbox.count()).toBe(1)
  })

  it('should_offerDelete_when_sessionIsCompleted', async () => {
    // given
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z' }),
      '2026-08-20T09:00:00Z',
    )

    // when
    renderAt(id)

    // then
    expect(await screen.findByText('Bench Press')).toBeInTheDocument()
    expect(await screen.findByRole('button', { name: /delete session/i })).toBeInTheDocument()
  })

  it('should_openSaveAsRoutineSheet_when_saveAsRoutineIsClicked', async () => {
    // given
    const user = userEvent.setup()
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z' }),
      '2026-08-20T09:00:00Z',
    )
    renderAt(id)

    // when
    const saveButton = await screen.findByRole('button', { name: 'Save as routine' })
    await user.click(saveButton)

    // then
    expect(await screen.findByRole('dialog', { name: 'Save as routine' })).toBeInTheDocument()
  })

  it('should_closeSaveAsRoutineSheet_when_theSessionIsReopenedWhileItIsOpen', async () => {
    // given: the sheet is open on a completed session
    const user = userEvent.setup()
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z' }),
      '2026-08-20T09:00:00Z',
    )
    renderAt(id)
    await user.click(await screen.findByRole('button', { name: 'Save as routine' }))
    await screen.findByRole('dialog', { name: 'Save as routine' })

    // when: a pull brings the session back as a draft
    const row = (await db.workoutSessions.get(id))!
    await act(async () => {
      await db.workoutSessions.update(id, { version: row.version + 1, data: { ...row.data, status: 'DRAFT' } })
    })

    // then: the sheet is gone rather than offering a Save that cannot write
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Save as routine' })).not.toBeInTheDocument())
  })

  describe('Update <routine>', () => {
    const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000b1'
    const routineRow = (overrides: Record<string, unknown> = {}, version = 4) => ({
      id: ROUTINE_ID, version, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { id: ROUTINE_ID, name: 'Push A', exercises: [
        { id: 'r-a', customName: 'Bench Press', orderIndex: 0, targetSets: 2, targetReps: '10' },
      ], ...overrides },
    })
    const completed = (routineId: string | null) => draft({ status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z', routineId })

    beforeEach(async () => { await db.routines.clear() })

    it('should_offerUpdate_when_theCompletedSessionsRoutineIsOnThePhone', async () => {
      // given: an archived routine still counts
      await db.routines.put(routineRow({ archived: true }))
      const id = await createSession(db, completed(ROUTINE_ID), '2026-08-20T09:00:00Z')

      // when
      renderAt(id)
      await userEvent.click(await screen.findByRole('button', { name: 'Update Push A' }))

      // then
      expect(await screen.findByRole('dialog', { name: 'Update Push A' })).toBeInTheDocument()
    })

    it('should_notOfferUpdate_when_theSessionHasNoRoutine', async () => {
      // given
      const id = await createSession(db, completed(null), '2026-08-20T09:00:00Z')

      // when
      renderAt(id)

      // then
      expect(await screen.findByRole('button', { name: 'Save as routine' })).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: /^Update / })).not.toBeInTheDocument()
    })

    it('should_notOfferUpdate_when_theRoutineIsNotOnThePhone', async () => {
      // given: the routine was deleted
      const id = await createSession(db, completed(ROUTINE_ID), '2026-08-20T09:00:00Z')

      // when
      renderAt(id)

      // then
      expect(await screen.findByRole('button', { name: 'Save as routine' })).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: /^Update / })).not.toBeInTheDocument()
    })

    it('should_notOfferUpdate_when_theSessionIsADraft', async () => {
      // given
      await db.routines.put(routineRow())
      const id = await createSession(db, draft({ routineId: ROUTINE_ID }), '2026-08-27T09:00:00Z')

      // when
      renderAt(id)
      await openList()

      // then
      expect(screen.queryByRole('button', { name: 'Update Push A' })).not.toBeInTheDocument()
    })

    it('should_closeTheSheet_when_aPullDeletesTheRoutine', async () => {
      // given
      await db.routines.put(routineRow())
      const id = await createSession(db, completed(ROUTINE_ID), '2026-08-20T09:00:00Z')
      renderAt(id)
      await userEvent.click(await screen.findByRole('button', { name: 'Update Push A' }))
      await screen.findByRole('dialog', { name: 'Update Push A' })

      // when
      await act(async () => { await db.routines.delete(ROUTINE_ID) })

      // then: no Update that could only fail
      await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Update Push A' })).not.toBeInTheDocument())
    })

    it('should_notReopenTheSheet_when_theSessionIsReopenedAndCompletedAgain', async () => {
      // given: the sheet is open
      await db.routines.put(routineRow())
      const id = await createSession(db, completed(ROUTINE_ID), '2026-08-20T09:00:00Z')
      renderAt(id)
      await userEvent.click(await screen.findByRole('button', { name: 'Update Push A' }))
      await screen.findByRole('dialog', { name: 'Update Push A' })

      // when: a pull reopens the session, then another completes it again
      const row = (await db.workoutSessions.get(id))!
      await act(async () => {
        await db.workoutSessions.update(id, { version: row.version + 1, data: { ...row.data, status: 'DRAFT' } })
      })
      await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Update Push A' })).not.toBeInTheDocument())
      await act(async () => {
        await db.workoutSessions.update(id, { version: row.version + 2, data: { ...row.data, status: 'COMPLETED' } })
      })

      // then: the old snapshot does not come back on its own
      expect(await screen.findByRole('button', { name: 'Update Push A' })).toBeInTheDocument()
      expect(screen.queryByRole('dialog', { name: 'Update Push A' })).not.toBeInTheDocument()
    })

    it('should_keepTheOpenedRoutine_when_aPullLandsWhileTheSheetIsOpen', async () => {
      // given: the sheet is open on version 4, which asks for two sets; the session logged one
      await db.routines.put(routineRow())
      const id = await createSession(db, completed(ROUTINE_ID), '2026-08-20T09:00:00Z')
      renderAt(id)
      await userEvent.click(await screen.findByRole('button', { name: 'Update Push A' }))
      const dialog = await screen.findByRole('dialog', { name: 'Update Push A' })
      expect(within(dialog).getByText('sets 2 → 1')).toBeInTheDocument()

      // when: a pull brings version 5 under a new name
      await act(async () => { await db.routines.put(routineRow({ name: 'Push B' }, 5)) })
      await userEvent.click(within(dialog).getByRole('button', { name: 'Update routine' }))

      // then: the write asserts version 4 and keeps the name the user was shown
      await waitFor(async () => expect(await db.outbox.where('entityType').equals('ROUTINE').count()).toBe(1))
      const [queued] = await db.outbox.where('entityType').equals('ROUTINE').toArray()
      expect(queued?.baseVersion).toBe(4)
      expect((queued?.payload as { name: string }).name).toBe('Push A')
    })
  })

  it('should_showAnInlineErrorAndStayOnThePage_when_deleteThrows', async () => {
    // given
    const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
    vi.mocked(writes.deleteSession).mockRejectedValueOnce(new Error('Could not delete session'))
    renderAt(id)
    await screen.findByText('Bench Press')

    // when
    await openList()
    await userEvent.click(await screen.findByRole('button', { name: /delete session/i }))
    await userEvent.click(await screen.findByRole('button', { name: /confirm delete/i }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not delete session')
    expect(screen.queryByText('History')).not.toBeInTheDocument()
    expect(screen.getByText('Bench Press')).toBeInTheDocument()
    expect(await db.workoutSessions.get(id)).toBeDefined()
  })
})

/**
 * A session that arrived through the change feed rather than being written here.
 *
 * `db/sync.ts`'s `toRow` stores the server payload verbatim, and the API omits null fields
 * (`default-property-inclusion: non_null`), so every nullable the server left empty is *absent*
 * from this fixture rather than present-and-null. That single difference used to break four
 * things at once; each assertion below covers one of them.
 */
describe('SessionPage, on a session pulled from the server', () => {
  const PULLED_ID = '018f0000-0000-7000-8000-000000000b01'
  const PULLED_ENTRY_ID = '018f0000-0000-7000-8000-000000000b02'
  const PULLED_SET_ID = '018f0000-0000-7000-8000-000000000b03'

  const seedPulled = async () =>
    db.workoutSessions.put({
      id: PULLED_ID,
      version: 4,
      updatedAt: '2026-08-27T08:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: {
        id: PULLED_ID,
        version: 4,
        updatedAt: '2026-08-27T08:00:00Z',
        performedOn: '2026-08-27',
        status: 'DRAFT',
        exercises: [
          {
            id: PULLED_ENTRY_ID,
            customName: 'Pull-up',
            orderIndex: 0,
            kind: 'STRENGTH',
            bodyweight: true,
            sets: [
              { id: PULLED_SET_ID, setIndex: 0, setType: 'WORKING', perSide: false, completed: false },
            ],
          },
        ],
      },
    })

  // Note this one does NOT fail if the `undefined` handling regresses — the name renders either
  // way. It guards the opposite direction: that the parse introduced with that fix stays permissive
  // enough to accept a real server payload, instead of rejecting it into the unreadable-row branch.
  it('should_readTheRow_when_thePayloadIsExactlyWhatTheServerSends', async () => {
    // given
    await seedPulled()

    // when
    renderAt(PULLED_ID)

    // then: the session renders, and specifically not the "could not be read" state
    expect(await screen.findByText('Pull-up')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('should_offerBothEffortInputs_when_theSetCarriesNeitherRirNorRpe', async () => {
    // given: a set whose `rir` and `rpe` are both absent, meaning it was rated in neither scale
    await seedPulled()
    localStorage.setItem('reprise.effort', 'true')

    // when
    renderAt(PULLED_ID)
    await screen.findByText('Pull-up')

    // then: both offered. `SetRow` gates each on the *other* being null, so two `undefined`s
    // used to hide both — the set could not be rated at all in either scale.
    expect(screen.getByLabelText('RIR (reps in reserve)')).toBeInTheDocument()
    expect(screen.getByLabelText('RPE')).toBeInTheDocument()
  })

  it('should_showNoPrescription_when_theEntryCarriesNoTargets', async () => {
    // given
    await seedPulled()

    // when
    renderAt(PULLED_ID)
    await screen.findByText('Pull-up')

    // then: absent targets are no prescription, not an empty one. `ExerciseCard` returns null only
    // when both are `null`, so two `undefined`s rendered "— × —" for a session that never said it.
    expect(screen.queryByText('— × —')).not.toBeInTheDocument()
  })

  it('should_completeTheSession_when_thePulledDraftIsSaved', async () => {
    // given
    await seedPulled()
    renderAt(PULLED_ID)
    await screen.findByText('Pull-up')

    // when
    await openList()
    await userEvent.click(screen.getByRole('button', { name: 'Complete session' }))

    // then: it reached the outbox. Before this fix `parseSessionDraft` threw on the `undefined`s
    // first, so a session synced from another device could not be completed at all.
    await vi.waitFor(async () =>
      expect(await db.outbox.get(['WORKOUT_SESSION', PULLED_ID])).toBeDefined(),
    )
  })
})

it('should_storeKgAndShowNoKgIncludingRestNext_when_loggingInPounds', async () => {
  setWeightUnit('lb')
  const base = draft()
  base.exercises[0]!.sets.push({ ...base.exercises[0]!.sets[0]!, id: BRAVO_SET_ID, setIndex: 1, weightKg: 80 })
  const id = await createSession(db, base, '2026-08-27T09:00:00Z')
  renderAt(id)
  await userEvent.click(await screen.findByRole('button', { name: /^Weight \(lb\)/ }))
  const input = screen.getByRole('textbox', { name: 'Weight (lb)' })
  await userEvent.clear(input)
  await userEvent.type(input, '135')
  await userEvent.click(screen.getByRole('button', { name: 'Use 135 lb' }))
  await vi.waitFor(async () => {
    const saved = (await db.workoutSessions.get(id))!.data.exercises as SessionExerciseDraft[]
    expect(saved[0]!.sets[0]!.weightKg).toBe(61.23)
  })
  const queued = (await db.outbox.toArray()).filter((mutation) => mutation.entityId === id)
  expect((queued.at(-1)!.payload as SessionDraft).exercises[0]!.sets[0]!.weightKg).toBe(61.23)
  expect(document.body.innerHTML).not.toMatch(/\bkg\b/)
  await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
  await userEvent.click(await screen.findByRole('button', { name: /1:30/ }))
  expect(screen.getByText(/Next: Bench Press · set 2 · 176.4 lb/)).toBeInTheDocument()
  expect(document.body.innerHTML).not.toMatch(/\bkg\b/)
  await userEvent.click(screen.getByRole('button', { name: 'Hide' }))
  await openList()
  expect(document.body.innerHTML).not.toMatch(/\bkg\b/)
})

describe('records while logging', () => {
  async function recordSession(priorWeight: number | null = 97.5, completed = false,
    options: { reps?: number | null; next?: boolean } = {}) {
    await db.exercises.put({ id: CATALOGUE_EXERCISE_ID, version: 1, updatedAt: '2026-08-01T00:00:00Z', deletedAt: null,
      clientUpdatedAt: null, data: { name: 'Barbell squat' } })
    const reps = options.reps === undefined ? 5 : options.reps
    const prior = draft({ performedOn: '2026-08-26', status: 'COMPLETED', completedAt: '2026-08-26T10:00:00Z' })
    prior.exercises[0]!.exerciseId = CATALOGUE_EXERCISE_ID
    prior.exercises[0]!.customName = null
    prior.exercises[0]!.sets[0] = { ...prior.exercises[0]!.sets[0]!, completed: true, weightKg: priorWeight, reps }
    await createSession(db, prior, '2026-08-26T09:00:00Z')
    const current = draft()
    current.exercises[0]!.exerciseId = CATALOGUE_EXERCISE_ID
    current.exercises[0]!.customName = null
    current.exercises[0]!.sets[0] = { ...current.exercises[0]!.sets[0]!, weightKg: 100, reps, completed }
    if (options.next) current.exercises.push({ ...draft().exercises[0]!, id: ALPHA_ID, orderIndex: 1,
      sets: [{ ...draft().exercises[0]!.sets[0]!, id: ALPHA_SET_ID }] })
    const id = await createSession(db, current, '2026-08-27T09:00:00Z')
    renderAt(id)
    // Wait for the shared offline history subscription as well as the current session.
    await screen.findByText(/Last time/)
    return id
  }

  it.each(['kg', 'lb'] as const)('should_flagAndPolitelyAnnounceARecord_when_loggingIn%s', async (unit) => {
    setWeightUnit(unit)
    await recordSession()
    expect(screen.queryByText('Record')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
    const badge = (await screen.findByText('Record')).parentElement!
    expect(badge).toHaveTextContent(unit === 'kg' ? 'Recorde1RM 117 kg · new best' : 'Recorde1RM 257 lb · new best')
    expect(badge).toHaveClass('bg-ink', 'text-ground', 'font-condensed')
    expect(badge.className).not.toMatch(/accent/)
    expect(screen.getByText('Record').tagName).toBe('B')
    expect(screen.getByRole('img', { name: 'Logged, record' })).toBeInTheDocument()
    const announcement = screen.getByRole('status', { name: 'New record' })
    expect(announcement).toHaveAttribute('aria-live', 'polite')
    const visible = within(announcement).getByText(/New best on/).closest('[aria-hidden="true"]')!
    expect(visible).toHaveTextContent(unit === 'kg'
      ? 'New best on Barbell squat: e1RM 117 kg, up from 114 kg.'
      : 'New best on Barbell squat: e1RM 257 lb, up from 251 lb.')
    expect(within(visible as HTMLElement).getByText('New best on Barbell squat:').tagName).toBe('B')
    expect(within(announcement).getByText(unit === 'kg'
      ? 'New record. Barbell squat, estimated one-rep max 117 kilograms, up from 114.'
      : 'New record. Barbell squat, estimated one-rep max 257 pounds, up from 251.')).toHaveClass('sr-only')
    expect(announcement.closest('footer')).not.toBeNull()
    expect(announcement).toHaveClass('absolute', 'bottom-full', 'mb-3', 'bg-raise', 'border-line-strong')
    expect(screen.getByText('Every set is logged. Complete the session when ready.')).toBeInTheDocument()
  })

  it('should_showTheMetricBadgeInFocus_when_anotherSetRemains', async () => {
    const id = await recordSession()
    const row = await db.workoutSessions.get(id)
    const current = row!.data as unknown as SessionDraft
    current.exercises[0]!.sets.push({ ...current.exercises[0]!.sets[0]!, id: ALPHA_SET_ID, setIndex: 1 })
    await act(async () => { await writes.updateSession(db, id, current, '2026-08-27T10:00:00Z', row!.version) })
    // The page learns of the second set through its live query, some time after the write resolves.
    // Logging before it has would log the only set the page knows of, and end in the list view.
    await screen.findByRole('group', { name: 'Set 2' })
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
    const badge = (await screen.findByText('Record')).parentElement!
    expect(badge).toHaveTextContent('Recorde1RM 117 kg · new best')
    expect(badge).toHaveClass('bg-ink', 'text-ground')
    expect(screen.getByRole('button', { name: '1 of 1' })).toBeInTheDocument()
    expect(screen.getByRole('img', { name: 'Logged, record' })).toBeInTheDocument()
  })

  it('should_keepTheLoggedExerciseInTheToast_when_focusMovesToTheNextExercise', async () => {
    await recordSession(97.5, false, { next: true })
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
    expect(await screen.findByRole('button', { name: 'Bench Press' })).toBeInTheDocument()
    const announcement = screen.getByRole('status', { name: 'New record' })
    expect(announcement).toHaveTextContent('New best on Barbell squat: e1RM 117 kg, up from 114 kg.')
    expect(screen.getAllByRole('status', { name: 'New record' })).toHaveLength(1)
  })

  it.each(['kg', 'lb'] as const)('should_announceTopWeightWithItsPreviousBest_when_noEstimateExistsIn%s', async (unit) => {
    setWeightUnit(unit)
    await recordSession(97.5, false, { reps: null })
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
    const announcement = await screen.findByRole('status', { name: 'New record' })
    expect((await screen.findByText('Record')).parentElement).toHaveTextContent(unit === 'kg'
      ? 'RecordTop weight 100 kg · new best' : 'RecordTop weight 220.5 lb · new best')
    expect(announcement).toHaveTextContent(unit === 'kg'
      ? 'New best on Barbell squat: Top weight 100 kg, up from 97.5 kg.'
      : 'New best on Barbell squat: Top weight 220.5 lb, up from 215 lb.')
    expect(within(announcement).getByText(unit === 'kg'
      ? 'New record. Barbell squat, top weight 100 kilograms, up from 97.5.'
      : 'New record. Barbell squat, top weight 220.5 pounds, up from 215.')).toHaveClass('sr-only')
  })

  it('should_removeOnlyTheAnnouncement_when_fiveSecondsHavePassed', async () => {
    await recordSession()
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
    await screen.findByRole('status', { name: 'New record' })
    await waitFor(() => expect(screen.queryByRole('status', { name: 'New record' })).not.toBeInTheDocument(), { timeout: 6500 })
    expect(screen.getByText('Record')).toBeInTheDocument()
  }, 10000)

  it('should_showHistoricBadgeWithoutAnnouncement_when_openingAnAlreadyLoggedSet', async () => {
    await recordSession(97.5, true)
    const badge = (await screen.findByText('Record')).parentElement!
    expect(badge).toHaveTextContent('Recorde1RM 117 kg · new best')
    expect(badge).toHaveClass('bg-ink', 'text-ground')
    expect(screen.getByRole('img', { name: 'Logged, record' })).toBeInTheDocument()
    expect(screen.queryByRole('status', { name: 'New record' })).not.toBeInTheDocument()
  })

  it('should_showNoRecord_when_historyHasNoWeightBaseline', async () => {
    await recordSession(null)
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
    await screen.findByText('Every set is logged. Complete the session when ready.')
    expect(screen.queryByText('Record')).not.toBeInTheDocument()
    expect(screen.queryByRole('status', { name: 'New record' })).not.toBeInTheDocument()
  })

  it('should_showNoRecord_when_theWriteFails', async () => {
    await recordSession()
    vi.mocked(writes.updateSession).mockRejectedValueOnce(new Error('Could not save'))
    await userEvent.click(screen.getByRole('button', { name: 'Log set 1' }))
    await screen.findByRole('alert')
    expect(screen.queryByText('Record')).not.toBeInTheDocument()
    expect(screen.queryByRole('status', { name: 'New record' })).not.toBeInTheDocument()
  })
})


it('should_keepTheLaterDraftAndContinueTheQueue_when_anEarlierWriteIsRefused', async () => {
  // given: the first write will fail; the corrected draft waits behind it
  const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
  const actual = await vi.importActual<typeof writes>('../features/session/writes')
  let refuse!: (error: Error) => void
  let finish!: () => void
  vi.mocked(writes.updateSession)
    .mockImplementationOnce(() => new Promise((_resolve, reject) => { refuse = reject }))
    .mockImplementationOnce(async (...args) => {
      await new Promise<void>(resolve => { finish = resolve })
      await actual.updateSession(...args)
    })
  renderAt(id)
  await openList()
  const note = await screen.findByRole('textbox', { name: 'Session note' })
  fireEvent.change(note, { target: { value: 'First' } })
  await waitFor(() => expect(refuse).toBeTypeOf('function'))
  fireEvent.change(note, { target: { value: 'Corrected' } })

  // when: the first fails, then another field changes while the corrected write is pending
  await act(() => Promise.resolve(refuse(new Error('Refused draft'))))
  await screen.findByRole('alert')
  await waitFor(() => expect(finish).toBeTypeOf('function'))
  fireEvent.change(screen.getByLabelText('Date'), { target: { value: '2026-08-28' } })
  await act(() => Promise.resolve(finish()))

  // then: the real mirror and outbox retain the corrected note alongside the new date
  await waitFor(async () => {
    expect((await db.workoutSessions.get(id))?.data).toMatchObject({ note: 'Corrected', performedOn: '2026-08-28' })
  })
  const queued = (await db.outbox.toArray()).filter(mutation => mutation.entityId === id)
  expect(queued.at(-1)?.payload).toMatchObject({ note: 'Corrected', performedOn: '2026-08-28' })
})


it('should_returnFocusToTheExerciseName_when_addingANoteRemovesItsTrigger', async () => {
  const id = await createSession(db, draft(), '2026-08-27T09:00:00Z')
  renderAt(id)
  await userEvent.click(await screen.findByRole('button', { name: 'Add a note' }))
  const dialog = screen.getByRole('dialog', { name: 'Bench Press' })
  await userEvent.type(within(dialog).getByLabelText('Note for this exercise'), 'Brace')
  await waitFor(async () => expect((await db.workoutSessions.get(id))?.data.exercises).toMatchObject([{ note: 'Brace' }]))
  await userEvent.click(within(dialog).getByRole('button', { name: 'Close' }))
  expect(screen.getByRole('button', { name: 'Bench Press' })).toHaveFocus()
})
