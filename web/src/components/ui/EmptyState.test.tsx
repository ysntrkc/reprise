import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import EmptyState from './EmptyState'

describe('EmptyState', () => {
  it('should_showTheTitle_when_rendered', () => {
    render(<EmptyState title="No routines yet" />)
    expect(screen.getByText('No routines yet')).toBeInTheDocument()
  })

  it('should_renderAnAction_when_oneIsGiven', () => {
    // An empty screen is an invitation to act, not a dead end.
    render(<EmptyState title="No routines yet" action={<button type="button">New routine</button>} />)
    expect(screen.getByRole('button', { name: 'New routine' })).toBeInTheDocument()
  })

  it('should_renderWithoutAnAction_when_noneIsGiven', () => {
    render(<EmptyState title="Nothing logged" />)
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('should_drawADashedFrameWithDimTitle_when_rendered', () => {
    const { container } = render(<EmptyState title="Nothing" />)
    expect(container.firstElementChild).toHaveClass('border-dashed', 'border-ink-mute')
    expect(screen.getByText('Nothing')).toHaveClass('text-ink-dim')
  })
})
