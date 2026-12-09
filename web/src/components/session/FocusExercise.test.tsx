import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi, type Mock } from 'vitest'
import type { ReactElement } from 'react'
import { MemoryRouter } from 'react-router'
import { db } from '../../db/schema'
import { setWeightUnit } from '../../theme/preferences'
import type { ExercisePatch, SessionExerciseDraft } from '../../features/session/types'
import type { Reminder } from '../../features/symptom/reminder'
import { usePrescriptionReason } from '../../features/progression/usePrescriptionReason'
import FocusExercise from './FocusExercise'

vi.mock('../../features/progression/usePrescriptionReason', () => ({
  usePrescriptionReason: vi.fn(() => ({ status: 'UNAVAILABLE' })),
}))

const exercise = (overrides: Partial<SessionExerciseDraft> = {}): SessionExerciseDraft => ({
  id: 'e1', exerciseId: null, customName: 'Bench Press', orderIndex: 0, kind: 'STRENGTH',
  bodyweight: false, supersetGroup: null, targetSets: null, targetReps: null, targetSetReps: null, targetWeightKg: null,
  targetDurationSeconds: null, targetRestSeconds: null, note: null,
  sets: [
    { id: 's1', setIndex: 0, setType: 'WORKING', reps: 8, repsLabel: null, weightKg: 60,
      perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null,
      restSeconds: 90, completed: false, note: null },
  ],
  ...overrides,
})

const NOW = '2026-09-09T10:00:00Z'

/** A mirrored workout session row with one strength set logged against `customName` at `gym`. */
const sessionRow = (id: string, weightKg: number, perSide?: boolean) => ({
  id,
  version: 0,
  updatedAt: NOW,
  deletedAt: null,
  clientUpdatedAt: NOW,
  data: {
    placeId: 'gym',
    exercises: [{ customName: 'Bench Press', bodyweight: false, sets: [{ weightKg, perSide, setType: 'WORKING' }] }],
  },
})

// The default fixture exercise has a `customName` and no `exerciseId` — there is nothing to
// resolve, so `null` is the correct, conscious choice here, not a placeholder.
const props = {
  readOnly: false, sessionId: 'sess-1', placeId: 'gym', onSetChange: vi.fn(), onExerciseChange: vi.fn(),
  onDetail: vi.fn(), onSwap: vi.fn(), onRecordSymptom: vi.fn(), name: null, reminder: null,
  session: sessionRow('sess-1', 100),
}

/** What the exercise becomes when the page applies the edit `spy` received to `base`. */
function applied(spy: Mock, base: SessionExerciseDraft): SessionExerciseDraft {
  const [exerciseId, patch] = spy.mock.calls[0] as [string, ExercisePatch]
  expect(exerciseId).toBe(base.id)
  return { ...base, ...(typeof patch === 'function' ? patch(base) : patch) }
}

const reminderFixture =(overrides: Partial<Reminder> = {}): Reminder => ({
  entry: {
    id: '018f0000-0000-7000-8000-000000000001',
    occurredOn: '2026-09-24',
    bodyRegion: 'KNEE_LEFT',
    severity: 6,
    version: 1,
    updatedAt: '2026-09-24T10:00:00Z',
    description: undefined,
    relatedSessionId: undefined,
    relatedExerciseId: undefined,
    customExerciseName: 'Bench Press',
    issueId: '018f0000-0000-7000-8000-000000000050',
    deletedAt: undefined,
  },
  issueTitle: 'Knee recovery',
  daysAgo: 3,
  otherCount: 2,
  ...overrides,
})

const fourSets = (): SessionExerciseDraft =>
  exercise({
    sets: [0, 1, 2, 3].map((setIndex) => ({
      id: `s${setIndex}`, setIndex, setType: 'WORKING', reps: 8, repsLabel: null, weightKg: 20,
      perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null,
      restSeconds: 90, completed: false, note: null,
    })),
  })

/** A mirrored session row with a set that names neither `exerciseId` nor `customName`. */
const unnamedSessionRow = (id: string, weightKg: number) => ({
  id,
  version: 0,
  updatedAt: NOW,
  deletedAt: null,
  clientUpdatedAt: NOW,
  data: {
    placeId: 'gym',
    exercises: [{ customName: null, bodyweight: false, sets: [{ weightKg, setType: 'WORKING' }] }],
  },
})

// Every set now renders `WeightEntry` (T11), which reads the mirror via `useRack` and renders a
// router `Link` — neither exercised by a test here, but both need a host to render at all.
const renderWithRouter = (ui: ReactElement) => render(<MemoryRouter>{ui}</MemoryRouter>)

beforeEach(async () => {
  await db.open()
  await db.workoutSessions.clear()
  await db.places.clear()
})

