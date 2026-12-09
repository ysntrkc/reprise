import { render, screen } from '@testing-library/react'
import { MemoryRouter, useParams } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import { AuthenticatedRoutes } from './App'

vi.mock('./routes/SymptomDiaryPage', () => ({
  default: () => <h1>Symptom diary screen</h1>,
}))
vi.mock('./routes/SymptomEditorPage', () => ({
  default: () => {
    const { id } = useParams()
    return <h1>{id === undefined ? 'Add symptom' : 'Edit symptom'}</h1>
  },
}))
vi.mock('./routes/StatsExercisePage', () => ({
  default: () => {
    const { exerciseId } = useParams()
    return <h1>Exercise stats {exerciseId}</h1>
  },
}))

describe('symptom routing', () => {
  it('should_renderTheDiaryInsteadOfExerciseStats_when_openingSymptomsPath', () => {
    // Given/When
    render(
      <MemoryRouter initialEntries={['/stats/symptoms']}>
        <AuthenticatedRoutes />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByRole('heading', { name: 'Symptom diary screen' })).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: 'Exercise stats symptoms' }),
    ).not.toBeInTheDocument()
  })

  it('should_renderTheDiaryInsteadOfExerciseStats_when_openingSymptomsPathWithSlash', () => {
    // Given/When
    render(
      <MemoryRouter initialEntries={['/stats/symptoms/']}>
        <AuthenticatedRoutes />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByRole('heading', { name: 'Symptom diary screen' })).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: 'Exercise stats symptoms' }),
    ).not.toBeInTheDocument()
  })

  it('should_renderAddSymptomHeading_when_openingNew', () => {
    // Given/When
    render(
      <MemoryRouter initialEntries={['/stats/symptoms/new']}>
        <AuthenticatedRoutes />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByRole('heading', { level: 1, name: 'Add symptom' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Edit symptom' })).not.toBeInTheDocument()
  })

  it('should_renderEditSymptomHeading_when_openingExistingId', () => {
    // Given/When
    render(
      <MemoryRouter initialEntries={['/stats/symptoms/entry-id']}>
        <AuthenticatedRoutes />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByRole('heading', { level: 1, name: 'Edit symptom' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Add symptom' })).not.toBeInTheDocument()
  })
})
