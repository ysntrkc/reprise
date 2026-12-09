import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { Observed } from '../../features/equipment/inference'
import type { RackEntry } from '../../features/equipment/model'
import WeightEntry from './WeightEntry'
import { missingTodayFor } from '../../features/equipment/corrections'

// Final review round, item 1 — `observed` and `rack` describe the exercise's place, not any one
// set. `ExerciseCard` now resolves both once per exercise (via `useRack`) and hands them down as
// props, so this component itself touches neither Dexie nor a router any more: it only computes
// this row's own chips against this row's own `value`.
const props = {
  label: 'Weight (kg)', value: 22, sessionId: 'sess-1', observed: null, rack: null,
  readOnly: false, onChange: vi.fn(),
}

/** Enough history to clear `SESSION_FLOOR` (3), with a single logged weight of 20 kg. */
const observedWith20kg = (): Observed => ({
  weights: [20],
  smallestJumpKg: null,
  rangeKg: [20, 20],
  sessions: 3,
})

/** A described RANGE dumbbell rack from 16 to 20 kg in 2 kg steps. */
const describedRack = (): RackEntry => ({
  kind: 'dumbbell',
  mode: 'RANGE',
  baseKg: 16,
  implementCount: 1,
  stepKg: 2,
  minKg: 16,
  maxKg: 20,
  plates: [],
  additions: [],
  exclusions: [],
})

describe('WeightEntry', () => {
  it('should_acceptADecimalComma_when_theKeypadSendsOne', async () => {
    const onChange = vi.fn()
    render(<WeightEntry {...props} value={null} onChange={onChange} />)
    await userEvent.type(screen.getByLabelText('Weight (kg)'), '82,5')
    expect(onChange).toHaveBeenLastCalledWith(82.5)
    expect(screen.getByLabelText('Weight (kg)')).toHaveValue('82,5')
  })

  it('should_acceptATypedWeightOnNoLadder_when_theUserEntersOne', async () => {
    // given: "Type anything. A weight is never blocked for not being on file."
    const onChange = vi.fn()
    render(<WeightEntry {...props} value={null} onChange={onChange} />)

    // when
    await userEvent.type(screen.getByLabelText('Weight (kg)'), '47.5')

    // then
    expect(onChange).toHaveBeenLastCalledWith(47.5)
  })

  it('should_showNoChips_when_thereIsNotEnoughHistory', () => {
    // given: `observed` is null — below the floor
    render(<WeightEntry {...props} />)

    // then: the input is all there is. No chip row, and nothing that reads as history.
    expect(screen.queryByRole('button', { name: '20 kg' })).not.toBeInTheDocument()
    expect(screen.queryByText(/what you've used here/i)).not.toBeInTheDocument()
  })

  it('should_setTheWeight_when_aChipIsTapped', async () => {
    // given: 3 sessions at 20 kg clear the evidence floor, so the chip row renders a solid "20"
    // chip alongside the "22" the readout currently holds
    const onChange = vi.fn()
    render(<WeightEntry {...props} observed={observedWith20kg()} onChange={onChange} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: '20 kg' }))

    // then
    expect(onChange).toHaveBeenCalledWith(20)
  })

  // Important 2 — the earlier "never blocked" test exercised an entry with no rack at all
  // (`rack` was `null` for its whole run), so it could not catch a clamp gated on `rack != null`.
  // Passing a real, non-null `RackEntry` prop whose ladder does NOT contain the typed value keeps
  // `rack` real throughout the keystrokes.
  it('should_acceptATypedWeightNotOnTheDescribedRack_when_theUserEntersOne', async () => {
    // given: a described 16–20 kg, 2 kg-step rack — 47.5 is nowhere on that ladder
    const onChange = vi.fn()
    render(<WeightEntry {...props} value={null} rack={describedRack()} onChange={onChange} />)

    // when
    await userEvent.type(screen.getByLabelText('Weight (kg)'), '47.5')

    // then: the rack bounds what is offered as a shortcut, never what is typed
    expect(onChange).toHaveBeenLastCalledWith(47.5)
  })

  // Important 1 — before this fix, WeightEntry had no `readOnly` state at all: a completed set's
  // weight stayed editable by typing and by tapping a chip while `reps` beside it was frozen.
  it('should_disableTypingAndChips_when_theSetIsReadOnly', async () => {
    // given: enough history to clear the evidence floor, so there is a chip to try tapping
    const onChange = vi.fn()
    render(
      <WeightEntry
        {...props}
        readOnly
        observed={observedWith20kg()}
        rack={describedRack()}
        onChange={onChange}
      />,
    )

    // then: the box itself is frozen, same as every other field in a completed SetRow
    expect(screen.getByLabelText('Weight (kg)')).toBeDisabled()

    // when: a chip tap must not be able to change a completed set's weight
    const chip = screen.getByRole('button', { name: '20 kg' })
    expect(chip).toBeDisabled()
    await userEvent.click(chip)

    // then
    expect(onChange).not.toHaveBeenCalled()
  })
})