describe('FocusExercise', () => {
  it('should_showTheExerciseNoteAsACueUnderTheName_when_theExerciseHasOne', () => {
    // Given
    const noted = exercise({ note: 'Brace, knees out' })

    // When
    renderWithRouter(<FocusExercise {...props} exercise={noted} />)

    // Then
    const cue = screen.getByText('Brace, knees out')
    const name = screen.getByRole('button', { name: 'Bench Press' })
    expect(name.compareDocumentPosition(cue) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.getByText('Cue')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Edit' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add a note' })).not.toBeInTheDocument()
  })

  it('should_offerToAddANote_when_theExerciseHasNone', async () => {
    // Given
    const onDetail = vi.fn()
    renderWithRouter(<FocusExercise {...props} onDetail={onDetail} exercise={exercise({ note: null })} />)
    expect(screen.queryByText('Cue')).not.toBeInTheDocument()

    // When
    await userEvent.click(screen.getByRole('button', { name: 'Add a note' }))

    // Then: the note is edited where the exercise is, in its detail sheet
    expect(onDetail).toHaveBeenCalledExactlyOnceWith(screen.getByRole('button', { name: 'Bench Press' }))
  })

  it('should_showTheCueWithoutEditingControls_when_theSessionIsCompleted', () => {
    // Given / When
    renderWithRouter(<FocusExercise {...props} readOnly exercise={exercise({ note: 'Brace, knees out' })} />)

    // Then
    expect(screen.getByText('Brace, knees out')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add a note' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
  })

  it('should_showRestAfterPairAndKeepLoadOutOfEyebrow_when_supersetPrescribed', () => {
    renderWithRouter(<FocusExercise {...props} exercise={exercise({ targetSets: 4, targetReps: 8, targetWeightKg: 60, targetRestSeconds: 150, supersetGroup: 'pair' })} />)
    expect(screen.getByText('4 × 8 · rest 2:30 after the pair')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Bench Press' }).querySelector('svg')).not.toBeNull()
    expect(screen.getByRole('button', { name: 'Swap' }).querySelector('svg')).not.toBeNull()
  })

  it('should_showTargetTime_when_theExerciseIsAHold', () => {
    // Given
    const timed = exercise({ kind: 'HOLD', targetSets: 3, targetDurationSeconds: 90 })

    // When
    renderWithRouter(<FocusExercise {...props} exercise={timed} />)

    // Then
    expect(screen.getByText('3 × 1:30 · rest 1:30')).toBeInTheDocument()
  })

  it('should_showRepsAndTime_when_aTimedEntryPrescribesBoth', () => {
    // Given
    const timed = exercise({ kind: 'HOLD', targetSets: 3, targetReps: 8, targetDurationSeconds: 90 })

    // When
    renderWithRouter(<FocusExercise {...props} exercise={timed} />)

    // Then
    expect(screen.getByText('3 × 8 · 1:30 · rest 1:30')).toBeInTheDocument()
  })

  it('should_keepTheRepsPrescription_when_theExerciseIsStrength', () => {
    // Given
    const strength = exercise({ targetSets: 3, targetReps: 8 })

    // When
    renderWithRouter(<FocusExercise {...props} exercise={strength} />)

    // Then
    expect(screen.getByText('3 × 8 · rest 1:30')).toBeInTheDocument()
  })

  it('should_showThePrescription_when_theSessionCarriesOne', () => {
    // given
    const withTarget = exercise({ targetSets: 3, targetReps: 10 })

    // when
    renderWithRouter(<FocusExercise {...props} exercise={withTarget} />)

    // then
    expect(screen.getByText(/3 × 10/)).toBeInTheDocument()
  })

  it('should_showAnEmDashForTheMissingHalf_when_onlyOneSideOfThePrescriptionIsSet', () => {
    // given: sets was prescribed but reps was not — a real, honest half-prescription
    const halfTarget = exercise({ targetSets: 3, targetReps: null })

    // when
    renderWithRouter(<FocusExercise {...props} exercise={halfTarget} />)

    // then: the known half renders as a number, the unknown half as an em-dash — never an
    // invented number and never a suppressed line
    expect(screen.getByText('3 × — · rest 1:30')).toBeInTheDocument()
  })

  it('should_showNoPrescription_when_theSessionCarriesNone', () => {
    // given
    const withoutTarget = exercise()

    // when
    renderWithRouter(<FocusExercise {...props} exercise={withoutTarget} />)

    // then: a null target means the session was logged freehand. Rendering "0 × 0" would state a
    // prescription that never existed, and reads as a miss.
    expect(screen.queryByText(/×/)).not.toBeInTheDocument()
  })

  it('should_renderTheFrozenPerSetPlanLine_when_exerciseHasTargetSetReps', () => {
    // given
    const perSet = exercise({ targetSetReps: ['12', '10', '8'], targetRestSeconds: 150 })

    // when
    renderWithRouter(<FocusExercise {...props} exercise={perSet} />)

    // then
    expect(screen.getByText('12 / 10 / 8 · rest 2:30')).toBeInTheDocument()
  })

  it('should_renderEnDashForRangeElementsInPerSetPlan_when_targetSetRepsHasRange', () => {
    // given
    const perSet = exercise({ targetSetReps: ['8-10', '6-8'], targetRestSeconds: 150 })

    // when
    renderWithRouter(<FocusExercise {...props} exercise={perSet} />)

    // then
    expect(screen.getByText('8–10 / 6–8 · rest 2:30')).toBeInTheDocument()
  })

  it('should_addASetAfterTheLast_when_theUserAddsOne', async () => {
    // given
    const onExerciseChange = vi.fn()
    const base = exercise()
    renderWithRouter(<FocusExercise {...props} onExerciseChange={onExerciseChange} exercise={base} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /add set/i }))

    // then: dense setIndex, carrying the previous set's values forward — the next set of a working
    // exercise is almost always the same load
    expect(onExerciseChange).toHaveBeenCalledTimes(1)
    const updated = applied(onExerciseChange, base)
    expect(updated.sets).toHaveLength(2)
    const added = updated.sets[1]
    expect(added).toBeDefined()
    expect(added?.setIndex).toBe(1)
    expect(added?.weightKg).toBe(60)
    expect(added?.completed).toBe(false)
  })

  it('should_resetEffortAndCompletion_when_carryingTheLastSetForward', async () => {
    // given: the previous set was completed and carried a rated effort
    const onExerciseChange = vi.fn()
    const withEffort = exercise({
      sets: [
        { id: 's1', setIndex: 0, setType: 'WORKING', reps: 8, repsLabel: null, weightKg: 60,
          perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: 2, rpe: null,
          restSeconds: 90, completed: true, note: null },
      ],
    })
    renderWithRouter(<FocusExercise {...props} onExerciseChange={onExerciseChange} exercise={withEffort} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /add set/i }))

    // then: effort is a judgement about the set that was performed — it never carries forward
    const updated = applied(onExerciseChange, withEffort)
    const added = updated.sets[1]
    expect(added?.rir).toBeNull()
    expect(added?.rpe).toBeNull()
    expect(added?.completed).toBe(false)
  })

  it('should_addAWorkingSetWithoutNote_when_theLastSetIsAWarmUpWithANote', async () => {
    // given
    const onExerciseChange = vi.fn()
    const base = exercise()
    base.sets[0] = { ...base.sets[0]!, setType: 'WARMUP', note: 'empty bar' }
    renderWithRouter(<FocusExercise {...props} onExerciseChange={onExerciseChange} exercise={base} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /add set/i }))

    // then: a tag and a note describe the set that was performed, so neither carries forward
    const added = applied(onExerciseChange, base).sets[1]
    expect(added?.setType).toBe('WORKING')
    expect(added?.note).toBeNull()
    expect(added?.weightKg).toBe(60)
  })

  it('should_mintAUuidv7_when_addingASet', async () => {
    // given
    const onExerciseChange = vi.fn()
    const base = exercise()
    renderWithRouter(<FocusExercise {...props} onExerciseChange={onExerciseChange} exercise={base} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /add set/i }))

    // then: client-generated keys are UUIDv7 everywhere — a v4 id here would be the only
    // non-time-ordered key the client mints
    const updated = applied(onExerciseChange, base)
    const added = updated.sets[1]
    expect(added?.id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
  })

  it('should_addAFirstSet_when_theExerciseHasNoneYet', async () => {
    // given: an exercise composed with no sets at all — the addSet fallback path, not the
    // carry-forward path
    const onExerciseChange = vi.fn()
    const empty = exercise({ sets: [] })
    renderWithRouter(<FocusExercise {...props} onExerciseChange={onExerciseChange} exercise={empty} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /add set/i }))

    // then
    const updated = applied(onExerciseChange, empty)
    expect(updated.sets).toHaveLength(1)
    const added = updated.sets[0]
    expect(added).toBeDefined()
    expect(added?.setIndex).toBe(0)
    expect(added?.weightKg).toBeNull()
    expect(added?.completed).toBe(false)
  })

  it('should_notOfferAddingASet_when_theSessionIsCompleted', () => {
    // given
    const readOnlyExercise = exercise()

    // when
    renderWithRouter(<FocusExercise {...props} readOnly exercise={readOnlyExercise} />)

    // then
    expect(screen.queryByRole('button', { name: /add set/i })).not.toBeInTheDocument()
  })

  // Important 5 — a pending lookup and a genuine miss must not render the same thing.
  it('should_showAPendingLabel_when_theNameHasNotResolvedYet', () => {
    // given: a catalogue exercise whose name lookup the caller has not settled yet
    const pending = exercise({ exerciseId: 'c1', customName: null })

    // when
    renderWithRouter(<FocusExercise {...props} name={undefined} exercise={pending} />)

    // then
    expect(screen.getByText(/resolving/i)).toBeInTheDocument()
    expect(screen.queryByText('Exercise')).not.toBeInTheDocument()
  })

  it('should_fallBackToTheGenericLabel_when_theLookupSettledAndFoundNothing', () => {
    // given: the caller's lookup settled and this device genuinely has no name for this id
    const missing = exercise({ exerciseId: 'c1', customName: null })

    // when
    renderWithRouter(<FocusExercise {...props} name={null} exercise={missing} />)

    // then
    expect(screen.getByText('Exercise')).toBeInTheDocument()
  })

  // Final review round, item 1 — the "Inferred, not entered" card and the "Describe this rack
  // instead" link describe the exercise's place, not any one set: before this fix, `SetRow` ran
  // `WeightEntry` (and therefore both of these) once per set, so a 4-set exercise rendered 4 copies
  // of each.
  it('should_renderTheInferredCardAndRackLinkOnce_when_theExerciseHasMultipleSets', async () => {
    // given: three sessions at 20 kg clear the evidence floor, and the exercise has 4 sets
    await db.workoutSessions.bulkPut([sessionRow('s1', 20), sessionRow('s2', 20), sessionRow('s3', 20)])

    // when
    renderWithRouter(<FocusExercise {...props} exercise={fourSets()} />)

    // then: exactly one card and one link for the whole exercise, not one per set
    expect(await screen.findAllByText(/Learned at/i)).toHaveLength(1)
    expect(screen.getAllByRole('link', { name: /describe this rack instead/i })).toHaveLength(1)
  })

  // Final review round, item 5 — BR-01 guarantees exactly one of `exerciseId`/`customName` is set.
  // Falling back to `{ customName: '' }` if that were ever violated would match every session
  // logged with no name at this place (`inference.ts`'s matcher normalises a missing `customName`
  // to `''` too), pooling all of them into one ladder. This seeds exactly that pooled evidence and
  // asserts the guard keeps it from surfacing as a real inference.
  it('should_showNoInference_when_theExerciseKeyInvariantIsViolated', async () => {
    // given: three sessions with a set naming neither exerciseId nor customName — the pool an
    // unguarded `{ customName: '' }` fallback would match
    await db.workoutSessions.bulkPut([
      unnamedSessionRow('s1', 20),
      unnamedSessionRow('s2', 20),
      unnamedSessionRow('s3', 20),
    ])
    const broken = exercise({ exerciseId: null, customName: null })

    // when
    renderWithRouter(<FocusExercise {...props} exercise={broken} />)
    // Flush the mirror's live query — fake-indexeddb's requests settle on a real timer, so there is
    // no DOM change here for `findBy*` to poll on if the guard is working correctly.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 50))
    })

    // then: no pooled ladder — the card must never appear for a broken key
    expect(screen.queryByText(/Learned at/i)).not.toBeInTheDocument()
  })


  it('should_renderNonblockingNote_when_reminderIsPresent', () => {
    // given: an editable card with a firing reminder
    const reminder = reminderFixture()

    // when
    renderWithRouter(<FocusExercise {...props} exercise={exercise()} reminder={reminder} />)

    // then: the warning is one note, not an action
    const note = screen.getByRole('note')
    expect(note).toHaveTextContent(
      '⚠ Left knee · severity 6 · 3 days ago · Knee recovery (+2 more)',
    )
    expect(note.closest('button')).toBeNull()
  })

  it('should_formatRelativeDaysAndIssueCorrectly_when_renderingNote', () => {
    // given: a reminder from today with no issue and no extra entries
    const todayReminder = reminderFixture({
      daysAgo: 0,
      issueTitle: null,
      otherCount: 0,
    })

    // when
    const { unmount } = renderWithRouter(
      <FocusExercise {...props} exercise={exercise()} reminder={todayReminder} />,
    )

    // then
    expect(screen.getByRole('note')).toHaveTextContent('⚠ Left knee · severity 6 · today')
    unmount()

    // given: a reminder from yesterday with an issue but no extra entries
    const yesterdayReminder = reminderFixture({
      daysAgo: 1,
      issueTitle: 'Tendonitis',
      otherCount: 0,
    })

    // when
    renderWithRouter(
      <FocusExercise {...props} exercise={exercise()} reminder={yesterdayReminder} />,
    )

    // then
    expect(screen.getByRole('note')).toHaveTextContent(
      '⚠ Left knee · severity 6 · yesterday · Tendonitis',
    )
  })

  it('should_hideTheNote_when_cardIsReadOnly', () => {
    // given: a completed (readOnly) card with a firing reminder
    const reminder = reminderFixture()

    // when
    renderWithRouter(
      <FocusExercise {...props} readOnly exercise={exercise()} reminder={reminder} />,
    )

    // then: readOnly cards never show the symptom note
    expect(screen.queryByRole('note')).not.toBeInTheDocument()
  })

  it('should_hideTheNote_when_reminderIsNull', () => {
    // given: an editable card without a reminder
    // when
    renderWithRouter(<FocusExercise {...props} exercise={exercise()} reminder={null} />)

    // then
    expect(screen.queryByRole('note')).not.toBeInTheDocument()
  })

  describe('last time', () => {
    const lastSet = (weightKg: number, reps: number) => ({
      id: 'x', setIndex: 0, setType: 'WORKING' as const, reps, repsLabel: null, weightKg, perSide: false,
      durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null,
      completed: true, note: null, kind: 'STRENGTH' as const,
    })
    const lastTime = { performedOn: '2026-10-12', placeId: null, sets: [lastSet(80, 5), lastSet(77.5, 5)] }

    it('should_showTheLastTimeLine_when_anEarlierSessionHasTheExercise', () => {
      // when
      renderWithRouter(<FocusExercise {...props} exercise={exercise()} lastTime={lastTime} />)

      // then
      expect(screen.getByText(/Last time/)).toHaveTextContent('Last time · 12 Oct: 80×5 · 77.5×5')
      expect(screen.getByText('80×5 · 77.5×5')).toHaveClass('font-condensed', 'font-semibold', 'text-ink')
    })

    it('should_showTheLastTimeLineInThePoundUnit_when_theAccountUsesPounds', () => {
      // given
      setWeightUnit('lb')
      try {
        // when
        renderWithRouter(<FocusExercise {...props} exercise={exercise()} lastTime={lastTime} />)

        // then
        expect(screen.getByText(/Last time/)).toHaveTextContent('Last time · 12 Oct: 176.4×5 · 170.9×5')
        expect(screen.getByText('176.4×5 · 170.9×5')).toHaveClass('font-condensed', 'font-semibold')
      } finally { setWeightUnit('kg') }
    })

    it('should_hideTheLastTimeLine_when_thereIsNoEarlierHistory', () => {
      // when
      renderWithRouter(<FocusExercise {...props} exercise={exercise()} lastTime={null} />)

      // then
      expect(screen.queryByText(/Last time/)).not.toBeInTheDocument()
    })

    it('should_hideTheLastTimeLine_when_theEarlierSessionLoggedNoSets', () => {
      // when
      renderWithRouter(<FocusExercise {...props} exercise={exercise()} lastTime={{ ...lastTime, sets: [] }} />)

      // then
      expect(screen.queryByText(/Last time/)).not.toBeInTheDocument()
    })
  })

  it('should_showLoadReasonAndEvidence_when_prescriptionMatches', async () => {
    // Given
    vi.mocked(usePrescriptionReason).mockReturnValue({
      status: 'MATCH',
      prescription: {
        rule: 'LINEAR',
        weightKg: 102.5,
        setWeightsKg: null,
        reps: 5,
        durationSeconds: null,
        reason: {
          code: 'LINEAR_UP',
          fromKg: 100,
          toKg: 102.5,
          reps: 15,
          date: '2026-09-24',
          source: { tier: 'DEFAULT', equipment: 'barbell' },
        },
        evidence: {
          lastSessionDate: '2026-09-24',
          countedSets: [5, 5, 5].map((reps) => ({
            reps,
            weightKg: 100,
            durationSeconds: null,
            completed: true,
          })),
          stepSource: { tier: 'DEFAULT', equipment: 'barbell' },
          missStreak: 0,
        },
      },
    })
    // When
    renderWithRouter(
      <FocusExercise
        {...props}
        session={sessionRow('sess-1', 100)}
        exercise={exercise({ targetSets: 3, targetReps: 5, targetWeightKg: 102.5 })}
      />,
    )
    // Then
    expect(screen.getByText('3 × 5 · rest 1:30')).toBeInTheDocument()
    expect(screen.getByText(/all 15 reps at 100 kg/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'why' }))
    expect(screen.getByRole('button', { name: 'why' })).toHaveAttribute('aria-expanded', 'true')
    expect(screen.getByText(/5 5 5 @ 100 kg/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /describe your rack/i })).toHaveAttribute(
      'href',
      '/settings/places/gym/equipment',
    )
  })

  it('should_showStoredLoadAndDriftWarning_when_historyChanges', () => {
    // Given
    vi.mocked(usePrescriptionReason).mockReturnValue({
      status: 'DRIFT',
      prescription: {
        rule: 'LINEAR',
        weightKg: 105,
        setWeightsKg: null,
        reps: 5,
        durationSeconds: null,
        reason: { code: 'UNJUDGED' },
        evidence: null,
      },
      storedWeightKg: 102.5,
      storedReps: 5,
      storedDurationSeconds: null,
    })
    // When
    renderWithRouter(
      <FocusExercise
        {...props}
        session={sessionRow('sess-1', 100)}
        exercise={exercise({ targetSets: 3, targetReps: 5, targetWeightKg: 102.5 })}
      />,
    )
    // Then: stored load remains the displayed target
    expect(screen.getByText('3 × 5 · rest 1:30')).toBeInTheDocument()
    expect(screen.getByText(/History, the routine, the place's equipment or your display unit has changed since; today it would be 105 kg/)).toBeInTheDocument()
  })

  it('should_showNoReason_when_routineWasDeleted', () => {
    // Given / When / Then
    vi.mocked(usePrescriptionReason).mockReturnValue({ status: 'UNAVAILABLE' })
    renderWithRouter(
      <FocusExercise
        {...props}
        session={sessionRow('sess-1', 100)}
        exercise={exercise({ targetSets: 3, targetReps: 5, targetWeightKg: 102.5 })}
      />,
    )
    expect(screen.getByText('3 × 5 · rest 1:30')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'why' })).not.toBeInTheDocument()
  })

  it('should_showTimeEvidence_when_timePrescriptionMatches', async () => {
    // Given
    vi.mocked(usePrescriptionReason).mockReturnValue({
      status: 'MATCH',
      prescription: {
        rule: 'TIME',
        weightKg: null,
        setWeightsKg: null,
        reps: null,
        durationSeconds: 35,
        reason: { code: 'TIME_UP', fromSeconds: 30, toSeconds: 35 },
        evidence: {
          lastSessionDate: '2026-09-24',
          countedSets: [30, 30, 30].map((durationSeconds) => ({
            reps: null,
            weightKg: null,
            durationSeconds,
            completed: true,
          })),
          stepSource: null,
          missStreak: 0,
        },
      },
    })
    // When
    renderWithRouter(
      <FocusExercise
        {...props}
        session={sessionRow('sess-1', 100)}
        exercise={exercise({
          kind: 'HOLD',
          targetSets: 3,
          targetDurationSeconds: 35,
          targetReps: null,
          targetWeightKg: null,
        })}
      />,
    )
    // Then
    await userEvent.click(screen.getByRole('button', { name: 'why' }))
    expect(screen.getByText('30 30 30 s')).toBeInTheDocument()
  })

  it('should_showRepsDriftWarningWithoutKg_when_onlyRepsDiffer', () => {
    // Given: reps drifted from 9 to 10 with identical load (100 kg)
    vi.mocked(usePrescriptionReason).mockReturnValue({
      status: 'DRIFT',
      prescription: {
        rule: 'DOUBLE',
        weightKg: 100,
        setWeightsKg: null,
        reps: 10,
        durationSeconds: null,
        reason: { code: 'UNJUDGED' },
        evidence: null,
      },
      storedWeightKg: 100,
      storedReps: 9,
      storedDurationSeconds: null,
    })
    // When
    renderWithRouter(
      <FocusExercise
        {...props}
        session={sessionRow('sess-1', 100)}
        exercise={exercise({ targetSets: 3, targetReps: 9, targetWeightKg: 100 })}
      />,
    )
    // Then
    expect(screen.getByText('3 × 9 · rest 1:30')).toBeInTheDocument()
    const warning = screen.getByRole('status')
    expect(warning).toHaveTextContent(
      "Prescribed 9 reps when this session was opened. History, the routine, the place's equipment or your display unit has changed since; today it would be 10 reps.",
    )
    expect(warning).not.toHaveTextContent('kg')
  })

  it('should_nameOnlyTheDuration_when_aTimedEntryDriftsAndCarriesRoutineReps', () => {
    // Given: a HOLD entry frozen at 10 reps and 30 s; TIME prescribes no reps, only 35 s
    vi.mocked(usePrescriptionReason).mockReturnValue({
      status: 'DRIFT',
      prescription: {
        rule: 'TIME',
        weightKg: null,
        setWeightsKg: null,
        reps: null,
        durationSeconds: 35,
        reason: { code: 'UNJUDGED' },
        evidence: null,
      },
      storedWeightKg: null,
      storedReps: 10,
      storedDurationSeconds: 30,
    })
    // When
    renderWithRouter(
      <FocusExercise
        {...props}
        session={sessionRow('sess-1', 0)}
        exercise={exercise({ targetSets: 3, targetReps: 10, targetWeightKg: null, targetDurationSeconds: 30 })}
      />,
    )
    // Then: the warning names the duration and never the reps the rule does not prescribe
    const warning = screen.getByRole('status')
    expect(warning).toHaveTextContent('today it would be')
    expect(warning).not.toHaveTextContent('reps')
  })

  it('should_renderTheSameReasonLine_when_theSessionIsCompleted', async () => {
    // Given
    vi.mocked(usePrescriptionReason).mockReturnValue({
      status: 'MATCH',
      prescription: {
        rule: 'LINEAR',
        weightKg: 102.5,
        setWeightsKg: null,
        reps: 5,
        durationSeconds: null,
        reason: {
          code: 'LINEAR_UP',
          fromKg: 100,
          toKg: 102.5,
          reps: 15,
          date: '2026-09-24',
          source: { tier: 'DEFAULT', equipment: 'barbell' },
        },
        evidence: {
          lastSessionDate: '2026-09-24',
          countedSets: [5, 5, 5].map((reps) => ({
            reps,
            weightKg: 100,
            durationSeconds: null,
            completed: true,
          })),
          stepSource: { tier: 'DEFAULT', equipment: 'barbell' },
          missStreak: 0,
        },
      },
    })
    // When: card is rendered with readOnly=true (completed session)
    renderWithRouter(
      <FocusExercise
        {...props}
        readOnly
        session={sessionRow('sess-1', 100)}
        exercise={exercise({ targetSets: 3, targetReps: 5, targetWeightKg: 102.5 })}
      />,
    )
    // Then: prescription line and reason are present just as in a draft card
    expect(screen.getByText('3 × 5 · rest 1:30')).toBeInTheDocument()
    expect(screen.getByText(/all 15 reps at 100 kg/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'why' }))
    expect(screen.getByRole('button', { name: 'why' })).toHaveAttribute('aria-expanded', 'true')
    expect(screen.getByText(/5 5 5 @ 100 kg/)).toBeInTheDocument()
  })
})

