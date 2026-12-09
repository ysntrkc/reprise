import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Observed } from '../../features/equipment/inference'
import type { RackEntry } from '../../features/equipment/model'
import type { SetDraft, LoggingKind } from '../../features/session/types'
import SetLedger from './SetLedger'

const set = (overrides: Partial<SetDraft> = {}): SetDraft => ({
  id: '018f0000-0000-7000-8000-000000000set', setIndex: 0, setType: 'WORKING', reps: 8,
  repsLabel: null, weightKg: 60, perSide: false, durationSeconds: null, distanceKm: null,
  rpm: null, rir: null, rpe: null, restSeconds: 90, completed: false, note: null, ...overrides,
})

// Final review round, item 1 — `rack`/`observed` are resolved once by `ExerciseCard` and handed
// down; `LedgerSet` no longer runs a hook of its own, so no db seeding or router host is needed here.
const props = {
  exerciseName: 'Back squat', bodyweight: false, readOnly: false, sessionId: 'sess-1', rack: null, observed: null,
  onChange: vi.fn<(value: SetDraft) => void>(), onComplete: vi.fn(),
}

/** A gym rack described with only 25, 20 and 5 kg plates on a 20 kg bar. */
const describedBarbell = (): RackEntry => ({
  kind: 'BARBELL',
  mode: 'COUNT',
  baseKg: 20,
  implementCount: 1,
  stepKg: null,
  minKg: null,
  maxKg: null,
  plates: [{ sizeKg: 25, count: 4 }, { sizeKg: 20, count: 4 }, { sizeKg: 5, count: 4 }],
  additions: [],
  exclusions: [],
})

function LedgerSet({ set, kind, bodyweight, onChange, ...rest }: Omit<typeof props, 'rack' | 'observed'> & {
  rack: RackEntry | null; observed: Observed | null; observedPerHand?: Observed; equipment?: string; set: SetDraft; kind: LoggingKind
}) {
  return <SetLedger {...rest} exercise={{
    id: 'entry', exerciseId: null, customName: 'Back squat', orderIndex: 0, kind, bodyweight,
    supersetGroup: null, targetSets: null, targetReps: null, targetWeightKg: null,
    targetDurationSeconds: null, targetRestSeconds: null, note: null, sets: [set],
  }} onSetChange={(_exerciseId, _setId, patch) => onChange({ ...set, ...patch })} />
}

beforeEach(() => localStorage.setItem('reprise.effort', 'true'))

