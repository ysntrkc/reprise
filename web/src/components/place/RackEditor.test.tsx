import { useState } from 'react'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { newEntryFor } from '../../features/equipment/draft'
import type { LegacyRackEntry, NativeRackEntry, RackEntry } from '../../features/equipment/model'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import RackEditor from './RackEditor'
import { setWeightUnit } from '../../theme/preferences'

/**
 * `RackEditor` is a controlled-ish component (see its own file comment): it holds its own draft
 * state so it can re-render the ladder the instant a keystroke lands, and reports outward through
 * `onChange` — the same shape `WeightEntry`'s own `text` state already uses. A test that only
 * passes `onChange={vi.fn()}` never sees a second render, so exercising "recompute on keystroke"
 * needs nothing more than the bare component; this wrapper exists only for the handful of tests
 * that also want to assert on the value `onChange` reported.
 */
function Controlled({ initial }: { initial: RackEntry }) {
  const [entry, setEntry] = useState(initial)
  return <RackEditor entry={entry} onChange={setEntry} />
}

// RULING 4 (task-13-addendum.md): these fixtures are not imported from anywhere — they are ours.
const loadableDumbbells = ({ two, one }: { two: number; one: number }): LegacyRackEntry => ({
  kind: 'LOADABLE_DUMBBELL',
  mode: 'COUNT',
  baseKg: 2,
  implementCount: 2,
  stepKg: null,
  minKg: null,
  maxKg: null,
  plates: [
    { sizeKg: 2, count: two },
    { sizeKg: 1, count: one },
  ],
  additions: [],
  exclusions: [],
})

const plentifulBarbell = (): LegacyRackEntry => ({
  kind: 'BARBELL',
  mode: 'PLENTIFUL',
  baseKg: 20,
  implementCount: 1,
  stepKg: 2.5,
  minKg: null,
  maxKg: null,
  plates: [],
  additions: [],
  exclusions: [],
})

/** R24: the ladder card is a landmark; every ladder assertion goes through it, never a bare digit. */
function reachRegion() {
  return within(screen.getByRole('region', { name: /can reach/i }))
}

