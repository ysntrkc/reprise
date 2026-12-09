import { onlineManager } from '@tanstack/react-query'
import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useOnline } from './online'

function setNavigatorOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
}

afterEach(() => {
  // onlineManager is a module singleton; a test that leaves it offline pauses every later query.
  setNavigatorOnline(true)
  act(() => onlineManager.setOnline(true))
  vi.restoreAllMocks()
})

describe('online', () => {
  it('should_seedOnlineManagerFromNavigator_when_theModuleLoadsOffline', async () => {
    // given: a cold launch with no network — onlineManager itself starts at true
    setNavigatorOnline(false)
    vi.resetModules()

    // when
    await import('./online')
    const { onlineManager: manager } = await import('@tanstack/react-query')

    // then
    expect(manager.isOnline()).toBe(false)
  })

  it('should_followOfflineAndOnlineEvents_when_nothingSubscribes', () => {
    // given: no hook mounted and no QueryClient, as during App's loading screen

    // when
    window.dispatchEvent(new Event('offline'))

    // then
    expect(onlineManager.isOnline()).toBe(false)

    // and when
    window.dispatchEvent(new Event('online'))

    // then
    expect(onlineManager.isOnline()).toBe(true)
  })
})

describe('useOnline', () => {
  it('should_reportTheCurrentState_when_mounted', () => {
    // given
    onlineManager.setOnline(false)

    // when
    const { result } = renderHook(() => useOnline())

    // then
    expect(result.current).toBe(false)
  })

  it('should_rerender_when_theConnectionChanges', () => {
    // given
    const { result } = renderHook(() => useOnline())

    // when
    act(() => { window.dispatchEvent(new Event('offline')) })

    // then
    expect(result.current).toBe(false)

    // and when
    act(() => { window.dispatchEvent(new Event('online')) })

    // then
    expect(result.current).toBe(true)
  })

  it('should_readTheConnectionAgain_when_thePageIsShownWithoutAnEvent', () => {
    // given: a bfcache or iOS resume can change navigator.onLine with no online/offline event
    const { result } = renderHook(() => useOnline())
    setNavigatorOnline(false)

    // when
    act(() => { window.dispatchEvent(new Event('pageshow')) })

    // then
    expect(result.current).toBe(false)
  })

  it('should_unsubscribe_when_unmounted', () => {
    // given
    const unsubscribed = vi.fn()
    const subscribe = onlineManager.subscribe.bind(onlineManager)
    vi.spyOn(onlineManager, 'subscribe').mockImplementation((listener) => {
      const unsubscribe = subscribe(listener)
      return () => { unsubscribed(); unsubscribe() }
    })
    const { unmount } = renderHook(() => useOnline())

    // when
    unmount()

    // then
    expect(unsubscribed).toHaveBeenCalledOnce()
  })
})
