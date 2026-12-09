import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { setWeightUnit } from '../../theme/preferences'
import { isPlateMass, labelInkFor } from '../../theme/plates'
import { PRESETS } from '../../theme/presets'
import { THEME_STORAGE_KEY } from '../../theme/apply'
import PlateChip from './PlateChip'

afterEach(() => { localStorage.removeItem(THEME_STORAGE_KEY); localStorage.clear() })

describe('PlateChip', () => {
  it('should_identifyOnlyTheCompetitionMasses_when_selectingColours', () => {
    for (const mass of ['25', '20', '15', '10', '5', '2.5', '1.25']) expect(isPlateMass(mass)).toBe(true)
    for (const mass of ['0.5', '1', '20.0', 'garbage']) expect(isPlateMass(mass)).toBe(false)
  })

  it('should_fillWithTheActivePresetsPlateColour_when_massIsStandard', () => {
    render(<PlateChip mass={20} />)
    const fill = PRESETS.night.plates['20']
    expect(screen.getByText('20')).toHaveStyle({ backgroundColor: fill, color: labelInkFor(fill) })
  })

  it('should_switchTheFill_when_okabeIsActive', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'okabe')
    render(<PlateChip mass={25} />)
    expect(screen.getByText('25')).toHaveStyle({ backgroundColor: PRESETS.okabe.plates['25'] })
    expect(PRESETS.okabe.plates['25']).not.toBe(PRESETS.night.plates['25'])
  })

  it('should_renderChrome_when_massIsNotStandard', () => {
    render(<PlateChip mass={0.5} />)
    expect(screen.getByText('0.5')).toHaveStyle({ backgroundColor: PRESETS.night.plates['1.25'] })
  })

  it('should_renderChrome_when_chromeIsSet', () => {
    render(<PlateChip mass={25} chrome />)
    expect(screen.getByText('25')).toHaveStyle({ backgroundColor: PRESETS.night.plates['1.25'] })
  })

  it('should_showTheCount_when_countIsGiven', () => {
    render(<PlateChip mass={10} count={2} />)
    expect(screen.getByText('×2').parentElement).toHaveTextContent('10×2')
  })

  it('should_ringTheChip_when_selected', () => {
    render(<PlateChip mass={10} selected />)
    expect(screen.getByText('10')).toHaveClass('ring-2', 'ring-accent')
  })

  it('should_keepCallerClasses_when_givenAClassName', () => {
    render(<PlateChip mass={10} className="mt-1" />)
    expect(screen.getByText('10')).toHaveClass('mt-1', 'rounded-plate', 'tabular-nums')
  })

  it('should_keepTheNativeMassAndNeverConvert_when_theAccountIsPounds', () => {
    setWeightUnit('lb')
    render(<PlateChip mass={20} />)
    expect(screen.getByText('20')).toHaveStyle({ backgroundColor: PRESETS.night.plates['20'] })
  })

  it('should_beNeutralAndNotRed_when_aTwentyFivePoundPlate', () => {
    render(<><PlateChip mass={25} unit="lb" /><PlateChip mass={25} /></>)
    const [lb, kg] = screen.getAllByText('25')
    expect(lb).toHaveClass('bg-raise', 'text-ink', 'border', 'border-line-strong')
    expect(lb!.getAttribute('style') ?? '').not.toMatch(/background/)
    expect(kg).toHaveStyle({ backgroundColor: PRESETS.night.plates['25'] })
  })

  it('should_printTheExactPoundLabel_when_theMassIsOnePointTwoFive', () => {
    render(<PlateChip mass={1.25} unit="lb" />)
    expect(screen.getByText('1.25')).toBeInTheDocument()
  })

  it('should_keepKgColoursInEveryTheme_when_unitIsKg', () => {
    for (const id of Object.keys(PRESETS)) {
      localStorage.setItem(THEME_STORAGE_KEY, id)
      const { unmount } = render(<PlateChip mass={25} />)
      expect(screen.getByText('25')).toHaveStyle({ backgroundColor: PRESETS[id as keyof typeof PRESETS].plates['25'] })
      unmount()
    }
  })
})