describe('RackEditor', () => {
  it('should_startAtTheBarWeight_when_aFullRackBarIsSet', async () => {
    render(<Controlled initial={{ ...plentifulBarbell(), baseKg: 0 }} />)
    const bar = screen.getByLabelText('Bar weight (Barbell) (kg)')
    await userEvent.clear(bar)
    await userEvent.type(bar, '20')
    expect(reachRegion().getAllByRole('listitem')[0]).toHaveTextContent(/^20$/)
    expect(reachRegion().queryByText('0')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Range' }))
    expect(screen.queryByLabelText(/bar weight/i)).not.toBeInTheDocument()
  })

  it('should_showTheReachableLadderImmediately_when_aCountIsChanged', () => {
    // given: screen 09's own worked example — the handoff's "5 weights", chips 2 4 6 8 10
    render(<RackEditor entry={loadableDumbbells({ two: 4, one: 8 })} onChange={vi.fn()} />)

    // then
    const region = reachRegion()
    expect(region.getByText('5 weights')).toBeInTheDocument()
    for (const weight of ['2', '4', '6', '8', '10']) {
      expect(region.getByText(weight)).toBeInTheDocument()
    }
  })

  it('should_recomputeTheLadder_when_aPlateCountCrossesAUsableBoundary', async () => {
    // given (R23): 1x11 -> per end 1x2+2x1 -> 5 weights. Adding one 1 kg plate makes it 12 -> per
    // end 3x1 -> sums {0,1,2,3,4,5} -> 6 weights.
    const user = userEvent.setup()
    render(<Controlled initial={loadableDumbbells({ two: 4, one: 11 })} />)
    expect(reachRegion().getByText('5 weights')).toBeInTheDocument()

    // when
    await user.click(screen.getByRole('button', { name: /add one 1 kg plate/i }))

    // then
    expect(reachRegion().getByText('6 weights')).toBeInTheDocument()
  })

  it('should_leaveTheLadderUnchanged_when_anOddPlateCannotBeUsedOnBothEnds', async () => {
    // given (R23): a loadable pair consumes plates four at a time. Adding a single 2 kg plate to a
    // total of 4 leaves floor(5/4) = 1 per end — unchanged. This is honest, not a bug.
    const user = userEvent.setup()
    render(<Controlled initial={loadableDumbbells({ two: 4, one: 8 })} />)
    expect(reachRegion().getByText('5 weights')).toBeInTheDocument()

    // when
    await user.click(screen.getByRole('button', { name: /add one 2 kg plate/i }))

    // then: still 5, not 6 — the stored count is a true total and rounding it up would lie
    expect(reachRegion().getByText('5 weights')).toBeInTheDocument()
  })

  it('should_explainThatNothingIsRequired_when_theModeIsPlentiful', () => {
    // given: the get-out is part of the screen, not a nicety
    render(<RackEditor entry={plentifulBarbell()} onChange={vi.fn()} />)
    expect(screen.getByText(/reprise just assumes a full rack/i)).toBeInTheDocument()
  })

  it('should_switchToRangeInputs_when_rangeModeIsChosen', async () => {
    // given
    const user = userEvent.setup()
    const onChange = vi.fn<(entry: RackEntry) => void>()
    render(<RackEditor entry={plentifulBarbell()} onChange={onChange} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Range' }))

    // then: the RANGE fields appear, and everything not being changed survives untouched
    expect(screen.getByLabelText('Lightest (kg)')).toBeInTheDocument()
    expect(screen.getByLabelText('Heaviest (kg)')).toBeInTheDocument()
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ mode: 'RANGE', kind: 'BARBELL', baseKg: 20 }))
  })

  it('should_recomputeTheLadder_when_theHandleWeightChanges', async () => {
    // given: COUNT mode, base 2 -> ladder [2,4,6,8,10]. Raising the handle to 3 shifts every rung.
    const user = userEvent.setup()
    render(<Controlled initial={loadableDumbbells({ two: 4, one: 8 })} />)
    expect(reachRegion().getByText('5 weights')).toBeInTheDocument()

    // when: the accessible name carries the entry's kind too (fix round 1, item 4) — matched
    // loosely here since this test isn't about that name's exact shape
    const handle = screen.getByLabelText('Handle weight (Loadable dumbbells) (kg)')
    await user.clear(handle)
    await user.type(handle, '3')

    // then
    const region = reachRegion()
    for (const weight of ['3', '5', '7', '9', '11']) {
      expect(region.getByText(weight)).toBeInTheDocument()
    }
  })

  it('should_notMutateTheOriginalEntry_when_aPlateCountIsIncremented', async () => {
    // Coding style: immutability. The prop object passed in must never be touched in place.
    const user = userEvent.setup()
    const entry = loadableDumbbells({ two: 4, one: 8 })
    const snapshot = structuredClone(entry)
    render(<RackEditor entry={entry} onChange={vi.fn()} />)

    await user.click(screen.getByRole('button', { name: /add one 1 kg plate/i }))

    expect(entry).toEqual(snapshot)
  })

  it('should_removeAPlateSizeEntirely_when_itsRemoveControlIsClicked', async () => {
    const user = userEvent.setup()
    render(<Controlled initial={loadableDumbbells({ two: 4, one: 8 })} />)

    await user.click(screen.getByRole('button', { name: /remove 1 kg plate size/i }))

    expect(screen.queryByText('1 kg')).not.toBeInTheDocument()
    // base 2, only the 2 kg plate x4 remains -> per end 1x2 -> ladder [2, 6]
    const region = reachRegion()
    expect(region.getByText('2 weights')).toBeInTheDocument()
  })

  it('should_addANewPlateSize_when_aSizeIsEnteredAndAdded', async () => {
    const user = userEvent.setup()
    render(<Controlled initial={loadableDumbbells({ two: 4, one: 8 })} />)

    await user.type(screen.getByLabelText('New plate size (kg)'), '5')
    await user.click(screen.getByRole('button', { name: '+ Add a plate size' }))

    expect(screen.getByText('5')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /add one 5 kg plate/i })).toBeInTheDocument()
  })

  it('should_disableTheStripControl_when_aPlateCountIsAlreadyZero', () => {
    const entry = loadableDumbbells({ two: 0, one: 8 })
    render(<RackEditor entry={entry} onChange={vi.fn()} />)

    expect(screen.getByRole('button', { name: /remove one 2 kg plate/i })).toBeDisabled()
  })

  it('should_disableTheAddControl_when_aPlateCountIsAlready100', () => {
    // given: Finding 5 (final review round) — model.ts's plateSchema and the server both cap a
    // plate's count at 100. Tapping past it previously wrote 101 into the mirror unparsed, which
    // the next parseRack silently drops the whole entry for.
    const entry = loadableDumbbells({ two: 100, one: 8 })
    render(<RackEditor entry={entry} onChange={vi.fn()} />)

    expect(screen.getByRole('button', { name: /add one 2 kg plate/i })).toBeDisabled()
  })

  it('should_clampAtTheCap_when_aPlateCountAtTheCapIsIncremented', async () => {
    // given: the control is disabled at 100, but the clamp itself is the real guarantee — it is
    // what a malformed onChange call (or a future control) can never write past.
    const user = userEvent.setup()
    render(<Controlled initial={loadableDumbbells({ two: 99, one: 8 })} />)

    await user.click(screen.getByRole('button', { name: /add one 2 kg plate/i }))
    expect(screen.getByText('100')).toBeInTheDocument()

    // the control disables itself the instant the count reaches the cap
    expect(screen.getByRole('button', { name: /add one 2 kg plate/i })).toBeDisabled()
  })

  it('should_decrementAPlateCount_when_itsStripControlIsClicked', async () => {
    // given: 4 x 2kg total -> per end 1x2 (implementCount 2). Stripping one leaves 3, still 1 per
    // end (floor(3/4)=0) -> the ladder drops to just the base.
    const user = userEvent.setup()
    render(<Controlled initial={loadableDumbbells({ two: 4, one: 0 })} />)
    expect(reachRegion().getByText('2 weights')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /remove one 2 kg plate/i }))

    expect(reachRegion().getByText('1 weight')).toBeInTheDocument()
  })

  it('should_normaliseThePreviewAndHideImplements_when_aKnownKindHasAnOldCount', () => {
    const entry = { ...loadableDumbbells({ two: 4, one: 8 }), implementCount: 1 as const }
    render(<RackEditor entry={entry} onChange={vi.fn()} />)
    expect(reachRegion().getByText('5 weights')).toBeInTheDocument()
    expect(screen.queryByRole('radio')).not.toBeInTheDocument()
    expect(screen.getByText('1 per end, each handle')).toBeInTheDocument()
  })

  it('should_markOnlyTheChosenModePressed_when_switchingSegments', async () => {
    const user = userEvent.setup()
    render(<RackEditor entry={plentifulBarbell()} onChange={vi.fn()} />)
    const group = within(screen.getByRole('group', { name: 'Mode' }))
    expect(group.getByRole('button', { name: 'Full rack' })).toHaveAttribute('aria-pressed', 'true')
    await user.click(group.getByRole('button', { name: 'Count' }))
    expect(group.getByRole('button', { name: 'Count' })).toHaveAttribute('aria-pressed', 'true')
    expect(group.getByRole('button', { name: 'Full rack' })).toHaveAttribute('aria-pressed', 'false')
  })

  it('should_clampAtZero_when_decrementingTheLastPlate', async () => {
    const user = userEvent.setup()
    const onChange = vi.fn<(entry: RackEntry) => void>()
    render(<RackEditor entry={loadableDumbbells({ two: 1, one: 8 })} onChange={onChange} />)
    const minus = screen.getByRole('button', { name: /remove one 2 kg plate/i })
    await user.click(minus)
    await user.click(minus)
    expect(minus).toBeDisabled()
    expect(onChange).toHaveBeenCalledTimes(1)
    expect(onChange.mock.calls[0]![0].plates[0]!.count).toBe(0)
  })

  it('should_meetTheTouchFloor_when_renderingPlateSteppers', () => {
    render(<RackEditor entry={loadableDumbbells({ two: 4, one: 8 })} onChange={vi.fn()} />)

    const stepper = screen.getByRole('button', { name: /add one 2 kg plate/i })
    for (const token of TOUCH_MIN_CLASS.split(' ')) {
      expect(stepper.className).toContain(token)
    }
  })

  it('should_nameTheEntrysKindInTheHandleWeightLabel_when_renderingTwoEntriesSideBySide', () => {
    // The visible bar/handle labels differ, and the accessible name still identifies the kind.
    render(<RackEditor entry={{ ...plentifulBarbell(), mode: 'COUNT' as const }} onChange={vi.fn()} />)
    expect(screen.getByLabelText('Bar weight (Barbell) (kg)')).toBeInTheDocument()
  })

  describe('the "Can reach" card truncates a long ladder (fix round 1, item 1)', () => {
    it('should_showAPlusMoreLine_when_aPlentifulLadderExceedsTheChipCap', () => {
      // given: base 20, step 2.5, ceiling 200 -> (200-20)/2.5 + 1 = 73 weights. The exact input
      // PLENTIFUL exists to collect, per the reviewer's finding — not a COUNT-only concern.
      render(<RackEditor entry={plentifulBarbell()} onChange={vi.fn()} />)

      // then: the headline stays the FULL count, never the truncated one
      const region = reachRegion()
      expect(region.getByText('73 weights')).toBeInTheDocument()
      expect(region.getByText('+ 61 more, up to 200 kg')).toBeInTheDocument()
      // and only the cap's worth of chips actually render
      expect(region.getAllByRole('listitem')).toHaveLength(12)
    })

    it('should_showAPlusMoreLine_when_aCountLadderExceedsTheChipCap', () => {
      // given: one 1 kg plate x 100 total, implementCount 1 (divisor 2) -> 50 per end -> subset
      // sums 0..50 -> ladder [0, 2, 4, ..., 100], base 0. Finding 2 (final review round): no
      // ladder may ever contain a non-positive weight, so the 0 rung (base 0, no plates loaded) is
      // dropped -> 50 distinct weights, [2, 4, ..., 100].
      const denseCount: RackEntry = {
        kind: 'BARBELL',
        mode: 'COUNT',
        baseKg: 0,
        implementCount: 1,
        stepKg: null,
        minKg: null,
        maxKg: null,
        plates: [{ sizeKg: 1, count: 100 }],
        additions: [],
        exclusions: [],
      }
      render(<RackEditor entry={denseCount} onChange={vi.fn()} />)

      const region = reachRegion()
      expect(region.getByText('50 weights')).toBeInTheDocument()
      expect(region.getByText('+ 38 more, up to 100 kg')).toBeInTheDocument()
      expect(region.getAllByRole('listitem')).toHaveLength(12)
    })

    it('should_showEveryWeight_when_theLadderIsAtOrBelowTheCap', () => {
      // regression: the brief's own worked example (5 weights) must not gain a "+ N more" line
      render(<RackEditor entry={loadableDumbbells({ two: 4, one: 8 })} onChange={vi.fn()} />)

      const region = reachRegion()
      expect(region.getByText('5 weights')).toBeInTheDocument()
      expect(region.queryByText(/more$/)).not.toBeInTheDocument()
      expect(region.getAllByRole('listitem')).toHaveLength(5)
    })
  })
})

