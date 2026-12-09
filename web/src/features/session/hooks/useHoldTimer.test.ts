import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useHoldTimer } from './useHoldTimer'

beforeEach(() => {
  localStorage.clear()
  vi.useFakeTimers()
  vi.setSystemTime(1000)
})
afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks() })

describe('useHoldTimer', () => {
  it('should_keepClockWhileLoadingAndShowCurrentElapsed_when_mirrorResolvesLater', () => {
    localStorage.setItem('reprise.holdTimer', JSON.stringify({ setId: 's', startedAt: 1000 }))
    const initialProps: { ids: readonly string[] | null } = { ids: null }
    const { result, rerender } = renderHook(({ ids }) => useHoldTimer(ids), { initialProps })
    expect(localStorage.getItem('reprise.holdTimer')).not.toBeNull()
    act(() => { vi.setSystemTime(62000) })
    rerender({ ids: ['s'] })
    expect(result.current.setId).toBe('s')
    expect(result.current.elapsed).toBe(61)
    expect(result.current.elapsedNow()).toBe(61)
  })

  it('should_resumeAfterReloadAndUseElapsedWholeSeconds_when_stopped', () => {
    // Given
    const interval = vi.spyOn(window, 'setInterval')
    const clear = vi.spyOn(window, 'clearInterval')
    const first = renderHook(() => useHoldTimer(['s']))
    act(() => first.result.current.start('s'))
    act(() => void vi.advanceTimersByTime(2500))
    expect(first.result.current.elapsed).toBe(2)
    first.unmount()
    // When
    vi.setSystemTime(62000)
    const second = renderHook(() => useHoldTimer(['s']))
    expect(second.result.current.elapsed).toBe(61)
    let stopped: ReturnType<typeof second.result.current.stop> = null
    act(() => { stopped = second.result.current.stop() })
    // Then
    expect(stopped).toEqual({ setId: 's', durationSeconds: 61 })
    expect(second.result.current.setId).toBeNull()
    expect(localStorage.getItem('reprise.holdTimer')).toBeNull()
    expect(clear).toHaveBeenCalledTimes(interval.mock.calls.length)
    for (const call of interval.mock.results) expect(clear).toHaveBeenCalledWith(call.value)
  })

  it('should_logAtLeastOneSecondAndRefreshOnVisibility_when_stoppedImmediately', () => {
    // Given / When / Then
    const { result } = renderHook(() => useHoldTimer(['s']))
    act(() => result.current.start('s'))
    let stopped: ReturnType<typeof result.current.stop> = null
    act(() => { stopped = result.current.stop() })
    expect(stopped).toEqual({ setId: 's', durationSeconds: 1 })
    act(() => result.current.start('s'))
    act(() => {
      vi.setSystemTime(9500)
      document.dispatchEvent(new Event('visibilitychange'))
    })
    expect(result.current.elapsed).toBe(8)
  })

  it('should_discardRunningState_when_itsSetIsRemoved', () => {
    // Given
    const { result, rerender } = renderHook(({ ids }) => useHoldTimer(ids), { initialProps: { ids: ['s'] } })
    act(() => result.current.start('missing'))
    expect(result.current.setId).toBeNull()
    act(() => result.current.start('s'))
    // When / Then
    rerender({ ids: [] })
    expect(result.current.setId).toBeNull()
    expect(result.current.stop()).toBeNull()
    expect(localStorage.getItem('reprise.holdTimer')).toBeNull()
    rerender({ ids: ['s'] })
    expect(result.current.setId).toBeNull()
  })
})
