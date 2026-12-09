import { render, screen } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router'
import { expect, it, vi } from 'vitest'
import { AuthenticatedRoutes } from './App'

vi.mock('./routes/RoutinesPage', () => ({ default: () => <h1>Today screen</h1> }))
vi.mock('./features/share/SharePage', () => ({ default: () => {
  const location = useLocation()
  return <h1>{location.pathname}</h1>
} }))

it('should_returnToShare_when_signedInAtRegisterWithShare', () => {
  // Given
  const share = 'a'.repeat(43)
  // When
  render(<MemoryRouter initialEntries={['/register?share=' + share]}><AuthenticatedRoutes /></MemoryRouter>)
  // Then
  expect(screen.getByRole('heading')).toHaveTextContent('/share/' + share)
})
