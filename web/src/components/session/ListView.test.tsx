import { fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi, type Mock } from 'vitest'
import type { DraftUpdate, SessionDraft, SessionExerciseDraft } from '../../features/session/types'
import ListView from './ListView'

/** The draft the last update `spy` received produces from the test's draft. */
const applied = (spy: Mock) => (spy.mock.calls.at(-1)![0] as DraftUpdate)(draft)

const exercise = (id: string, orderIndex: number, supersetGroup: string | null = null): SessionExerciseDraft => ({
  id, orderIndex, supersetGroup, exerciseId: null, customName: id, kind: 'STRENGTH', bodyweight: false,
  targetSets: null, targetReps: null, targetSetReps: null, targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null, note: null,
  sets: [{ id: `${id}-set`, setIndex: 0, setType: 'WORKING', reps: 8, repsLabel: null, weightKg: 60, perSide: false,
    durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, completed: false, note: null }],
})
const draft: SessionDraft = { performedOn: '2026-10-09', placeId: null, status: 'DRAFT', startedAt: null, completedAt: null,
  durationSeconds: null, perceivedEffort: null, note: null, routineId: null,
  exercises: [exercise('Bench', 0, 'pair'), exercise('Row', 1, 'pair'), exercise('Plank', 2)] }
const props = { draft, title: 'Workout', current: 'Bench', heading: (e: SessionExerciseDraft) => e.customName!,
  onFocus: vi.fn(), onDetail: vi.fn(), onChange: vi.fn(), onRemove: vi.fn(), ledger: () => null, children: null }

