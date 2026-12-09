import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { CatalogueExercise } from '../../features/exercise/catalogue'
import { Attribution } from './Attribution'

const baseExercise: CatalogueExercise = {
  id: '018f0000-0000-7000-8000-000000000001',
  name: 'Couch Stretch',
  force: null,
  level: null,
  mechanic: null,
  equipment: null,
  category: null,
  primaryMuscles: [],
  secondaryMuscles: [],
  instructions: [],
  source: null,
  ownerId: null,
  defaultKind: 'STRENGTH',
  licenseCode: null,
  licenseAuthor: null,
  sourceUrl: null,
  imagePaths: [],
  version: 1,
}

const wger = (overrides: Partial<CatalogueExercise> = {}): CatalogueExercise => ({
  ...baseExercise,
  source: 'WGER',
  licenseCode: 'CC-BY-SA-4.0',
  licenseAuthor: 'deusinvictus',
  sourceUrl: 'https://wger.de/exercise/2525/view/',
  ...overrides,
})

describe('Attribution', () => {
  it('credits the source, licence and author with the change notice', () => {
    render(<Attribution exercise={wger()} />)
    expect(screen.getByRole('link', { name: 'wger.de' })).toHaveAttribute('href', 'https://wger.de/exercise/2525/view/')
    expect(screen.getByRole('link', { name: 'CC BY-SA 4.0' })).toHaveAttribute('href', 'https://creativecommons.org/licenses/by-sa/4.0/')
    expect(screen.getByText(/deusinvictus/)).toBeInTheDocument()
    expect(screen.getByText('Formatting converted to plain text.')).toBeInTheDocument()
  })

  it('names no author when upstream names nobody', () => {
    render(<Attribution exercise={wger({ licenseAuthor: null })} />)
    expect(screen.queryByText(/^By /)).not.toBeInTheDocument()
    expect(screen.queryByText(/contributors/i)).not.toBeInTheDocument()
  })

  it.each([
    ['CC-BY-SA-3.0', 'CC BY-SA 3.0', 'https://creativecommons.org/licenses/by-sa/3.0/'],
    ['CC0-1.0', 'CC0 1.0', 'https://creativecommons.org/publicdomain/zero/1.0/'],
  ])('links %s to its deed', (code, label, url) => {
    render(<Attribution exercise={wger({ licenseCode: code })} />)
    expect(screen.getByRole('link', { name: label })).toHaveAttribute('href', url)
  })

  it('should_linkTheCollectionAndUnlicense_when_theExerciseIsFromFreeExerciseDb', () => {
    // Given / When
    render(<Attribution exercise={{ ...baseExercise, source: 'FREE_EXERCISE_DB' }} />)

    // Then
    const collection = screen.getByRole('link', { name: 'free-exercise-db' })
    const unlicense = screen.getByRole('link', { name: 'Public domain (Unlicense)' })
    expect(collection).toHaveAttribute('href', 'https://github.com/yuhonas/free-exercise-db')
    expect(unlicense).toHaveAttribute('href', 'https://unlicense.org/')
    for (const link of [collection, unlicense]) {
      expect(link).toHaveAttribute('target', '_blank')
      expect(link).toHaveAttribute('rel', 'noreferrer')
      expect(link).toHaveClass('underline')
    }
    expect(collection.closest('p')).toHaveTextContent('From free-exercise-db · Public domain (Unlicense) · Pictures from the same collection.')
  })

  it('should_renderNothing_when_theExerciseIsUserOwned', () => {
    // Given / When
    const { container } = render(<Attribution exercise={{ ...baseExercise, source: 'USER' }} />)

    // Then
    expect(container).toBeEmptyDOMElement()
  })

  it('shows the licence code as text when this build does not know it', () => {
    render(<Attribution exercise={wger({ licenseCode: 'CC-BY-SA-5.0' })} />)
    expect(screen.getByText(/CC-BY-SA-5.0/)).toBeInTheDocument()
  })
})