describe('FocusExercise with two barbells at one place', () => {
  const lb = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1, plates: [{ size: 45, count: 8 }] }
  const kg = { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1 }
  const place = (equipment: unknown[]) => ({
    id: 'gym', version: 0, updatedAt: NOW, deletedAt: null, clientUpdatedAt: NOW,
    data: { name: 'Gym', archived: false, mode: 'DESCRIBED', equipment },
  })
  const bench = () => exercise({ exerciseId: 'bench', customName: null })

  beforeEach(async () => {
    await db.exercises.clear()
    await db.exercises.put({ id: 'bench', version: 0, updatedAt: NOW, deletedAt: null, clientUpdatedAt: null, data: { name: 'Bench', equipment: 'barbell' } })
  })

  it('should_showTheNoticeAndNoBarDrawing_when_twoBarbellsAreDescribed', async () => {
    await db.places.put(place([kg, lb]))
    renderWithRouter(<FocusExercise {...props} exercise={bench()} equipment="barbell" />)
    expect(await screen.findByText('Two barbells at this place, so rack suggestions are off. Remove one in Places.')).toBeInTheDocument()
    expect(screen.queryByText(/bar · per side/)).not.toBeInTheDocument()
  })

  it('should_showNoNoticeAndTheDefaultBar_when_onlyOneBarbellIsDescribed', async () => {
    await db.places.put(place([lb]))
    renderWithRouter(<FocusExercise {...props} exercise={bench()} equipment="barbell" />)
    expect(await screen.findByText(/45 lb bar/)).toBeInTheDocument()
    expect(screen.queryByText(/rack suggestions are off/)).not.toBeInTheDocument()
  })
})

