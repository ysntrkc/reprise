import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import Skeleton from './Skeleton'

describe('Skeleton', () => {
  it('should_announceLoadingToAssistiveTech_when_rendered', () => {
    render(<Skeleton />)
    expect(screen.getByRole('status')).toHaveAccessibleName('Loading')
  })

  it('should_useTheGivenLabel_when_oneIsProvided', () => {
    render(<Skeleton label="Loading sessions" />)
    expect(screen.getByRole('status')).toHaveAccessibleName('Loading sessions')
  })

  it('should_renderTheRequestedNumberOfRows_when_asked', () => {
    const { container } = render(<Skeleton rows={3} />)
    expect(container.querySelectorAll('[data-skeleton-row]')).toHaveLength(3)
  })

  it('should_renderOneRow_when_noCountIsGiven', () => {
    const { container } = render(<Skeleton />)
    expect(container.querySelectorAll('[data-skeleton-row]')).toHaveLength(1)
  })
})
