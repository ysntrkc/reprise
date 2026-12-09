import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { BalanceState } from './useBalance'
import BalancePage from './BalancePage'

const state = vi.hoisted<{ value: BalanceState; spans: number[] }>(() => ({ value: { status: 'LOADING' }, spans: [] }))
vi.mock('./useBalance', () => ({
  useBalance: (span: number) => {
    state.spans.push(span)
    return state.value
  },
}))

const ready = (balance: Partial<Extract<BalanceState, { status: 'READY' }>['balance']>, lastPulledAt: string | null = null): BalanceState => ({
  status: 'READY',
  lastPulledAt,
  balance: { ranked: [], notTrained: [], unattributedSetsPerWeek: 0, sessionsCounted: 1, ...balance },
})
const page = () => render(<MemoryRouter><BalancePage /></MemoryRouter>)

beforeEach(() => {
  state.spans = []
  localStorage.clear()
})
afterEach(() => vi.restoreAllMocks())

describe('BalancePage', () => {
  it('should_showSkeleton_when_loading', () => {
    // Given
    state.value = { status: 'LOADING' }
    // When
    page()
    // Then
    expect(screen.getByLabelText('Loading balance')).toBeInTheDocument()
  })

  it('should_rankMusclesWithOneDecimal_when_ready', () => {
    // Given
    state.value = ready({ ranked: [{ muscle: 'chest', setsPerWeek: 12 }, { muscle: 'middle back', setsPerWeek: 4.25 }] })
    // When
    page()
    // Then
    const items = within(screen.getByRole('list', { name: 'Sets per week by muscle' })).getAllByRole('listitem')
    expect(items[0]).toHaveTextContent('Chest')
    expect(items[0]).toHaveTextContent('12.0')
    expect(items[1]).toHaveTextContent('Middle back')
    expect(items[1]).toHaveTextContent('4.3')
  })

  it('should_listNotTrainedMuscles_when_someHaveNoSets', () => {
    // Given
    state.value = ready({ ranked: [{ muscle: 'chest', setsPerWeek: 3 }], notTrained: ['calves', 'lower back'] })
    // When
    page()
    // Then
    const group = screen.getByRole('list', { name: 'Not trained' })
    expect(group).toHaveTextContent('Calves')
    expect(group).toHaveTextContent('Lower back')
  })

  it('should_showUnattributedLine_when_someSetsHaveNoMuscle', () => {
    // Given
    state.value = ready({ ranked: [{ muscle: 'chest', setsPerWeek: 3 }], unattributedSetsPerWeek: 2.5 })
    // When
    page()
    // Then
    expect(screen.getByText('2.5 sets per week not attributed to a muscle')).toBeInTheDocument()
  })

  it('should_hideUnattributedLine_when_everySetIsAttributed', () => {
    // Given
    state.value = ready({ ranked: [{ muscle: 'chest', setsPerWeek: 3 }] })
    // When
    page()
    // Then
    expect(screen.queryByText(/not attributed to a muscle/)).not.toBeInTheDocument()
  })

  it('should_showEmptyState_when_noSessionCounts', () => {
    // Given
    state.value = ready({ sessionsCounted: 0, notTrained: ['chest'] })
    // When
    page()
    // Then
    expect(screen.getByText('No completed sessions in this window')).toBeInTheDocument()
    expect(screen.queryByRole('list', { name: 'Not trained' })).not.toBeInTheDocument()
  })

  it('should_sayNotYetSynced_when_lastPulledAtIsNull', () => {
    // Given
    state.value = ready({}, null)
    // When
    page()
    // Then
    expect(screen.getByText("From this phone's data, not yet synced")).toBeInTheDocument()
  })

  it('should_showLastSynced_when_lastPulledAtIsSet', () => {
    // Given
    state.value = ready({}, '2026-09-29T08:00:00Z')
    // When
    page()
    // Then
    expect(screen.getByText(/^From this phone's data, last synced /)).toBeInTheDocument()
  })

  it('should_switchToFourWeekAverageAndRemember_when_twentyEightDaysChosen', async () => {
    // Given
    const user = userEvent.setup()
    state.value = ready({ ranked: [{ muscle: 'chest', setsPerWeek: 3 }] })
    page()
    expect(state.spans.at(-1)).toBe(7)
    expect(screen.getByText('Sets per week')).toBeInTheDocument()
    // When
    await user.click(screen.getByRole('button', { name: '28 days' }))
    // Then
    expect(state.spans.at(-1)).toBe(28)
    expect(screen.getByText('Four-week average, sets per week')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '28 days' })).toHaveAttribute('aria-pressed', 'true')
    expect(localStorage.getItem('reprise.balance.window')).toBe('28')
  })

  it('should_startOnTwentyEight_when_rememberedEarlier', () => {
    // Given
    localStorage.setItem('reprise.balance.window', '28')
    state.value = ready({})
    // When
    page()
    // Then
    expect(state.spans.at(-1)).toBe(28)
  })

  it('should_fallBackToSevenDays_when_localStorageThrows', async () => {
    // Given
    const user = userEvent.setup()
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('blocked') })
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('blocked') })
    state.value = ready({})
    // When
    page()
    await user.click(screen.getByRole('button', { name: '28 days' }))
    // Then
    expect(state.spans[0]).toBe(7)
    expect(state.spans.at(-1)).toBe(28)
  })

  it('should_labelNonCanonicalMuscle_when_ranked', () => {
    // Given
    state.value = ready({ ranked: [{ muscle: 'rotator cuff', setsPerWeek: 1 }] })
    // When
    page()
    // Then
    expect(screen.getByText('Rotator cuff')).toBeInTheDocument()
  })

  it('should_sizeBarsRelativeToTheTopMuscle_when_ranked', () => {
    // Given
    state.value = ready({ ranked: [{ muscle: 'chest', setsPerWeek: 10 }, { muscle: 'biceps', setsPerWeek: 5 }] })
    // When
    page()
    // Then
    const bars = screen.getAllByTestId('balance-bar')
    expect(bars[0]).toHaveStyle({ width: '100%' })
    expect(bars[1]).toHaveStyle({ width: '50%' })
  })
})

it('should_keepBarsNeutralAndNotTrainedTagsDashed_when_ready', () => {
  state.value = ready({ ranked: [{ muscle: 'chest', setsPerWeek: 10 }, { muscle: 'biceps', setsPerWeek: 5 }], notTrained: ['calves'] })
  page()
  const bars = screen.getAllByTestId('balance-bar')
  expect(bars[0]).toHaveClass('bg-ink')
  expect(bars[1]).toHaveClass('bg-ink-dim')
  expect(within(screen.getByRole('list', { name: 'Not trained' })).getByText('Calves')).toHaveClass('border-dashed')
})
