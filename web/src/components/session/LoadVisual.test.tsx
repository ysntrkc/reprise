import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { setWeightUnit } from '../../theme/preferences'
import { parseRack } from '../../features/equipment/model'
import type { RackEntry } from '../../features/equipment/model'
import LoadVisual from './LoadVisual'

const props = { equipment: 'barbell', weightKg: 82.5, bodyweight: false, kind: 'STRENGTH' as const, rack: null, perSide: false }

describe('LoadVisual', () => {
  it('should_showPerSidePlatesAndTextFigure_when_barbellHasWeight', () => {
    // Given / When
    const { container } = render(<LoadVisual {...props} />)
    // Then
    expect(screen.getByText('82.5 kg')).toBeInTheDocument()
    expect(screen.getByText('20 kg bar · per side 25 · 5 · 1.25')).toBeInTheDocument()
    expect(container.querySelector('[aria-hidden="true"]')).toBeInTheDocument()
  })
  it('should_useDescribedBarAndInventory_when_rackExists', () => {
    // Given / When
    const rack = parseRack([{ kind: 'BARBELL', mode: 'COUNT', baseKg: 15, implementCount: 1, plates: [{ sizeKg: 10, count: 2 }] }])[0]!
    render(<LoadVisual {...props} weightKg={55} rack={rack} />)
    // Then: one 10 per side, not two copied from total inventory
    expect(screen.getByText('15 kg bar · per side 10')).toBeInTheDocument()
    expect(screen.getByText(/20 kg short/)).toBeInTheDocument()
  })
  it('should_assumeTenKgBar_when_ezCurlBar', () => {
    // Given / When / Then
    render(<LoadVisual {...props} equipment="e-z curl bar" weightKg={20} />)
    expect(screen.getByText('10 kg bar · per side 5')).toBeInTheDocument()
  })
  it('should_showEachHandAndTotalInChrome_when_dumbbells', () => {
    // Given / When / Then
    render(<LoadVisual {...props} equipment="dumbbell" weightKg={20} perSide />)
    expect(screen.getByText('20 kg · each hand · 40 kg total')).toBeInTheDocument()
  })
  it('should_labelBothDumbbellsWithHalfTheWeight_when_theSetStoresTotal', () => {
    // Given / When
    render(<LoadVisual {...props} equipment="dumbbell" weightKg={40} />)

    // Then
    expect(screen.getByText('40 kg total · 20 kg each hand')).toBeInTheDocument()
    expect(screen.getAllByText('20')).toHaveLength(2)
  })

  it.each(['machine', 'cable'])('should_showFiveKgPinArithmetic_when_equipmentIs_%s', (equipment) => {
    // Given / When / Then
    render(<LoadVisual {...props} equipment={equipment} weightKg={62} />)
    expect(screen.getByText('pin at plate 12 of 15 · 5 kg plates')).toBeInTheDocument()
  })
  it('should_showBodyweightOrAddedLoadWithoutDrawing_when_bodyOnly', () => {
    // Given / When / Then
    const { container, rerender } = render(<LoadVisual {...props} equipment="body only" weightKg={0} bodyweight />)
    expect(screen.getByText('Bodyweight')).toBeInTheDocument()
    expect(container.querySelector('[aria-hidden]')).toBeNull()
    rerender(<LoadVisual {...props} equipment="bodyweight" weightKg={10} bodyweight />)
    expect(screen.getByText('+10 kg · added to bodyweight')).toBeInTheDocument()
  })
  it('should_showOnlyFigureOrHoldClock_when_unknownOrMissingLoad', () => {
    // Given / When / Then
    const { container, rerender } = render(<LoadVisual {...props} equipment={null} />)
    expect(screen.getByText('82.5 kg')).toBeInTheDocument()
    expect(container.querySelector('[aria-hidden]')).toBeNull()
    rerender(<LoadVisual {...props} weightKg={null} />)
    expect(screen.getByText('—')).toBeInTheDocument()
    expect(container.querySelector('[aria-hidden]')).toBeNull()
    rerender(<LoadVisual {...props} kind="HOLD" elapsedSeconds={65} />)
    expect(screen.getByText('1:05')).toBeInTheDocument()
  })

  describe('mixed units', () => {
    afterEach(() => localStorage.clear())
    const lbRack = () => parseRack([{ kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1, plates: [{ size: 45, count: 8 }, { size: 25, count: 4 }] }])[0]!

    it.each([
      [true, 20, '44.1 lb · each hand · 88.2 lb total'],
      [false, 40, '88.2 lb total · 44.1 lb each hand'],
    ])('should_usePoundsForDumbbells_when_perSideIs%s', (perSide, weightKg, caption) => {
      // Given
      setWeightUnit('lb')

      // When
      render(<LoadVisual {...props} equipment="dumbbell" weightKg={weightKg} perSide={perSide} />)

      // Then
      expect(screen.getByText(caption)).toBeInTheDocument()
      expect(screen.getAllByText('44.1')).toHaveLength(2)
    })

    it('should_showNativeBarAndPlatesWithRackFigure_when_kgAccountAndPoundRack', () => {
      const { container } = render(<LoadVisual {...props} weightKg={61.23} rack={lbRack()} />)
      expect(screen.getByText('61.23 kg')).toBeInTheDocument()
      expect(screen.getByText('135 lb')).toBeInTheDocument()
      expect(screen.getByText('45 lb bar · per side 45')).toBeInTheDocument()
      expect(container.querySelector('[aria-hidden="true"] span[class*="bg-raise"]')).toBeInTheDocument()
    })

    it('should_showKgHardwareWithRackFigure_when_poundAccountAndKgRack', () => {
      setWeightUnit('lb')
      const rack = parseRack([{ kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1, plates: [{ sizeKg: 20, count: 8 }] }])[0]!
      render(<LoadVisual {...props} weightKg={100} rack={rack} />)
      expect(screen.getByText('220.5 lb')).toBeInTheDocument()
      expect(screen.getByText('100 kg')).toBeInTheDocument()
      expect(screen.getByText('20 kg bar · per side 20 · 20')).toBeInTheDocument()
    })

    it('should_showOneFigure_when_unitsMatchOrNoRack', () => {
      render(<LoadVisual {...props} weightKg={82.5} rack={null} />)
      expect(screen.getAllByText(/82.5/)).toHaveLength(1)
    })

    it('should_speakPoundsInTheShortfall_when_poundRackRunsOut', () => {
      const rack = parseRack([{ kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1, plates: [{ size: 45, count: 2 }] }])[0]!
      render(<LoadVisual {...props} weightKg={90.72} rack={rack} />)
      expect(screen.getByText('65 lb short of the logged load.')).toBeInTheDocument()
    })

    it('should_keepTheEzBarAssumption_when_theDescribedBarbellIsAPoundRack', () => {
      // A BARBELL rack describes the Olympic bar, not the EZ bar: its 45 lb base is not this bar.
      render(<LoadVisual {...props} equipment="e-z curl bar" weightKg={20} rack={lbRack()} />)
      expect(screen.getByText('10 kg bar · per side 5')).toBeInTheDocument()
    })

    it('should_keepTheEzBarButUseTheRackPlates_when_theDescribedBarbellIsKg', () => {
      // Given: a 20 kg barbell rack; an EZ curl at 30 kg is 10 kg a side on the 10 kg EZ bar
      const kgRack = { kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1, stepKg: null, minKg: null, maxKg: null,
        plates: [{ sizeKg: 10, count: 4 }], additions: [], exclusions: [] } as RackEntry
      render(<LoadVisual {...props} equipment="e-z curl bar" weightKg={30} rack={kgRack} />)
      expect(screen.getByText('10 kg bar · per side 10')).toBeInTheDocument()
    })
  })
})

describe('LoadVisual with ambiguous racks', () => {
  it('should_drawNoBarOrPlates_when_rackSuggestionsAreOff', () => {
    render(<LoadVisual {...props} rackOff />)
    expect(screen.getByText('82.5 kg')).toBeInTheDocument()
    expect(screen.queryByText(/bar · per side/)).not.toBeInTheDocument()
  })
})
