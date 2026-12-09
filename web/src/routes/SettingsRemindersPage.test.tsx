import { render, screen } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import SettingsRemindersPage from './SettingsRemindersPage'

const { request } = vi.hoisted(() => ({ request: vi.fn() }))
vi.mock('../api/instance', () => ({ api: { request } }))

describe('SettingsRemindersPage', () => {
  it('should_showTheRemindersHeadingAndTheWeeklySwitch_when_theReminderLoads', async () => {
    // given
    request.mockResolvedValue([
      { id: 'r1', daysOfWeek: [1, 3, 5], timeOfDay: '18:00', timeZone: 'Europe/Istanbul', enabled: true },
    ])

    // when
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter>
          <SettingsRemindersPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // then
    expect(screen.getByRole('heading', { name: 'Reminders', level: 1 })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Settings/ })).toHaveAttribute('href', '/settings')
    expect(await screen.findByRole('switch', { name: 'Weekly reminders' })).toBeChecked()
  })
})
