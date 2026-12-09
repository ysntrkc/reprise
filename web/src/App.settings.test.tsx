import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import { AuthenticatedRoutes } from './App'

vi.mock('./routes/SettingsExportPage', () => ({ default: () => <h1>Export and import</h1> }))
vi.mock('./routes/SettingsDataPage', () => ({ default: () => <h1>Your data and account</h1> }))
vi.mock('./routes/SettingsTokensPage', () => ({ default: () => <h1>API tokens</h1> }))
vi.mock('./routes/SettingsInvitesPage', () => ({ default: () => <h1>Invites</h1> }))
vi.mock('./routes/SettingsInstallPage', () => ({ default: () => <h1>Install on this phone</h1> }))
vi.mock('./routes/SettingsRemindersPage', () => ({ default: () => <h1>Reminders</h1> }))
vi.mock('./routes/RoutinesPage', () => ({ default: () => <h1>Train</h1> }))

describe('Settings inner routes', () => {
  it.each([
    ['/settings/export', 'Export and import'],
    ['/settings/data', 'Your data and account'],
    ['/settings/tokens', 'API tokens'],
    ['/settings/invites', 'Invites'],
    ['/settings/install', 'Install on this phone'],
    ['/settings/reminders', 'Reminders'],
  ])('should_renderInnerPage_%s', (path, heading) => {
    render(<MemoryRouter initialEntries={[path]}><AuthenticatedRoutes /></MemoryRouter>)
    expect(screen.getByRole('heading', { name: heading })).toBeInTheDocument()
  })
})