describe('Total dumbbell weight chips', () => {
  it.each([false, true])('should_saveTheNextPair_when_historyIncludesTotals (mixed: %s)', async (mixed) => {
    // Given
    await db.workoutSessions.bulkPut([
      sessionRow('history-1', 40, false),
      sessionRow('history-2', mixed ? 22 : 44, mixed),
      sessionRow('history-3', 48, false),
    ])
    const base = exercise()
    base.sets[0]!.weightKg = 40
    const onSetChange = vi.fn()
    renderWithRouter(<FocusExercise {...props} equipment="dumbbell" exercise={base} onSetChange={onSetChange} />)

    // When
    await userEvent.click(screen.getByRole('button', { name: 'Weight (kg): 40 kg' }))
    expect(await screen.findByRole('button', { name: '44 kg' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '48 kg' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '104 kg' })).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: '52 kg' }))
    await userEvent.click(screen.getByRole('button', { name: 'Use 52 kg' }))

    // Then
    expect(onSetChange).toHaveBeenCalledWith('e1', 's1', { weightKg: 52 })
  })

  it('should_offerPerHandWeights_when_aPerHandSetFollowsTotalHistory', async () => {
    // Given
    await db.workoutSessions.bulkPut([
      sessionRow('history-1', 40, false),
      sessionRow('history-2', 44, false),
      sessionRow('history-3', 48, false),
    ])
    const base = exercise()
    base.sets[0]!.weightKg = 20
    base.sets[0]!.perSide = true
    const onSetChange = vi.fn()
    renderWithRouter(<FocusExercise {...props} equipment="dumbbell" exercise={base} onSetChange={onSetChange} />)

    // When
    await userEvent.click(screen.getByRole('button', { name: 'Weight (kg): 20 kg' }))
    await userEvent.click(await screen.findByRole('button', { name: '26 kg' }))
    await userEvent.click(screen.getByRole('button', { name: 'Use 26 kg' }))

    // Then
    expect(screen.queryByRole('button', { name: '52 kg' })).not.toBeInTheDocument()
    expect(onSetChange).toHaveBeenCalledWith('e1', 's1', { weightKg: 26 })
  })

  it('should_saveTheExactHistoricalTotal_when_halvingProducesHalfACent', async () => {
    // Given
    await db.workoutSessions.bulkPut([
      sessionRow('history-1', 40.01, false),
      sessionRow('history-2', 22, true),
      sessionRow('history-3', 48, false),
    ])
    const base = exercise()
    base.sets[0]!.weightKg = 48
    const onSetChange = vi.fn()
    renderWithRouter(<FocusExercise {...props} equipment="dumbbell" exercise={base} onSetChange={onSetChange} />)

    // When
    await userEvent.click(screen.getByRole('button', { name: 'Weight (kg): 48 kg' }))
    await userEvent.click(await screen.findByRole('button', { name: '40.01 kg' }))
    await userEvent.click(screen.getByRole('button', { name: 'Use 40.01 kg' }))

    // Then
    expect(onSetChange).toHaveBeenCalledWith('e1', 's1', { weightKg: 40.01 })
  })
})

