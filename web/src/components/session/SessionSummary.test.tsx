import { createRef } from 'react'
import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { readWeightUnit, setWeightUnit } from '../../theme/preferences'
import type { SessionDraft } from '../../features/session/types'
import SessionSummary from './SessionSummary'
import { summarise } from '../../features/session/summary'

const current: SessionDraft = {
  performedOn: '2026-10-21', startedAt: '2026-10-21T18:02:00Z', completedAt: '2026-10-21T19:00:00Z',
  status: 'COMPLETED', durationSeconds: null, placeId: null, routineId: 'lower', perceivedEffort: null, note: null,
  exercises: [{
    id: 'entry', exerciseId: 'squat', customName: null, orderIndex: 0, kind: 'STRENGTH', bodyweight: false,
    supersetGroup: null, targetSets: null, targetReps: null, targetWeightKg: null,
    targetDurationSeconds: null, targetRestSeconds: null, note: null,
    sets: [{ id: 'set', setIndex: 0, setType: 'WORKING', completed: true, weightKg: 80, reps: 6,
      repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null,
      rir: null, rpe: null, restSeconds: null, note: null }],
  }],
}
const earlier: SessionDraft = { ...current, performedOn: '2026-10-12', startedAt: '2026-10-12T18:00:00Z',
  exercises: current.exercises.map((e) => ({ ...e, sets: e.sets.map((s) => ({ ...s, weightKg: 77.5 })) })) }
function show(history = [earlier], session = current) {
  const onDone = vi.fn()
  const onSaveAsRoutine = vi.fn()
  render(<SessionSummary session={session} summary={summarise(session, history, readWeightUnit())} title="Lower A" placeName="Iron Vault"
    exerciseName={() => 'Barbell Squat'} returnFocus={createRef<HTMLButtonElement>()}
    onDone={onDone} onSaveAsRoutine={onSaveAsRoutine} />)
  return { onDone, onSaveAsRoutine }
}

describe('SessionSummary', () => {
  it('should_showTheApprovedSummaryAndFocusItsTitle_when_opened', () => {
    setWeightUnit('kg')
    show()
    const dialog = screen.getByRole('dialog', { name: 'Lower A' })
    expect(within(dialog).getByRole('heading', { name: 'Lower A' })).toHaveFocus()
    expect(screen.getByText('Session complete')).toBeInTheDocument()
    expect(screen.getByText('58 min')).toBeInTheDocument()
    expect(screen.getByText('Warm-ups are not counted.')).toBeInTheDocument()
    expect(screen.getByText('e1RM · was 93 kg · also Top weight, Volume')).toBeInTheDocument()
    expect(screen.getByText('96 kg')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Against Lower A · 12 Oct' })).toBeInTheDocument()
    expect(screen.getByText('+2.5 kg')).toBeInTheDocument()
    expect(screen.getByText('Best set 80 × 6')).toBeInTheDocument()
  })
  it('should_useTheAccountUnitForRecordsVolumeAndComparisons_when_inPounds', () => {
    setWeightUnit('lb')
    show()
    expect(screen.getByText('212 lb')).toBeInTheDocument()
    expect(screen.getByText('+5.5 lb')).toBeInTheDocument()
    expect(screen.getByText('1.1k lb')).toBeInTheDocument()
    setWeightUnit('kg')
  })
  it('should_showTheEmptyRecordAndFirstRoutineCopy_when_thereIsNoHistory', () => {
    show([])
    expect(screen.getByText('No new records this time.')).toBeInTheDocument()
    expect(screen.getByText('Your first Lower A. Next time you’ll see how it compares.')).toBeInTheDocument()
  })
  it('should_omitTheComparison_when_theSessionHasNoRoutine', () => {
    show([], { ...current, routineId: null })
    expect(screen.queryByRole('heading', { name: /Against/ })).not.toBeInTheDocument()
  })
  it('should_omitTheComparison_when_historyExistsButThereAreNoCompletedWorkingSets', () => {
    show([earlier], { ...current, exercises: current.exercises.map((e) => ({
      ...e, sets: e.sets.map((s) => ({ ...s, completed: false })),
    })) })
    expect(screen.queryByRole('heading', { name: /Against/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('list')).not.toBeInTheDocument()
  })
  it('should_callTheExistingActionsAndTrapFocus_when_theUserFinishes', async () => {
    const { onDone, onSaveAsRoutine } = show()
    await userEvent.click(screen.getByRole('button', { name: 'Save as routine' }))
    expect(onSaveAsRoutine).toHaveBeenCalledOnce()
    await userEvent.click(screen.getByRole('button', { name: 'Done' }))
    expect(onDone).toHaveBeenCalledOnce()
    await userEvent.tab()
    expect(screen.getByRole('heading', { name: 'Lower A' })).toHaveFocus()
    fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' })
    expect(onDone).toHaveBeenCalledTimes(2)
  })
})