describe('SetLedger weight and measure integration', () => {
  it('should_showLoggedDistance_when_theExerciseIsStrength', () => {
    // Given: an old cardio distance is still logged after the kind changes
    const logged = set({ distanceKm: 5 })

    // When
    render(<LedgerSet {...props} set={logged} kind="STRENGTH" />)

    // Then
    expect(screen.getByLabelText('Reps')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^Weight/i })).toBeInTheDocument()
    expect(screen.getByLabelText('Distance (km)')).toHaveValue(5)
  })

  it('should_showLoggedReps_when_theExerciseIsAHold', () => {
    // Given: reps were logged before changing the kind to Hold
    const logged = set({ reps: 10, weightKg: null })

    // When
    render(<LedgerSet {...props} set={logged} kind="HOLD" />)

    // Then
    expect(screen.getByLabelText('Reps')).toHaveValue(10)
    expect(screen.getByLabelText('Duration (s)')).toBeInTheDocument()
  })

  it('should_showEachCardioMeasureOnce_when_theSetIsEmpty', () => {
    // Given
    const empty = set({ reps: null, weightKg: null })

    // When
    render(<LedgerSet {...props} set={empty} kind="CARDIO" />)

    // Then
    expect(screen.getAllByLabelText('Duration (s)')).toHaveLength(1)
    expect(screen.getAllByLabelText('Distance (km)')).toHaveLength(1)
    expect(screen.getAllByLabelText('RPM')).toHaveLength(1)
    expect(screen.queryByLabelText('Reps')).not.toBeInTheDocument()
  })

  it('should_showRepsAndWeight_when_theExerciseIsStrength', () => {
    // given: a strength set
    const strengthSet = set()

    // when
    render(<LedgerSet {...props} set={strengthSet} kind="STRENGTH" />)

    // then
    expect(screen.getByLabelText('Reps')).toBeInTheDocument()
    expect(screen.getByLabelText(/weight/i)).toBeInTheDocument()
    expect(screen.queryByLabelText(/distance/i)).not.toBeInTheDocument()
  })

  it('should_showDurationAndDistance_when_theExerciseIsCardio', () => {
    // given: a cardio set, where reps and weight are fields nobody can fill in
    const cardioSet = set({ reps: null, weightKg: null })

    // when
    render(<LedgerSet {...props} set={cardioSet} kind="CARDIO" />)

    // then: a rep field on a treadmill walk is a field nobody can fill in
    expect(screen.getByLabelText(/duration/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/distance/i)).toBeInTheDocument()
    expect(screen.queryByLabelText(/^reps/i)).not.toBeInTheDocument()
  })

  it('should_showDurationAlone_when_theExerciseIsAHold', () => {
    // given: a hold set, which has no reps
    const holdSet = set({ reps: null })

    // when
    render(<LedgerSet {...props} set={holdSet} kind="HOLD" />)

    // then
    expect(screen.getByLabelText(/duration/i)).toBeInTheDocument()
    expect(screen.queryByLabelText(/distance/i)).not.toBeInTheDocument()
  })

  it('should_labelTheWeightAsAddedLoad_when_theExerciseIsBodyweight', () => {
    // given: V15 — on a bodyweight exercise weightKg is the dip belt, not the total moved
    const strengthSet = set()

    // when
    render(<LedgerSet {...props} set={strengthSet} kind="STRENGTH" bodyweight />)

    // then
    expect(screen.getByLabelText(/added weight/i)).toBeInTheDocument()
  })


  it('should_offerOneEffortScale_when_theOtherIsAlreadySet', () => {
    // given: a set logged in RIR
    const rirSet = set({ rir: 2 })

    // when
    render(<LedgerSet {...props} set={rirSet} kind="STRENGTH" />)

    // then: chk_sets_effort_scale — a set keeps the scale it was logged in, permanently, so the
    // other input is not offered rather than offered and then refused
    expect(screen.getByLabelText(/rir/i)).toBeInTheDocument()
    expect(screen.queryByLabelText(/rpe/i)).not.toBeInTheDocument()
  })

  it('should_reportAnEmptyEffortAsAbsent_when_theFieldIsCleared', async () => {
    // given
    const onChange = vi.fn()
    render(<LedgerSet {...props} onChange={onChange} set={set({ rir: 2 })} kind="STRENGTH" />)

    // when
    await userEvent.clear(screen.getByLabelText(/rir/i))

    // then: null, never 0. On rir, 0 means a set taken to failure — the opposite of "not rated".
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({ rir: null }))
  })

  it('should_notOfferEditing_when_theSessionIsCompleted', () => {
    // given: a completed set in a read-only session
    const completedSet = set({ completed: true })

    // when
    render(<LedgerSet {...props} readOnly set={completedSet} kind="STRENGTH" />)

    // then
    expect(screen.queryByRole('button', { name: /done/i })).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/reps/i)).not.toBeInTheDocument()
  })

  // Important 1 — PlateCalculator was fully built and tested but never wired to any screen.
  it('should_offerAPlateBreakdown_when_theSetIsStrengthWithAWeightEntered', async () => {
    // given: a strength set with a loadable weight
    render(<LedgerSet {...props} set={set({ weightKg: 100 })} kind="STRENGTH" />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))

    // then: the default 20 kg bar breakdown for 100 kg — 25 kg then 15 kg per side
    expect(screen.getByRole('button', { name: 'Strip a 25 kg plate' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Strip a 15 kg plate' })).toBeInTheDocument()
  })

  it('should_closeThePlateBreakdown_when_cancelIsTapped', async () => {
    // given: the breakdown is open
    render(<LedgerSet {...props} set={set({ weightKg: 100 })} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))
    expect(screen.getByRole('button', { name: 'Strip a 25 kg plate' })).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: /cancel/i }))

    // then
    expect(screen.queryByRole('button', { name: 'Strip a 25 kg plate' })).not.toBeInTheDocument()
  })

  it('should_notOfferPlates_when_noWeightHasBeenEnteredYet', async () => {
    // given: an empty weight field — there is nothing to break down
    render(<LedgerSet {...props} set={set({ weightKg: null })} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /Add weight/ }))

    // then
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
  })

  it('should_notOfferPlates_when_theExerciseHasNoBar', () => {
    // given: cardio and hold sets are never loaded on a barbell
    render(<LedgerSet {...props} set={set({ reps: null, weightKg: null })} kind="CARDIO" />)

    // then
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
  })

  it('should_notOfferPlates_when_theWeightIsBodyweightAddedLoad', async () => {
    // given: added load on a bodyweight exercise is hung from a belt, not split across a bar
    render(<LedgerSet {...props} set={set({ weightKg: 20 })} kind="STRENGTH" bodyweight />)
    await userEvent.click(screen.getByRole('button', { name: /Added weight/i }))

    // then
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
  })

  // R18/R20 — the tray LedgerSet opens must be bounded by the place's own described rack, not the
  // full default tray. Final review round, item 1 — `rack` now arrives as a prop from
  // `ExerciseCard` rather than from a hook `LedgerSet` runs itself, so this seeds the prop directly.
  it('should_boundTheTrayByTheDescribedRack_when_thePlaceHasOne', async () => {
    // given: a gym described with only 25, 20 and 5 kg plates on a 20 kg bar
    render(<LedgerSet {...props} rack={describedBarbell()} set={set({ weightKg: 82.5 })} kind="STRENGTH" />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))

    // then: bounded to what the rack has — no 15 kg denomination offered
    expect(screen.getByRole('button', { name: /Add a pair of 25 kg plates/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Add a pair of 15 kg plates/ })).not.toBeInTheDocument()
  })

  it('should_updateTheSetsWeight_when_aPlateIsTappedInTheTray', async () => {
    // given: the plate breakdown is open on a weight equal to the bar
    const onChange = vi.fn()
    render(<LedgerSet {...props} onChange={onChange} set={set({ weightKg: 20 })} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))

    // when: tapping a tray denomination adds a pair to the target (R22)
    await userEvent.click(screen.getByRole('button', { name: /Add a pair of 25 kg plates/ }))

    // then: the loader changes only the draft until Use is tapped
    expect(onChange).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Use 70 kg' }))
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({ weightKg: 70 }))
  })

  it('should_offerPairsOfRungsAsTotals_when_aDumbbellSetIsATotal', async () => {
    // given: 10 and 12 kg dumbbells, and a 20 kg Total set (10 kg in each hand)
    const onChange = vi.fn()
    const dumbbells: RackEntry = { kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0, implementCount: 2, stepKg: 2,
      minKg: 10, maxKg: 12, plates: [], additions: [], exclusions: [] }
    render(<LedgerSet {...props} equipment="dumbbell" rack={dumbbells} onChange={onChange} kind="STRENGTH"
      observedPerHand={{ weights: [10, 12], smallestJumpKg: 2, rangeKg: [10, 12], sessions: 3 }}
      set={set({ weightKg: 20, perSide: false })} />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))

    // when: the 12 kg rung is chosen
    await userEvent.click(screen.getByRole('button', { name: '24 kg' }))
    await userEvent.click(screen.getByRole('button', { name: 'Use 24 kg' }))

    // then: the set keeps its total, a pair of 12 kg bells
    expect(screen.queryByRole('button', { name: '12 kg' })).not.toBeInTheDocument()
    expect(onChange).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ weightKg: 24, perSide: false }))
  })

  it('should_offerTheRungsThemselves_when_aDumbbellSetIsPerHand', async () => {
    // given
    const onChange = vi.fn()
    const dumbbells: RackEntry = { kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0, implementCount: 2, stepKg: 2,
      minKg: 10, maxKg: 12, plates: [], additions: [], exclusions: [] }
    render(<LedgerSet {...props} equipment="dumbbell" rack={dumbbells} onChange={onChange} kind="STRENGTH"
      observed={{ weights: [10, 12], smallestJumpKg: 2, rangeKg: [10, 12], sessions: 3 }}
      set={set({ weightKg: 10, perSide: true })} />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))

    // when
    await userEvent.click(screen.getByRole('button', { name: '12 kg' }))
    await userEvent.click(screen.getByRole('button', { name: 'Use 12 kg' }))

    // then
    expect(onChange).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ weightKg: 12, perSide: true }))
  })

  it('should_includeTheAddedWeightLabelInText_when_bodyweightIsReadOnly', () => {
    render(<LedgerSet {...props} readOnly bodyweight set={set({ weightKg: 20 })} kind="STRENGTH" />)
    const label = screen.getByText('Added weight (kg)')
    expect(label).toHaveClass('sr-only')
    expect(label.parentElement).toHaveTextContent('Added weight (kg) 20 kg')
  })

  it('should_saveADecimalCommaWeight_when_useIsTapped', async () => {
    const onChange = vi.fn()
    render(<LedgerSet {...props} onChange={onChange} set={set()} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))
    const input = screen.getByRole('textbox', { name: 'Weight (kg)' })
    await userEvent.clear(input)
    await userEvent.type(input, '82,5')
    expect(screen.queryByRole('button', { name: 'Clear weight' })).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Use 82.5 kg' }))
    expect(onChange).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ weightKg: 82.5 }))
  })

  it('should_openNothing_when_theSetIsReadOnly', () => {
    render(<LedgerSet {...props} readOnly set={set({ weightKg: 20 })} kind="STRENGTH" />)
    expect(screen.getByText(/20 kg/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Weight/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('should_focusReadoutAndReturnFocusWithoutWriting_when_escapeClosesTheSheet', async () => {
    const onChange = vi.fn()
    render(<LedgerSet {...props} onChange={onChange} set={set()} kind="STRENGTH" />)
    const trigger = screen.getByRole('button', { name: /^Weight/i })
    await userEvent.click(trigger)
    expect(screen.getByRole('dialog', { name: 'Weight · Back squat · set 1' })).toHaveAttribute('aria-modal', 'true')
    const input = screen.getByRole('textbox', { name: 'Weight (kg)' })
    expect(input).toHaveFocus()
    await userEvent.clear(input)
    await userEvent.type(input, '47.5')
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(trigger).toHaveFocus()
    expect(onChange).not.toHaveBeenCalled()
  })

  it('should_discardDraft_when_cancelIsTapped', async () => {
    const onChange = vi.fn()
    render(<LedgerSet {...props} onChange={onChange} set={set()} kind="STRENGTH" />)
    const trigger = screen.getByRole('button', { name: /^Weight/i })
    await userEvent.click(trigger)
    await userEvent.clear(screen.getByRole('textbox', { name: 'Weight (kg)' }))
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onChange).not.toHaveBeenCalled()
    expect(trigger).toHaveFocus()
  })

  it('should_clearWeight_when_theReadoutIsEmptyAndClearIsTapped', async () => {
    const onChange = vi.fn()
    render(<LedgerSet {...props} onChange={onChange} set={set()} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))
    await userEvent.clear(screen.getByRole('textbox', { name: 'Weight (kg)' }))
    await userEvent.click(screen.getByRole('button', { name: 'Clear weight' }))
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ weightKg: null }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('should_showAddWeight_when_theWeightIsAbsent', async () => {
    render(<LedgerSet {...props} set={set({ weightKg: null })} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /Add weight/ }))
    expect(screen.getByRole('textbox', { name: 'Weight (kg)' })).toHaveValue('')
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
  })

  it.each(['LOADABLE_DUMBBELL', 'FIXED_DUMBBELL'])('should_hideLoader_when_rackIs%s', async (kind) => {
    render(<LedgerSet {...props} rack={{ ...describedBarbell(), kind }} set={set()} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
  })

  it('should_hideLoader_when_bodyweightOrNonStrength', async () => {
    const view = render(<LedgerSet {...props} bodyweight set={set()} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /Added weight/i }))
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
    view.unmount()
    render(<LedgerSet {...props} set={set()} kind="HOLD" />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
  })

  it('should_commitAnOffRackTypedWeightOnlyOnUse_when_theReadoutIsEdited', async () => {
    const onChange = vi.fn()
    render(<LedgerSet {...props} rack={describedBarbell()} onChange={onChange} set={set()} kind="STRENGTH" />)
    const trigger = screen.getByRole('button', { name: /^Weight/i })
    await userEvent.click(trigger)
    const input = screen.getByRole('textbox', { name: 'Weight (kg)' })
    await userEvent.clear(input)
    await userEvent.type(input, '83.75')
    expect(onChange).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Use 83.75 kg' }))
    expect(onChange).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ weightKg: 83.75 }))
    expect(trigger).toHaveFocus()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('should_trapKeyboardFocus_when_sheetIsOpen', async () => {
    render(<LedgerSet {...props} set={set()} kind="STRENGTH" />)
    await userEvent.click(screen.getByRole('button', { name: /^Weight/i }))
    const cancel = screen.getByRole('button', { name: 'Cancel' })
    const use = screen.getByRole('button', { name: 'Use 60 kg' })
    use.focus()
    await userEvent.tab()
    expect(cancel).toHaveFocus()
    await userEvent.tab({ shift: true })
    expect(use).toHaveFocus()
  })
})
