import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import AuthScreen from './AuthScreen'

describe('AuthScreen', () => {
  it('should_renderMarkWithoutAccentColour_when_markShown', () => {
    // given / when
    const { container } = render(<MemoryRouter><AuthScreen><p>Content</p></AuthScreen></MemoryRouter>)

    // then
    expect(container.querySelector('svg')).not.toBeNull()
    expect(container.querySelector('[fill="#ff5b1a" i]')).toBeNull()
  })

  it('should_renderBackLink_when_backGiven', () => {
    // given / when
    render(<MemoryRouter><AuthScreen back={{ to: '/login', label: 'Sign in' }}><p>Content</p></AuthScreen></MemoryRouter>)

    // then
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/login')
  })
})