describe('WeightEntry corrections and chip styles', () => {
  const history: Observed = { weights: [18, 20], smallestJumpKg: 2, rangeKg: [18, 20], sessions: 3 }
  const rack = { ...describedRack(), maxKg: 26 }

  beforeEach(() => {
    localStorage.clear()
    // jsdom has no PointerEvent; MouseEvent supplies the pointer coordinates under test.
    vi.stubGlobal('PointerEvent', MouseEvent)
  })
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals() })

  it('should_renderFourStatesAndKey_when_historyAndRackOfferThem', () => {
    render(<WeightEntry {...props} value={20} observed={history} rack={rack} />)
    expect(screen.getByRole('button', { name: '18 kg' })).toHaveClass('bg-surface', 'border-line')
    expect(screen.getByRole('button', { name: '20 kg' })).toHaveClass('bg-accent-tint', 'border-accent')
    expect(screen.getByRole('button', { name: '22 kg' })).toHaveClass('border-dashed', 'border-ink-mute')
    expect(screen.getByRole('button', { name: '24 kg' })).toHaveClass('border-line-strong', 'text-ink-dim')
    for (const label of ['Lifted here', 'Next jump', 'Rack can load']) expect(screen.getByText(label)).toBeInTheDocument()
  })

  it('should_hideWithoutPickingAndRestoreAll_when_longPressAndDeleteAreUsed', async () => {
    vi.useFakeTimers()
    const onChange = vi.fn()
    render(<WeightEntry {...props} value={20} observed={history} rack={rack} onChange={onChange} />)
    const current = screen.getByRole('button', { name: '20 kg' })
    fireEvent.pointerDown(current, { clientX: 0, clientY: 0 })
    await act(() => vi.advanceTimersByTime(499))
    expect(current).toBeInTheDocument()
    await act(() => vi.advanceTimersByTime(1))
    fireEvent.pointerUp(current)
    fireEvent.click(current)
    expect(screen.getByRole('button', { name: '20 kg' })).toHaveClass('bg-accent-tint', 'border-accent')
    const next = screen.getByRole('button', { name: '22 kg' })
    next.focus()
    fireEvent.keyDown(next, { key: 'Delete' })
    expect(screen.queryByRole('button', { name: '22 kg' })).not.toBeInTheDocument()
    expect(screen.getByText('Hidden today: 20 kg, 22 kg')).toBeInTheDocument()
    expect(onChange).not.toHaveBeenCalled()
    // A later keyboard click on another chip remains usable after the long press.
    fireEvent.click(screen.getByRole('button', { name: '18 kg' }))
    expect(onChange).toHaveBeenCalledWith(18)
    fireEvent.click(screen.getByRole('button', { name: 'Show again' }))
    expect(screen.getByRole('button', { name: '20 kg' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '22 kg' })).toBeInTheDocument()
    expect(screen.queryByText(/Hidden today/)).not.toBeInTheDocument()
  })

  it.each(['pointerUp', 'pointerLeave', 'pointerCancel', 'pointerMove'])('should_cancelLongPress_when_%sOccurs', async (event) => {
    vi.useFakeTimers()
    render(<WeightEntry {...props} observed={history} rack={rack} />)
    const chip = screen.getByRole('button', { name: '18 kg' })
    fireEvent.pointerDown(chip, { clientX: 0, clientY: 0 })
    await act(() => vi.advanceTimersByTime(250))
    fireEvent[event as 'pointerUp'](chip, { clientX: 11, clientY: 0 })
    await act(() => vi.advanceTimersByTime(500))
    expect(screen.getByRole('button', { name: '18 kg' })).toBeInTheDocument()
    expect(missingTodayFor(localStorage, props.sessionId)).toEqual([])
  })

  it('should_hideChip_when_backspaceIsPressed', () => {
    render(<WeightEntry {...props} observed={history} rack={rack} />)
    fireEvent.keyDown(screen.getByRole('button', { name: '18 kg' }), { key: 'Backspace' })
    expect(screen.queryByRole('button', { name: '18 kg' })).not.toBeInTheDocument()
  })
})