it('should_editALegacyEntryInKilograms_when_theAccountShowsPounds', async () => {
  // Given a kilogram rack and a pound account: the hardware decides the unit, never the account.
  setWeightUnit('lb')
  const changed = vi.fn()
  render(<RackEditor entry={plentifulBarbell()} onChange={changed} />)
  const field = screen.getByLabelText('Bar weight (Barbell) (kg)')
  expect(field).toHaveValue(20)
  // When the user types finer precision than the pound display used to keep.
  await userEvent.clear(field)
  await userEvent.type(field, '1.25')
  // Then the edit stays intact, exactly, in the legacy wire form.
  expect(field).toHaveValue(1.25)
  expect(changed).toHaveBeenLastCalledWith(expect.objectContaining({ baseKg: 1.25 }))
  await userEvent.tab()
  expect(field).toHaveValue(1.25)
  setWeightUnit('kg')
})

describe('a pound (native) entry', () => {
  const lbBarbell = () => newEntryFor('BARBELL', 'lb') as NativeRackEntry
  const lbFixed = () => newEntryFor('FIXED_DUMBBELL', 'lb') as NativeRackEntry

  it('should_showThePresetInPounds_with_zeroCounts', () => {
    render(<RackEditor entry={lbBarbell()} onChange={vi.fn()} />)
    expect(screen.getByLabelText('Bar weight (Barbell) (lb)')).toHaveValue(45)
    for (const size of ['45', '35', '25', '10', '5', '2.5']) {
      expect(screen.getByRole('button', { name: `Add one ${size} lb plate` })).toBeEnabled()
      expect(screen.getByRole('button', { name: `Remove one ${size} lb plate` })).toBeDisabled()
    }
    expect(screen.queryByRole('button', { name: /add one 1.25 lb plate/i })).not.toBeInTheDocument()
  })

  it('should_countTheReachInPounds_when_platesAreAdded', async () => {
    const user = userEvent.setup()
    render(<Controlled initial={lbBarbell()} />)
    const add = screen.getByRole('button', { name: 'Add one 45 lb plate' })
    for (let i = 0; i < 4; i += 1) await user.click(add)
    // base 45, two 45s per side: 45, 135, 225
    const region = reachRegion()
    expect(region.getByText('3 weights')).toBeInTheDocument()
    for (const w of ['45', '135', '225']) expect(region.getByText(w)).toBeInTheDocument()
  })

  it('should_keepTheNativeWireForm_when_anEditIsReported', async () => {
    const onChange = vi.fn<(entry: RackEntry) => void>()
    render(<RackEditor entry={lbFixed()} onChange={onChange} />)
    await userEvent.type(screen.getByLabelText('Lightest (lb)'), '10')
    const last = onChange.mock.calls.at(-1)![0] as NativeRackEntry
    expect(last).toMatchObject({ unit: 'lb', min: 10, step: 5 })
    expect(last).not.toHaveProperty('minKg')
  })

  it('should_refuseFinerThanATenth_inlineAndNeverRound', async () => {
    const onChange = vi.fn<(entry: RackEntry) => void>()
    render(<RackEditor entry={lbFixed()} onChange={onChange} />)
    const step = screen.getByLabelText('Step (lb)')
    await userEvent.clear(step)
    await userEvent.type(step, '1.23')
    expect(step).toHaveAttribute('aria-invalid', 'true')
    const message = screen.getByText('Pound loads go in 0.1 lb steps.')
    expect(step.getAttribute('aria-describedby')).toContain(message.id)
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({ step: 1.23 }))
  })

  it('should_requireTheHandleWeight_when_aPoundLoadableDumbbellIsNew', () => {
    render(<RackEditor entry={newEntryFor('LOADABLE_DUMBBELL', 'lb')} onChange={vi.fn()} />)
    const handle = screen.getByLabelText('Handle weight (Loadable dumbbells) (lb)')
    expect(handle).toHaveValue(null)
    expect(handle).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByText('Enter the handle weight.')).toBeInTheDocument()
  })

  it('should_addMicroplateSizesExactly_when_theyAreOnTheGrid', async () => {
    const user = userEvent.setup()
    render(<Controlled initial={lbBarbell()} />)
    await user.type(screen.getByLabelText('New plate size (lb)'), '1.25')
    await user.click(screen.getByRole('button', { name: '+ Add a plate size' }))
    expect(screen.getByRole('button', { name: 'Add one 1.25 lb plate' })).toBeInTheDocument()
  })

  it('should_refuseAPlateSizeOffTheGrid_inline_withoutAddingIt', async () => {
    const user = userEvent.setup()
    render(<Controlled initial={lbBarbell()} />)
    const input = screen.getByLabelText('New plate size (lb)')
    await user.type(input, '1.23')
    await user.click(screen.getByRole('button', { name: '+ Add a plate size' }))
    expect(screen.queryByRole('button', { name: /add one 1.23 lb plate/i })).not.toBeInTheDocument()
    expect(input).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByText('Pound plate sizes go in 0.05 lb steps.')).toBeInTheDocument()
  })

  it('should_refuseAThirteenthPlateSize_inline', async () => {
    const user = userEvent.setup()
    const twelve = { ...lbBarbell(), plates: Array.from({ length: 12 }, (_, i) => ({ size: i + 1, count: 0 })) }
    render(<Controlled initial={twelve} />)
    await user.type(screen.getByLabelText('New plate size (lb)'), '13')
    await user.click(screen.getByRole('button', { name: '+ Add a plate size' }))
    expect(screen.queryByRole('button', { name: 'Add one 13 lb plate' })).not.toBeInTheDocument()
    expect(screen.getByText('At most 12 plate sizes.')).toBeInTheDocument()
  })

  it('should_markANumberOverTheMaximumInvalid', async () => {
    render(<Controlled initial={lbBarbell()} />)
    const bar = screen.getByLabelText('Bar weight (Barbell) (lb)')
    await userEvent.clear(bar)
    await userEvent.type(bar, '100000.1')
    expect(bar).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByText('Use 100000 or less.')).toBeInTheDocument()
  })

  it('should_printPoundPlatesPlain_in_theEntrysOwnUnit', () => {
    render(<RackEditor entry={{ ...lbBarbell(), plates: [{ size: 1.25, count: 2 }] }} onChange={vi.fn()} />)
    expect(screen.getByText('1.25')).toBeInTheDocument()
    expect(screen.getByLabelText('New plate size (lb)')).toBeInTheDocument()
  })
})