describe('ListView edit', () => {
  it('should_showTargetsAndFirstLoad_when_notStarted', () => {
    const bench = { ...exercise('Bench', 0), targetSets: 3, targetReps: 10, targetWeightKg: 99, sets: [{ ...exercise('Bench', 0).sets[0]!, weightKg: 24 }] }
    const body = { ...exercise('Pull up', 1), bodyweight: true, targetSets: 2, targetReps: 8, sets: [{ ...exercise('Pull up', 1).sets[0]!, weightKg: 5 }] }
    const hold = { ...exercise('Plank', 2), kind: 'HOLD' as const, targetSets: 3, targetDurationSeconds: 60 }
    render(<MemoryRouter><ListView {...props} draft={{ ...draft, exercises: [bench, body, hold] }} /></MemoryRouter>)
    expect(screen.getByText('3 × 10 · 24 kg planned')).toBeInTheDocument()
    expect(screen.getByText('2 × 8 · +5 kg planned')).toBeInTheDocument()
    expect(screen.getByText('3 × 1:00 planned')).toBeInTheDocument()
    expect(screen.getByRole('region', { name: 'Bench' })).toHaveClass('bg-accent-tint', 'border-l-4', 'border-l-accent')
  })
  it('should_keepUnknownHoldTargetsAndCardioTimeHonest_when_notStarted', () => {
    const hold = { ...exercise('Hold', 0), kind: 'HOLD' as const, sets: [] }
    const cardio = { ...exercise('Bike', 1), kind: 'CARDIO' as const, targetSets: 2, targetDurationSeconds: 120 }
    render(<MemoryRouter><ListView {...props} draft={{ ...draft, exercises: [hold, cardio] }} /></MemoryRouter>)
    expect(screen.getByText('— × — planned')).toBeInTheDocument()
    expect(screen.getByText('2 × 2:00 · 60 kg planned')).toBeInTheDocument()
  })
  it('should_renderPlannedPerSetRepsAndWeightRange_when_targetSetRepsIsPresent', () => {
    const makeSets = (weights: (number | null)[]) => weights.map((weightKg, setIndex) => ({
      id: `s-${setIndex}`, setIndex, setType: 'WORKING' as const, reps: 8, repsLabel: null, weightKg,
      perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, completed: false, note: null,
    }))
    const climbing = { ...exercise('Bench', 0), targetSets: 3, targetSetReps: ['12', '10', '8'], sets: makeSets([62.5, 67.5, 72.5]) }
    const equal = { ...exercise('Incline', 1), targetSets: 3, targetSetReps: ['12', '10', '8'], sets: makeSets([60, 60, 60]) }
    const noWeights = { ...exercise('Dips', 2), targetSets: 3, targetSetReps: ['12', '10', '8'], sets: makeSets([null, null, null]) }

    render(<MemoryRouter><ListView {...props} draft={{ ...draft, exercises: [climbing, equal, noWeights] }} /></MemoryRouter>)

    expect(screen.getByText('12 / 10 / 8 · 62.5–72.5 kg planned')).toBeInTheDocument()
    expect(screen.getByText('12 / 10 / 8 · 60 kg planned')).toBeInTheDocument()
    expect(screen.getByText('12 / 10 / 8 planned')).toBeInTheDocument()
  })
  it('should_moveWholeBlocksAndRemoveSets_when_editButtonsUsed', () => {
    render(<MemoryRouter><ListView {...props} /></MemoryRouter>)
    fireEvent.click(screen.getByRole('button', { name: 'Edit' }))
    expect(screen.getAllByRole('button', { name: /Drag block/ })).toHaveLength(2)
    fireEvent.click(screen.getByRole('button', { name: 'Move Bench down' }))
    expect(applied(props.onChange)).toEqual({ ...draft, exercises: [exercise('Plank', 0), exercise('Bench', 1, 'pair'), exercise('Row', 2, 'pair')] })
    fireEvent.click(screen.getByRole('button', { name: 'Remove set 1 of Row' }))
    expect(applied(props.onRemove)).toEqual({ ...draft, exercises: [draft.exercises[0], { ...draft.exercises[1], sets: [] }, draft.exercises[2]] })
    expect(props.onRemove).toHaveBeenLastCalledWith(expect.any(Function), 'Set 1 of Row')
    fireEvent.click(screen.getByRole('button', { name: 'Remove Bench' }))
    expect(applied(props.onRemove)).toEqual({ ...draft, exercises: [exercise('Row', 0), exercise('Plank', 1)] })
    expect(props.onRemove).toHaveBeenLastCalledWith(expect.any(Function), 'Bench')
  })
  it('should_commitAtDropAndCancelSafely_when_handleDragged', () => {
    class DragPointerEvent extends MouseEvent {
      pointerId: number
      constructor(type: string, init: PointerEventInit) { super(type, init); this.pointerId = init.pointerId ?? 0 }
    }
    vi.stubGlobal('PointerEvent', DragPointerEvent)
    const onChange = vi.fn<(update: DraftUpdate) => void>()
    render(<MemoryRouter><ListView {...props} onChange={onChange} /></MemoryRouter>)
    fireEvent.click(screen.getByRole('button', { name: 'Edit' }))
    const blocks = screen.getAllByTestId('exercise-block')
    blocks.forEach((block, index) => vi.spyOn(block, 'getBoundingClientRect').mockReturnValue({ top: index * 100, bottom: (index + 1) * 100, height: 100 } as DOMRect))
    const handle = screen.getByRole('button', { name: 'Drag block Bench' })
    const capture = vi.fn()
    handle.setPointerCapture = capture
    fireEvent.pointerDown(handle, { pointerId: 1, clientY: 10 })
    expect(capture).toHaveBeenCalledWith(1)
    fireEvent.pointerMove(handle, { pointerId: 1, clientY: 190 })
    expect(screen.getByRole('separator', { name: 'Drop here' })).toBeInTheDocument()
    fireEvent.pointerUp(handle, { pointerId: 1, clientY: 190 })
    expect(onChange.mock.calls[0]![0](draft).exercises.map((e: SessionExerciseDraft) => e.id)).toEqual(['Plank', 'Bench', 'Row'])
    fireEvent.pointerDown(handle, { pointerId: 2, clientY: 10 })
    fireEvent.pointerMove(handle, { pointerId: 2, clientY: 190 })
    fireEvent.pointerCancel(handle, { pointerId: 2 })
    fireEvent.pointerUp(handle, { pointerId: 2, clientY: 190 })
    expect(onChange).toHaveBeenCalledOnce()
    vi.unstubAllGlobals()
  })
  it('should_offerReadOnlyList_when_completed', () => {
    render(<MemoryRouter><ListView {...props} draft={{ ...draft, status: 'COMPLETED' }} /></MemoryRouter>)
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
    fireEvent.click(within(screen.getByRole('region', { name: 'Bench' })).getByRole('button'))
    expect(props.onDetail).toHaveBeenCalled()
  })
})