describe('warm-up suggestions', () => {
  it('should_prependWarmups_when_thePreviewIsConfirmed', async () => {
    const onExerciseChange = vi.fn()
    const base = exercise()
    renderWithRouter(<FocusExercise {...props} equipment="barbell" exercise={base} onExerciseChange={onExerciseChange} />)
    await userEvent.click(screen.getByRole('button', { name: 'Add warm-ups' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Add 4 warm-up sets' }))
    expect(applied(onExerciseChange, base).sets[0]).toMatchObject({ setType: 'WARMUP', completed: false, weightKg: 20 })
  })

  it('should_notOfferOneDumbbellAsATotal_when_theSetIsATotalOnARackOfTenAndTwelve', async () => {
    // given: 10 and 12 kg dumbbells, and a 24 kg Total set, so 12 kg in each hand
    await db.places.put({ id: 'gym', version: 0, updatedAt: NOW, deletedAt: null, clientUpdatedAt: NOW,
      data: { name: 'Gym', archived: false, mode: 'DESCRIBED', equipment: [
        { kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0, implementCount: 2, stepKg: 2, minKg: 10, maxKg: 12 }] } })
    const base = exercise()
    base.sets[0]!.weightKg = 24

    // when
    renderWithRouter(<FocusExercise {...props} equipment="dumbbell" exercise={base} />)

    // then: no pair of rungs sits below 12 kg a hand, so no warm-up (one 12 kg bell is not a 12 kg total)
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Add warm-ups' })).not.toBeInTheDocument())
  })

  it.each(['completed', 'warmup', 'bodyweight', 'hold', 'cardio', 'bar', 'readOnly'])('should_hideWarmups_when_%s', condition => {
    const base = exercise()
    if (condition === 'completed') base.sets[0]!.completed = true
    if (condition === 'warmup') base.sets[0]!.setType = 'WARMUP'
    if (condition === 'bodyweight') base.bodyweight = true
    if (condition === 'hold') base.kind = 'HOLD'
    if (condition === 'cardio') base.kind = 'CARDIO'
    if (condition === 'bar') base.sets[0]!.weightKg = 20
    renderWithRouter(<FocusExercise {...props} equipment="barbell" exercise={base} readOnly={condition === 'readOnly'} />)
    expect(screen.queryByRole('button', { name: 'Add warm-ups' })).not.toBeInTheDocument()
  })
})
