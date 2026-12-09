import { render, screen } from '@testing-library/react'
import { afterEach } from 'vitest'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { NativeRackEntry, RackEntry } from '../../features/equipment/model'
import { setWeightUnit } from '../../theme/preferences'
import { labelInkFor, STANDARD_PLATES } from '../../theme/plates'
import PlateCalculator from './PlateCalculator'

/** A single-bar rack described with abundant counts of just the given denominations. */
const barbellRack = (sizes: number[]): RackEntry => ({
  kind: 'BARBELL',
  mode: 'COUNT',
  baseKg: 20,
  implementCount: 1,
  stepKg: null,
  minKg: null,
  maxKg: null,
  plates: sizes.map((sizeKg) => ({ sizeKg, count: 4 })),
  additions: [],
  exclusions: [],
})

/** Every standard denomination, generously stocked. */
const fullRack = (): RackEntry => barbellRack([25, 20, 15, 10, 5, 2.5, 1.25])

describe('PlateCalculator', () => {
  it('should_useTheChipChromeStyle_when_aNonStandardPlateIsLoaded', () => {
    render(<PlateCalculator targetKg={21} rack={barbellRack([0.5])} onPick={vi.fn()} />)
    const loaded = screen.getByRole('button', { name: 'Strip a 0.5 kg plate' }).firstElementChild
    expect(loaded).toHaveStyle({ backgroundColor: STANDARD_PLATES['1.25'], color: labelInkFor(STANDARD_PLATES['1.25']) })
    expect(screen.getByRole('button', { name: /Add a pair of 0.5 kg plates/ }).firstElementChild)
      .toHaveStyle({ backgroundColor: STANDARD_PLATES['1.25'], color: labelInkFor(STANDARD_PLATES['1.25']) })
  })

  it('should_showOnlyTheSizesTheGymHas_when_theRackIsDescribed', () => {
    // given: screen 07's tray, bounded by a described rack
    render(<PlateCalculator targetKg={82.5} rack={barbellRack([25, 20, 5])} onPick={vi.fn()} onClose={vi.fn()} />)

    // then
    expect(screen.getByRole('button', { name: /Add a pair of 25 kg plates/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Add a pair of 15 kg plates/ })).not.toBeInTheDocument()
  })

  it('should_stripALoadedPlate_when_itIsTapped', async () => {
    // given: "Tap a loaded plate to strip it."
    const onPick = vi.fn()
    render(<PlateCalculator targetKg={82.5} rack={fullRack()} onPick={onPick} onClose={vi.fn()} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /strip a 25 kg plate/i }))

    // then: 82.5 - 2 x 25 = 32.5
    expect(onPick).toHaveBeenCalledWith(32.5)
  })

  it('should_addAPairOfThatPlate_when_aTrayDenominationIsTapped', async () => {
    // given: R22 — tap-to-add is the same handler as strip, opposite sign. Bar alone (20 kg,
    // matching the rack's baseKg) so nothing is loaded yet.
    const onPick = vi.fn()
    render(<PlateCalculator targetKg={20} rack={barbellRack([25, 20, 5])} onPick={onPick} onClose={vi.fn()} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /Add a pair of 20 kg plates/ }))

    // then: 20 + 2 x 20 = 60
    expect(onPick).toHaveBeenCalledWith(60)
  })

  it('should_offerTheFullStandardTray_when_thePlaceIsInferred', () => {
    // given: no described rack — R20's fallback, `unlimited(DEFAULT_PLATES)`, not the brief's
    // superseded "99 each"
    render(<PlateCalculator targetKg={100} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: every DEFAULT_PLATES denomination is offered, including one the barbellRack fixtures
    // above never carry
    expect(screen.getByRole('button', { name: /Add a pair of 15 kg plates/ })).toBeInTheDocument()
  })

  it('should_fallBackToTheFullTray_when_theRacksInventoryWorksOutEmpty', () => {
    // given: R20 — a RANGE dumbbell entry has no plate concept at all, so perEndInventory is empty
    const rangeRack: RackEntry = {
      kind: 'DUMBBELL', mode: 'RANGE', baseKg: 16, implementCount: 1,
      stepKg: 2, minKg: 16, maxKg: 20, plates: [], additions: [], exclusions: [],
    }

    // when
    render(<PlateCalculator targetKg={100} rack={rangeRack} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: falls back to the full standard tray rather than offering nothing
    expect(screen.getByRole('button', { name: /Add a pair of 15 kg plates/ })).toBeInTheDocument()
  })

  it('should_useTheRacksBar_when_itNamesExactlyOneBarbell', () => {
    // given: R19 — implementCount 1 and a positive baseKg names the bar unambiguously
    render(<PlateCalculator targetKg={82.5} rack={barbellRack([25, 20, 5])} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: a static label, no selector to second-guess the one bar the place has
    expect(screen.getByRole('heading', { name: 'Load the bar · 20 kg bar' })).toBeInTheDocument()
    expect(screen.queryByLabelText('Bar')).not.toBeInTheDocument()
  })

  it('should_keepTheBarSelector_when_theRackIsADumbbellPair', () => {
    // given: R19 — implementCount 2 is a dumbbell pair, never a bar
    const pairRack: RackEntry = {
      kind: 'DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2,
      stepKg: null, minKg: null, maxKg: null,
      plates: [{ sizeKg: 5, count: 8 }], additions: [], exclusions: [],
    }

    // when
    render(<PlateCalculator targetKg={50} rack={pairRack} onPick={vi.fn()} onClose={vi.fn()} />)

    // then
    expect(screen.getByLabelText('Bar')).toBeInTheDocument()
  })

  it('should_keepTheBarSelector_when_thereIsNoRack', () => {
    // given: an inferred place — nothing names a bar
    render(<PlateCalculator targetKg={50} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // then
    expect(screen.getByLabelText('Bar')).toBeInTheDocument()
  })

  it('should_colourEachPlateFromTheActiveThemePreset_when_itsSizeIsOnTheStandardScale', () => {
    // given: R17 — the default "iron" preset's STANDARD_PLATES, the first consumer of that scale
    render(<PlateCalculator targetKg={82.5} rack={fullRack()} onPick={vi.fn()} onClose={vi.fn()} />)

    // then
    const strip25 = screen.getByRole('button', { name: /strip a 25 kg plate/i })
    expect(strip25.firstElementChild).toHaveStyle({ backgroundColor: STANDARD_PLATES['25'] })
  })

  it('should_fallBackToTheChipChromeFill_when_thePlateSizeIsOffTheStandardScale', () => {
    // given: a microplate size the theme scale does not define
    const microRack: RackEntry = {
      kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
      stepKg: null, minKg: null, maxKg: null,
      plates: [{ sizeKg: 0.5, count: 4 }], additions: [], exclusions: [],
    }

    // when
    render(<PlateCalculator targetKg={21} rack={microRack} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: loaded plates use the same chrome fill as the tray's PlateChip
    const strip = screen.getByRole('button', { name: /strip a 0\.5 kg plate/i })
    expect(strip.firstElementChild).toHaveStyle({ backgroundColor: STANDARD_PLATES['1.25'] })
  })

  it('should_freezeTheTrayAndTheLoadedPlates_when_readOnly', async () => {
    // given: R21 — the Task 11 regression, applied here: a completed set's weight stays frozen
    const onPick = vi.fn()
    render(
      <PlateCalculator targetKg={82.5} rack={fullRack()} onPick={onPick} onClose={vi.fn()} readOnly />,
    )

    // then
    expect(screen.getByRole('button', { name: /Add a pair of 25 kg plates/ })).toBeDisabled()
    expect(screen.getByRole('button', { name: /strip a 25 kg plate/i })).toBeDisabled()

    // when
    await userEvent.click(screen.getByRole('button', { name: /strip a 25 kg plate/i }))

    // then
    expect(onPick).not.toHaveBeenCalled()
  })

  it('should_stillAllowClosing_when_readOnly', async () => {
    // given: readOnly freezes the tray, not the panel's own Close affordance
    const onClose = vi.fn()
    render(<PlateCalculator targetKg={82.5} rack={fullRack()} onPick={vi.fn()} onClose={onClose} readOnly />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /close/i }))

    // then
    expect(onClose).toHaveBeenCalled()
  })

  it('should_showThePlatesPerSide_when_theTargetIsMakeable', () => {
    // given: a target of 100 kg on the default 20 kg bar — 25 kg then 15 kg per side
    render(<PlateCalculator targetKg={100} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: assert the exact tally text, not a bare number — "15" alone also matches the tray's
    // own "15" add button
    expect(screen.getByRole('button', { name: 'Strip a 25 kg plate' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Strip a 15 kg plate' })).toBeInTheDocument()
  })

  it('should_drawEveryPlateAndShowRemainingPairs_when_loaded', () => {
    render(<PlateCalculator targetKg={120} rack={fullRack()} onPick={vi.fn()} />)
    expect(screen.getAllByRole('button', { name: 'Strip a 25 kg plate' })).toHaveLength(2)
    expect(screen.getByText('50 kg per side')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Add a pair of 25 kg plates, 0 left' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Add a pair of 10 kg plates, 2 left' })).toBeEnabled()
  })

  it('should_sayWhatCannotBeMade_when_theTargetIsNotReachable', () => {
    // given: a target of 61 kg, one kg past what the default plates can reach on a 20 kg bar
    render(<PlateCalculator targetKg={61} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: shown, never rounded away — the user would otherwise load 60 while the screen says 61
    expect(screen.getByText('1 kg short. No plate here makes it up, so the bar holds 60 kg.')).toBeInTheDocument()
  })

  it('should_recalculate_when_theBarIsChanged', async () => {
    // given: no rack, so the bar selector stays live
    render(<PlateCalculator targetKg={50} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // when a 15 kg bar is chosen: 17.5 a side rather than 15
    await userEvent.selectOptions(screen.getByLabelText('Bar'), '15')

    // then
    expect(screen.getByRole('button', { name: 'Strip a 15 kg plate' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Strip a 2.5 kg plate' })).toBeInTheDocument()
  })

  it('should_sayTheBarIsAlreadyHeavier_when_theTargetIsBelowIt', () => {
    // given: a target of 15 kg, lighter than the default 20 kg bar alone
    render(<PlateCalculator targetKg={15} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // then
    expect(screen.getByText(/bar alone is heavier/i)).toBeInTheDocument()
  })

  // --- Fix round 1 -----------------------------------------------------------------------------

  it('should_stayExactAcrossRepeatedTaps_when_thePlateSizeIsNotABinaryFraction', async () => {
    // given: fix round 1, #1 (CRITICAL) — 0.1 kg is not an exact binary fraction. Three additions
    // of 2 x 0.1 kg done at the kg level drift to 20.599999999999998 (verified in node); each tap's
    // result becomes the parent's `targetKg` on the next render, so the drift compounds.
    const microRack: RackEntry = {
      kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
      stepKg: null, minKg: null, maxKg: null,
      plates: [{ sizeKg: 0.1, count: 8 }], additions: [], exclusions: [],
    }
    let targetKg = 20
    const onPick = vi.fn((next: number) => { targetKg = next })
    const { rerender } = render(
      <PlateCalculator targetKg={targetKg} rack={microRack} onPick={onPick} onClose={vi.fn()} />,
    )

    // when: three taps, each re-rendered with the previous result as the new target — the way
    // SetRow actually drives this component
    for (let tap = 0; tap < 3; tap += 1) {
      await userEvent.click(screen.getByRole('button', { name: /Add a pair of 0.1 kg plates/ }))
      rerender(<PlateCalculator targetKg={targetKg} rack={microRack} onPick={onPick} onClose={vi.fn()} />)
    }

    // then: exactly 20.6, not 20.599999999999998
    expect(targetKg).toBe(20.6)
  })

  it('should_offerAnEmptyTray_when_theRackDescribesPlatesThatAllFloorToZeroPerEnd', () => {
    // given: fix round 1, #2 (IMPORTANT) — one unpaired 25 kg plate: floor(1 / 2) = 0 per end.
    // The rack DID describe an inventory, so the fallback must not kick in — the truth is an empty
    // tray, not the full standard one.
    const unpaired: RackEntry = {
      kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
      stepKg: null, minKg: null, maxKg: null,
      plates: [{ sizeKg: 25, count: 1 }], additions: [], exclusions: [],
    }

    // when
    render(<PlateCalculator targetKg={70} rack={unpaired} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: not the described 25 (there isn't a loadable pair of it), and not the fallback's 15
    // either — the tray is empty, not "standard"
    expect(screen.queryByRole('button', { name: /Add a pair of 25 kg plates/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Add a pair of 15 kg plates/ })).not.toBeInTheDocument()
  })

  it('should_stillFallBack_when_theRackNeverDescribedAnyPlatesAtAll', () => {
    // given: fix round 1, #2 — the actual Plentiful/Range/fixed-machine case: `plates` itself is
    // empty, never populated, as opposed to #2's rack which described one real (if unpairable) plate
    const rangeRack: RackEntry = {
      kind: 'DUMBBELL', mode: 'RANGE', baseKg: 16, implementCount: 1,
      stepKg: 2, minKg: 16, maxKg: 20, plates: [], additions: [], exclusions: [],
    }

    // when
    render(<PlateCalculator targetKg={100} rack={rangeRack} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: the fallback still applies here
    expect(screen.getByRole('button', { name: /Add a pair of 15 kg plates/ })).toBeInTheDocument()
  })

  it('should_disableATrayCellThatIsAlreadyFullyLoaded_when_itsInventoryIsExhausted', async () => {
    // given: fix round 1, #3 (IMPORTANT) — one pair of 25s (per-end count 1), already used to load
    // 70 kg on the rack's own 20 kg bar. Tapping "25" again would write 120 kg, a weight this rack
    // cannot actually build.
    const onePair: RackEntry = {
      kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
      stepKg: null, minKg: null, maxKg: null,
      plates: [{ sizeKg: 25, count: 2 }], additions: [], exclusions: [],
    }
    const onPick = vi.fn()
    render(<PlateCalculator targetKg={70} rack={onePair} onPick={onPick} onClose={vi.fn()} />)

    // then
    const trayButton = screen.getByRole('button', { name: /Add a pair of 25 kg plates/ })
    expect(trayButton).toBeDisabled()

    // when
    await userEvent.click(trayButton)

    // then
    expect(onPick).not.toHaveBeenCalled()
  })

  it('should_neverExhaustATrayCell_when_thePlaceIsInferred', () => {
    // given: fix round 1, #3 — the `unlimited` fallback must be unaffected by the exhaustion check
    render(<PlateCalculator targetKg={100} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // then: 25 kg is already loaded once (100 kg target, default 20 kg bar -> 25 + 15 a side) and
    // still tappable
    expect(screen.getByRole('button', { name: /Add a pair of 25 kg plates/ })).not.toBeDisabled()
  })

  it('should_printNoCount_when_theTrayIsUnlimited', () => {
    // Given the inferred place: every size is available in any quantity.
    render(<PlateCalculator targetKg={100} rack={null} onPick={vi.fn()} onClose={vi.fn()} />)

    // Then the accessible name is exact, with no count suffix, and no "left" text is drawn.
    expect(screen.getByRole('button', { name: 'Add a pair of 25 kg plates' })).toBeInTheDocument()
    expect(screen.queryByText(/left/)).not.toBeInTheDocument()
  })

  it('should_pickAStorableLoad_when_thePlatesAreInPounds', async () => {
    // Given: pound plates entered in kg; 20 kg bar alone, then a loaded 22.27
    const onPick = vi.fn()
    const { unmount } = render(
      <PlateCalculator targetKg={20} rack={barbellRack([1.134])} onPick={onPick} onClose={vi.fn()} />,
    )

    // When
    await userEvent.click(screen.getByRole('button', { name: /Add a pair of 1.134 kg plates/ }))

    // Then: 20 + 2 x 1.134 = 22.268, stored as 22.27
    expect(onPick).toHaveBeenLastCalledWith(22.27)
    unmount()

    // Given: 22.27 is loaded with one 1.134 a side and 2 g left over
    render(<PlateCalculator targetKg={22.27} rack={barbellRack([1.134])} onPick={onPick} onClose={vi.fn()} />)

    // When
    await userEvent.click(screen.getByRole('button', { name: /strip a 1.134 kg plate/i }))

    // Then: 22.27 - 2.268 = 20.002, stored as 20
    expect(onPick).toHaveBeenLastCalledWith(20)
  })

  it('should_notCompoundRounding_when_addingPoundPlatesRepeatedly', async () => {
    // Given: 0.567 kg plates on a 20 kg bar
    const onPick = vi.fn()
    const rack = barbellRack([0.567])
    const first = render(<PlateCalculator targetKg={20} rack={rack} onPick={onPick} onClose={vi.fn()} />)

    // When: Add from the bare bar
    await userEvent.click(screen.getByRole('button', { name: /Add a pair of 0.567 kg plates/ }))

    // Then: 20 + 2 x 0.567 = 21.134, stored as 21.13
    expect(onPick).toHaveBeenLastCalledWith(21.13)
    first.unmount()

    // Given: the calculator re-read at the stored 21.13
    const second = render(<PlateCalculator targetKg={21.13} rack={rack} onPick={onPick} onClose={vi.fn()} />)

    // Then: the plate is still shown loaded, with no remainder or warning
    expect(screen.getByRole('button', { name: /strip a 0.567 kg plate/i })).toBeInTheDocument()
    expect(screen.queryByText(/short/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/heavier/i)).not.toBeInTheDocument()

    // When: Strip, then Add again from 21.13
    await userEvent.click(screen.getByRole('button', { name: /strip a 0.567 kg plate/i }))
    expect(onPick).toHaveBeenLastCalledWith(20)
    await userEvent.click(screen.getByRole('button', { name: /Add a pair of 0.567 kg plates/ }))

    // Then: 20 + 4 x 0.567 = 22.268 -> 22.27, not 22.26 from 21.13 + 1.134
    expect(onPick).toHaveBeenLastCalledWith(22.27)
    second.unmount()
  })

  describe('native pound rack', () => {
    const lbRack = (plates: { size: number; count: number }[]): NativeRackEntry => ({
      kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
      step: null, min: null, max: null, plates, additions: [], exclusions: [],
    })
    afterEach(() => localStorage.clear())

    it('should_labelTheBarAndPlatesInPounds_when_kgAccountUsesAPoundRack', () => {
      render(<PlateCalculator targetKg={61.23} rack={lbRack([{ size: 45, count: 8 }, { size: 25, count: 4 }])} onPick={vi.fn()} />)
      expect(screen.getByRole('heading', { name: 'Load the bar · 45 lb bar' })).toBeInTheDocument()
      expect(screen.getByText('45 lb per side')).toBeInTheDocument()
      const plate = screen.getByRole('button', { name: 'Strip a 45 lb plate' })
      expect(plate.firstElementChild).toHaveClass('bg-raise', 'text-ink')
      expect(plate.firstElementChild!.getAttribute('style') ?? '').not.toMatch(/background-color/)
      expect(screen.getByRole('button', { name: 'Add a pair of 25 lb plates, 2 left' })).toBeEnabled()
      expect(screen.queryByLabelText('Bar')).not.toBeInTheDocument()
    })

    it('should_useTheChosenPoundBar_when_theRackFixesNoBar', async () => {
      // Given: a pound rack with no bar weight, so the bar selector is offered in pounds
      const user = userEvent.setup()
      render(<PlateCalculator targetKg={61.23} rack={{ ...lbRack([{ size: 45, count: 8 }]), base: 0 }} onPick={vi.fn()} />)
      const select = screen.getByLabelText<HTMLSelectElement>('Bar')
      expect(select.value).toBe('45')
      // When
      await user.selectOptions(select, '35')
      // Then: the bar actually changes, not only the control
      expect(screen.getByRole('heading', { name: 'Load the bar · 35 lb bar' })).toBeInTheDocument()
    })

    it('should_keepKgHardwareInKgWithColour_when_poundAccountUsesAKgRack', () => {
      setWeightUnit('lb')
      render(<PlateCalculator targetKg={82.5} rack={fullRack()} onPick={vi.fn()} />)
      expect(screen.getByRole('heading', { name: 'Load the bar · 20 kg bar' })).toBeInTheDocument()
      expect(screen.getByText('31.25 kg per side')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'Strip a 25 kg plate' }).firstElementChild)
        .toHaveStyle({ backgroundColor: STANDARD_PLATES['25'] })
    })

    it('should_reachExactly135Then225Then315_when_addingFortyFivePoundPairs', async () => {
      const rack = lbRack([{ size: 45, count: 8 }])
      let targetKg = 20.41
      const onPick = vi.fn((next: number) => { targetKg = next })
      const view = render(<PlateCalculator targetKg={targetKg} rack={rack} onPick={onPick} />)
      const seen: number[] = []
      for (let tap = 0; tap < 3; tap += 1) {
        await userEvent.click(screen.getByRole('button', { name: /Add a pair of 45 lb plates/ }))
        seen.push(targetKg)
        view.rerender(<PlateCalculator targetKg={targetKg} rack={rack} onPick={onPick} />)
      }
      expect(seen).toEqual([61.23, 102.06, 142.88])
      await userEvent.click(screen.getAllByRole('button', { name: 'Strip a 45 lb plate' })[0]!)
      expect(onPick).toHaveBeenLastCalledWith(102.06)
    })

    it('should_showARealPoundRemainder_when_countRunsOut', () => {
      render(<PlateCalculator targetKg={90.72} rack={lbRack([{ size: 45, count: 2 }])} onPick={vi.fn()} />)
      expect(screen.getByText('65 lb short. No plate here makes it up, so the bar holds 135 lb.')).toBeInTheDocument()
    })

    it('should_labelOnePointTwoFiveExactly_when_aMicroPoundPlateIsInTheTray', () => {
      render(<PlateCalculator targetKg={20.41} rack={lbRack([{ size: 1.25, count: 2 }])} onPick={vi.fn()} />)
      expect(screen.getByRole('button', { name: 'Add a pair of 1.25 lb plates, 1 left' })).toBeInTheDocument()
    })

    it('should_freezeEdits_when_readOnlyOnAPoundRack', () => {
      render(<PlateCalculator targetKg={61.23} rack={lbRack([{ size: 45, count: 8 }])} onPick={vi.fn()} readOnly />)
      expect(screen.getByRole('button', { name: 'Strip a 45 lb plate' })).toBeDisabled()
      expect(screen.getByRole('button', { name: /Add a pair of 45 lb plates/ })).toBeDisabled()
    })

    it('should_sayTheBarIsHeavierInPounds_when_targetBelowThePoundBar', () => {
      render(<PlateCalculator targetKg={10} rack={lbRack([{ size: 45, count: 8 }])} onPick={vi.fn()} />)
      expect(screen.getByText(/bar alone is heavier/i)).toBeInTheDocument()
    })
  })

  describe('session weight domain', () => {
    // Fallback tray (no rack): a 9990 kg target loads about 200 plates a side.
    it('should_refuseAnAddedPair_when_theTotalWouldExceedTheSessionLimit', async () => {
      // Given: 9990 kg on the bar; a 25 kg pair would make 10040 kg, a 1.25 kg pair 9992.5 kg
      const onPick = vi.fn()
      render(<PlateCalculator targetKg={9990} rack={null} onPick={onPick} />)

      // Then: the refusal is text, the over-limit button is disabled and points at it
      const add25 = screen.getByRole('button', { name: /Add a pair of 25 kg plates/ })
      expect(add25).toBeDisabled()
      expect(screen.getByRole('status')).toHaveTextContent('over the 9999.99 kg session limit')
      expect(add25).toHaveAccessibleDescription(/session limit/)
      const add125 = screen.getByRole('button', { name: /Add a pair of 1.25 kg plates/ })
      expect(add125).toBeEnabled()
      await userEvent.click(add125)
      expect(onPick).toHaveBeenCalledWith(9992.5)
    })

    it('should_showNoRefusal_when_everyPairStaysInsideTheLimit', () => {
      render(<PlateCalculator targetKg={100} rack={null} onPick={vi.fn()} />)

      expect(screen.queryByRole('status')).not.toBeInTheDocument()
    })
  })
})
