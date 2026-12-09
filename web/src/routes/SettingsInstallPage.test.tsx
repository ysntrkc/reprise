import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { db } from '../db/schema'
import SettingsInstallPage from './SettingsInstallPage'

const IPHONE_SAFARI = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1'

beforeEach(async () => {
  await db.outbox.clear()
  vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE_SAFARI)
})
afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  Reflect.deleteProperty(navigator, 'storage')
})

// jsdom has no `navigator.storage`; define just the part the page reads.
const stubPersisted = (persisted: boolean) =>
  Object.defineProperty(navigator, 'storage', { value: { persisted: vi.fn().mockResolvedValue(persisted) }, configurable: true })

const renderPage = () => render(<MemoryRouter><SettingsInstallPage /></MemoryRouter>)
const rowOf = (name: string) => screen.getByText(name).closest('div') as HTMLElement

describe('SettingsInstallPage', () => {
  it('should_sayTheBrowserMayClearTheCopy_when_storageIsNotPersisted', async () => {
    // given
    stubPersisted(false)

    // when
    renderPage()

    // then
    await waitFor(() => expect(within(rowOf('Stored data kept')).getByText('No')).toBeInTheDocument())
    expect(screen.getByText('iPhone may clear it. Anything already synced is safe on the server.')).toBeInTheDocument()
    expect(within(rowOf('Opened from Home Screen')).getByText('No')).toBeInTheDocument()
  })

  it('should_saySafariKeepsIt_when_storageIsPersisted', async () => {
    stubPersisted(true)

    renderPage()

    await waitFor(() => expect(within(rowOf('Stored data kept')).getByText('Yes')).toBeInTheDocument())
    expect(screen.getByText('iPhone keeps it.')).toBeInTheDocument()
  })

  it('should_tellToSyncFirst_and_showWaitingCount_when_notInstalled', async () => {
    // given: one change waiting in the outbox
    await db.outbox.put({
      entityType: 'ROUTINE', entityId: 'r1', operation: 'DELETE', baseVersion: 2,
      clientUpdatedAt: '2026-08-26T10:03:00Z', queuedAt: '2026-08-26T10:01:00Z',
    })

    // when
    renderPage()

    // then
    expect(screen.getByText(/Let Safari finish syncing first/)).toBeInTheDocument()
    expect(screen.getByRole('list')).toHaveTextContent('Add to Home Screen')
    await waitFor(() => expect(within(rowOf('Waiting to sync')).getByText('1')).toBeInTheDocument())
  })

  it('should_sayNothingElseToDo_when_openedFromTheHomeScreen', async () => {
    // given
    vi.stubGlobal('matchMedia', () => ({ matches: true }))

    // when
    renderPage()

    // then
    await screen.findByText('Stored data kept')
    expect(screen.getByText('You are using the Home Screen app. Nothing else to do.')).toBeInTheDocument()
    expect(screen.queryByText('How to add it')).not.toBeInTheDocument()
  })
})
