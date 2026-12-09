import { useState } from 'react'
import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { SessionExerciseDraft, SetDraft } from '../../features/session/types'
import SetLedger from './SetLedger'

const set = (setIndex: number, patch: Partial<SetDraft> = {}): SetDraft => ({
  id: `s${setIndex}`, setIndex, setType: 'WORKING', reps: 8, repsLabel: null, weightKg: 60,
  perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null,
  restSeconds: null, completed: false, note: null, ...patch,
})
const exercise = (patch: Partial<SessionExerciseDraft> = {}): SessionExerciseDraft => ({
  id: 'entry', exerciseId: 'squat', customName: null, orderIndex: 0, kind: 'STRENGTH',
  bodyweight: false, supersetGroup: null, targetSets: null, targetReps: null,
  targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null, note: null,
  sets: [set(0, { completed: true }), set(1), set(2)], ...patch,
})
const props = { exerciseName: 'Squat', readOnly: false, rack: null, observed: null, sessionId: 'session' }
beforeEach(() => localStorage.clear())

describe('SetLedger', () => {
  it('should_saveLiveValuesImmediately_when_theMeasureChanges', () => {
    const onSetChange = vi.fn()
    render(<SetLedger {...props} exercise={exercise()} onSetChange={onSetChange} />)
    expect(screen.getByRole('group', { name: 'Set 2' })).toHaveClass('bg-accent-tint', 'border-l-4', 'border-l-accent')
    expect(screen.getByRole('img', { name: 'Logged' })).toBeInTheDocument()
    expect(screen.getAllByRole('spinbutton')).toHaveLength(1)
    fireEvent.input(screen.getByLabelText('Reps'), { target: { value: '10' } })
    expect(onSetChange).toHaveBeenCalledExactlyOnceWith('entry', 's1', { reps: 10 })
    expect(screen.queryByRole('button', { name: /Done|Log set/ })).not.toBeInTheDocument()
  })
  it('should_openOnlyOneRow_when_compactRowsAreTapped', async () => {
    render(<SetLedger {...props} exercise={exercise()} onSetChange={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: /Edit set 1/ }))
    expect(within(screen.getByRole('group', { name: 'Set 1' })).getByLabelText('Reps')).toHaveValue(8)
    expect(within(screen.getByRole('group', { name: 'Set 2' })).queryByRole('spinbutton')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /Edit set 3/ }))
    expect(within(screen.getByRole('group', { name: 'Set 1' })).queryByRole('spinbutton')).not.toBeInTheDocument()
    expect(screen.getAllByRole('spinbutton')).toHaveLength(1)
  })
  it('should_hideEffortInputsButShowStoredEffort_when_effortIsOff', () => {
    render(<SetLedger {...props} exercise={exercise({ sets: [set(0, { completed: true, rir: 2 }), set(1, { rpe: 8 })] })} onSetChange={vi.fn()} />)
    expect(screen.getByText('RIR 2')).toBeInTheDocument()
    expect(screen.getByText('RPE 8')).toBeInTheDocument()
    expect(screen.queryByLabelText(/RIR|RPE/)).not.toBeInTheDocument()
  })
  it('should_offerOneScaleAndClearToNull_when_effortIsEnabled', () => {
    localStorage.setItem('reprise.effort', 'true')
    function Host() {
      const [value, update] = useState(exercise({ sets: [set(0)] }))
      return <SetLedger {...props} exercise={value} onSetChange={(_, setId, patch) => update((current) => ({
        ...current, sets: current.sets.map((s) => s.id === setId ? { ...s, ...patch } : s),
      }))} />
    }
    render(<Host />)
    expect(screen.getByLabelText('RIR (reps in reserve)')).toBeInTheDocument()
    fireEvent.input(screen.getByLabelText('RPE'), { target: { value: '8' } })
    expect(screen.queryByLabelText(/RIR/)).not.toBeInTheDocument()
    fireEvent.input(screen.getByLabelText('RPE'), { target: { value: '' } })
    expect(screen.getByLabelText(/RIR/)).toBeInTheDocument()
  })
  it.each(['HOLD', 'CARDIO'] as const)('should_keepStoredMeasures_when_kindIs%s', (kind) => {
    render(<SetLedger {...props} exercise={exercise({ kind, sets: [set(0, { durationSeconds: 30, distanceKm: 2, rpm: 90 })] })} onSetChange={vi.fn()} />)
    expect(screen.getByLabelText('Reps')).toHaveValue(8)
    expect(screen.getByLabelText('Duration (s)')).toHaveValue(30)
    expect(screen.getByLabelText('Distance (km)')).toHaveValue(2)
    expect(screen.getByLabelText('RPM')).toHaveValue(90)
  })
  it('should_clearAbsentMeasureOnEveryInput_when_theBrowserSanitizesInvalidText', () => {
    const onSetChange = vi.fn()
    render(<SetLedger {...props} exercise={exercise({ sets: [set(0, { reps: null })] })} onSetChange={onSetChange} />)
    fireEvent.input(screen.getByLabelText('Reps'), { target: { value: '-' } })
    expect(onSetChange).toHaveBeenCalledWith('entry', 's0', { reps: null })
  })
  it('should_renderOnlyKindMeasures_when_noOldMeasurementsExist', () => {
    const value = exercise({ kind: 'HOLD', sets: [set(0, { reps: null, weightKg: null })] })
    const { rerender } = render(<SetLedger {...props} exercise={value} onSetChange={vi.fn()} />)
    expect(screen.getAllByRole('spinbutton')).toHaveLength(1)
    expect(screen.getByLabelText('Duration (s)')).toBeInTheDocument()
    expect(screen.queryByLabelText('Reps')).not.toBeInTheDocument()
    rerender(<SetLedger {...props} exercise={{ ...value, kind: 'CARDIO' }} onSetChange={vi.fn()} />)
    expect(screen.getAllByRole('spinbutton')).toHaveLength(3)
    expect(screen.getByLabelText('Distance (km)')).toBeInTheDocument()
    expect(screen.getByLabelText('RPM')).toBeInTheDocument()
  })
  it('should_offerEffortAndKeepZero_when_mirroredNullsWereOmitted', () => {
    localStorage.setItem('reprise.effort', 'true')
    const onSetChange = vi.fn()
    const omitted = Object.assign(set(0), { rir: undefined, rpe: undefined })
    render(<SetLedger {...props} exercise={exercise({ sets: [omitted] })} onSetChange={onSetChange} />)
    expect(screen.getByLabelText('RPE')).toBeInTheDocument()
    fireEvent.input(screen.getByLabelText(/RIR/), { target: { value: '0' } })
    expect(onSetChange).toHaveBeenCalledWith('entry', 's0', { rir: 0 })
  })
  it('should_showNoEditingControls_when_readOnly', () => {
    render(<SetLedger {...props} readOnly exercise={exercise()} onSetChange={vi.fn()} />)
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    expect(screen.queryByRole('spinbutton')).not.toBeInTheDocument()
    expect(screen.getAllByText(/60 kg/)).toHaveLength(3)
  })
  it('should_openTheSetSheetAndShowTheLetter_when_aSetIsTagged', async () => {
    function Host() {
      const [value, update] = useState(exercise())
      return <SetLedger {...props} exercise={value} onSetChange={(_, setId, patch) => update((current) => ({
        ...current, sets: current.sets.map((s) => s.id === setId ? { ...s, ...patch } : s),
      }))} />
    }
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Set 2, working. Change type' }))
    const sheet = screen.getByRole('dialog', { name: 'Set 2' })
    expect(within(sheet).getAllByRole('radio')).toHaveLength(4)

    await userEvent.click(within(sheet).getByRole('radio', { name: /Warm-up/ }))
    await userEvent.click(within(sheet).getByRole('button', { name: 'Done' }))

    const tagged = screen.getByRole('button', { name: 'Set 2, warm-up. Change type' })
    expect(tagged).toHaveTextContent('W')
    expect(tagged).toHaveFocus()
    expect(screen.getByRole('button', { name: 'Set 1, working. Change type' })).toHaveTextContent('1')
  })
  it.each([['DROP', 'D', 'drop set'], ['FAILURE', 'F', 'to failure']] as const)('should_showLetterInPlaceOfNumber_when_setIs%s', (setType, letter, word) => {
    render(<SetLedger {...props} exercise={exercise({ sets: [set(0, { setType })] })} onSetChange={vi.fn()} />)
    expect(screen.getByRole('button', { name: `Set 1, ${word}. Change type` })).toHaveTextContent(letter)
  })
  it('should_sendOnlyTheNote_when_aSetNoteIsTyped', async () => {
    const onSetChange = vi.fn()
    render(<SetLedger {...props} exercise={exercise({ sets: [set(0, { setType: 'FAILURE' })] })} onSetChange={onSetChange} />)
    await userEvent.click(screen.getByRole('button', { name: /Change type/ }))
    await userEvent.type(screen.getByLabelText('Note for this set'), 'a')
    expect(onSetChange).toHaveBeenCalledExactlyOnceWith('entry', 's0', { note: 'a' })
  })
  it('should_showTheLetterWithoutAButton_when_readOnly', () => {
    render(<SetLedger {...props} readOnly exercise={exercise({ sets: [set(0, { setType: 'WARMUP' })] })} onSetChange={vi.fn()} />)
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    expect(screen.getByText('W')).toBeInTheDocument()
  })
  it('should_preserveWeightSheetNamesAndSaveThroughOnSetChange_when_weightIsPicked', async () => {
    const onSetChange = vi.fn()
    render(<SetLedger {...props} exercise={exercise({ bodyweight: true })} onSetChange={onSetChange} />)
    const opener = screen.getByRole('button', { name: 'Added weight (kg): 60 kg' })
    await userEvent.click(opener)
    expect(screen.getByRole('dialog', { name: 'Weight · Squat · set 2' })).toBeInTheDocument()
    fireEvent.input(screen.getByRole('textbox', { name: 'Added weight (kg)' }), { target: { value: '20' } })
    await userEvent.click(screen.getByRole('button', { name: 'Use 20 kg' }))
    expect(onSetChange).toHaveBeenCalledExactlyOnceWith('entry', 's1', { weightKg: 20 })
    expect(opener).toHaveFocus()
  })
})


it.each([
  ['WARMUP', 'W', 'warm-up'], ['DROP', 'D', 'drop set'], ['FAILURE', 'F', 'to failure'],
] as const)('should_explainTheGlyph_when_aReadOnlySetIs%s', (setType, glyph, meaning) => {
  render(<SetLedger {...props} readOnly exercise={exercise({ sets: [set(0, { setType, completed: true })] })} onSetChange={vi.fn()} />)
  expect(screen.getByText(glyph)).toHaveAttribute('aria-hidden', 'true')
  expect(screen.getByText(meaning)).toHaveClass('sr-only')
})

it('should_sayToFailure_when_theFailureTypeCanBeChanged', () => {
  render(<SetLedger {...props} exercise={exercise({ sets: [set(0, { setType: 'FAILURE' })] })} onSetChange={vi.fn()} />)
  expect(screen.getByRole('button', { name: 'Set 1, to failure. Change type' })).toBeInTheDocument()
})
