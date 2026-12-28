import { render, screen, within } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { UNITS_STORAGE_KEY } from '../../theme/preferences'
import type { StrengthAfterBreak } from './retention'
import StrengthAfterBreakCard from './StrengthAfterBreakCard'

const RANGE: StrengthAfterBreak = {
  kind: 'RANGE',
  daysOff: 28,
  lastTrained: '2026-11-20',
  recentBestKg: 126,
  recentBestOn: '2026-11-13',
  lowPercent: 90,
  highPercent: 100,
  lowKg: 113.4,
  highKg: 126,
}

afterEach(() => {
  localStorage.removeItem(UNITS_STORAGE_KEY)
})

describe('StrengthAfterBreakCard', () => {
  it('should_renderNothing_when_noClaimIsMade', () => {
    // Given / When
    const { container } = render(<StrengthAfterBreakCard estimate={{ kind: 'NONE' }} />)
    // Then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_showTheRangeTheBandAndTheRecentBest_when_theBreakIsInABand', () => {
    // Given / When
    render(<StrengthAfterBreakCard estimate={RANGE} />)
    // Then
    const card = screen.getByRole('region', { name: 'After time off' })
    expect(within(card).getByText('Last trained 20 Nov 2026 · 28 days ago')).toBeInTheDocument()
    expect(within(card).getByText('113.5–126 kg')).toBeInTheDocument()
    expect(within(card).getByText(/90–100 % of your recent best, 126 kg on 13 Nov 2026/)).toBeInTheDocument()
    expect(within(card).getByText("This doesn't change your suggested weights.")).toBeInTheDocument()
  })

  it('should_writeThePoundRange_when_theUserWeighsInPounds', () => {
    // Given
    localStorage.setItem(UNITS_STORAGE_KEY, 'lb')
    // When
    render(<StrengthAfterBreakCard estimate={RANGE} />)
    // Then
    expect(screen.getByText('250–278 lb')).toBeInTheDocument()
  })

  it('should_showNoNumber_when_theBreakIsLong', () => {
    // Given / When
    render(<StrengthAfterBreakCard estimate={{ kind: 'LONG_BREAK', daysOff: 199, lastTrained: '2026-06-02' }} />)
    // Then
    const card = screen.getByRole('region', { name: 'After time off' })
    expect(within(card).getByText('Long break')).toBeInTheDocument()
    expect(within(card).getByText(/Start light/)).toBeInTheDocument()
    expect(within(card).queryByText(/kg|lb/)).not.toBeInTheDocument()
  })
})
