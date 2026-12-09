import { render, screen } from '@testing-library/react'
import { MemoryRouter, useParams } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import { AuthenticatedRoutes } from './App'

vi.mock('./features/balance/BalancePage', () => ({ default: () => <h1>Balance screen</h1> }))
vi.mock('./routes/StatsExercisePage', () => ({
  default: () => {
    const { exerciseId } = useParams()
    return <h1>Exercise stats {exerciseId}</h1>
  },
}))

describe('balance routing', () => {
  it('should_renderBalanceInsteadOfExerciseStats_when_openingBalancePath', () => {
    // Given / When
    render(
      <MemoryRouter initialEntries={['/stats/balance']}>
        <AuthenticatedRoutes />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByRole('heading', { name: 'Balance screen' })).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: 'Exercise stats balance' }),
    ).not.toBeInTheDocument()
  })
})
