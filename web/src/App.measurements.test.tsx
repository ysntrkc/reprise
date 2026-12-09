import { render, screen } from '@testing-library/react'
import { MemoryRouter, useParams } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import { AuthenticatedRoutes } from './App'

vi.mock('./routes/MeasurementsPage', () => ({
  default: () => <h1>Measurements screen</h1>,
}))

vi.mock('./routes/StatsExercisePage', () => ({
  default: () => {
    const { exerciseId } = useParams()
    return <h1>{`Exercise stats ${exerciseId}`}</h1>
  },
}))

describe('measurement routing', () => {
  it('should_renderMeasurementsAndNotAnExerciseId_when_theStaticRouteIsFollowed', () => {
    // Given/When
    render(
      <MemoryRouter initialEntries={['/stats/measurements']}>
        <AuthenticatedRoutes />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByRole('heading', { name: 'Measurements screen' })).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: 'Exercise stats measurements' }),
    ).not.toBeInTheDocument()
  })
})
