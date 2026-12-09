import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { expect, it, vi } from 'vitest'
import { AuthenticatedRoutes } from './App'

vi.mock('./routes/RoutinesPage', () => ({ default: () => <h1>Today screen</h1> }))
vi.mock('./routes/WelcomePage', () => ({ default: () => <h1>Welcome screen</h1> }))
vi.mock('./routes/RoutineEditorPage', () => ({ default: () => <h1>Template screen</h1> }))
vi.mock('./routes/SessionPage', () => ({ default: () => <h1>Logging screen</h1> }))

it.each([
  ['/sessions/new', 'Today screen'], ['/welcome', 'Welcome screen'],
  ['/routines/new', 'Template screen'], ['/routines/r1', 'Template screen'], ['/sessions/s1', 'Logging screen'],
])('should_serveTheRequestedScreen_when_opening_%s', (path, heading) => {
  render(<MemoryRouter initialEntries={[path]}><AuthenticatedRoutes /></MemoryRouter>)
  expect(screen.getByRole('heading', { name: heading })).toBeInTheDocument()
})
