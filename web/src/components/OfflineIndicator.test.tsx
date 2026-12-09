import { onlineManager } from '@tanstack/react-query'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, waitFor } from '@testing-library/react'
import { db } from '../db/schema'
import OfflineIndicator from './OfflineIndicator'

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
  act(() => { window.dispatchEvent(new Event(value ? 'online' : 'offline')) })
}

beforeEach(async () => {
  await db.open()
  await db.outbox.clear()
  setOnline(true)
})

afterEach(() => {
  setOnline(true)
})

describe('OfflineIndicator', () => {
  it('should_renderNothing_when_onlineWithAnEmptyOutbox', async () => {
    // given / when
    const { container } = render(<OfflineIndicator />)

    // then: give the live query a chance to resolve, and it should still render nothing
    await waitFor(() => expect(container).toBeEmptyDOMElement())
  })

  it('should_renderThePendingCount_when_theOutboxIsNonEmpty', async () => {
    // given
    await db.outbox.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      queuedAt: '2026-08-26T10:00:00Z',
      payload: { name: 'mine' },
    })

    // when
    render(<OfflineIndicator />)

    // then
    expect(await screen.findByText(/1 change saved on this device/i)).toBeInTheDocument()
  })

  it('should_renderTheOfflineState_when_anOfflineEventFires', async () => {
    // given
    render(<OfflineIndicator />)

    // when
    setOnline(false)

    // then
    expect(await screen.findByText(/offline/i)).toBeInTheDocument()
  })

  it('should_stopListening_when_unmounted', () => {
    // given
    const unsubscribed = vi.fn()
    const subscribe = onlineManager.subscribe.bind(onlineManager)
    const subscribeSpy = vi.spyOn(onlineManager, 'subscribe').mockImplementation((listener) => {
      const unsubscribe = subscribe(listener)
      return () => { unsubscribed(); unsubscribe() }
    })
    const { unmount } = render(<OfflineIndicator />)

    // when
    unmount()

    // then
    expect(unsubscribed).toHaveBeenCalledOnce()
    subscribeSpy.mockRestore()
  })

  it('should_renderNothing_when_thePendingCountHasNotResolvedYet', () => {
    // given: the outbox read is asynchronous, so the very first render happens before it settles
    setOnline(false)

    // when
    const { container } = render(<OfflineIndicator />)

    // then: rendering "Offline · 0 changes" here would be precisely wrong at precisely the
    // moment the user is most anxious about whether their work survived (C4)
    expect(container).toBeEmptyDOMElement()
  })
})
