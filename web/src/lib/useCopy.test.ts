import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { COPIED_MS, useCopy } from './useCopy'

function setClipboard(value: unknown) {
  Object.defineProperty(navigator, 'clipboard', { value, configurable: true })
}

afterEach(() => {
  vi.useRealTimers()
  setClipboard(undefined)
})

describe('useCopy', () => {
  it('should_reportCopiedThenClearIt_when_theClipboardAcceptsTheText', async () => {
    // given
    vi.useFakeTimers()
    const writeText = vi.fn().mockResolvedValue(undefined)
    setClipboard({ writeText })
    const { result } = renderHook(() => useCopy())

    // when
    await act(() => result.current.copy('rpr_pat_secret'))

    // then
    expect(writeText).toHaveBeenCalledWith('rpr_pat_secret')
    expect(result.current.copied).toBe(true)
    expect(result.current.copyError).toBe(false)

    // and when
    act(() => { vi.advanceTimersByTime(COPIED_MS) })

    // then
    expect(result.current.copied).toBe(false)
  })

  it('should_askForAManualCopy_when_theClipboardApiIsAbsent', async () => {
    // given: no clipboard outside a secure context
    setClipboard(undefined)
    const { result } = renderHook(() => useCopy())

    // when
    await act(() => result.current.copy('text'))

    // then
    expect(result.current.copyError).toBe(true)
    expect(result.current.copied).toBe(false)
  })

  it('should_askForAManualCopy_when_theClipboardRefuses', async () => {
    // given
    setClipboard({ writeText: vi.fn().mockRejectedValue(new Error('denied')) })
    const { result } = renderHook(() => useCopy())

    // when
    await act(() => result.current.copy('text'))

    // then
    expect(result.current.copyError).toBe(true)
  })

  it('should_clearBothFlags_when_reset', async () => {
    // given
    setClipboard(undefined)
    const { result } = renderHook(() => useCopy())
    await act(() => result.current.copy('text'))

    // when
    act(() => result.current.reset())

    // then
    expect(result.current.copied).toBe(false)
    expect(result.current.copyError).toBe(false)
  })

  it('should_clearThePendingTimer_when_unmounted', async () => {
    // given
    vi.useFakeTimers()
    setClipboard({ writeText: vi.fn().mockResolvedValue(undefined) })
    const { result, unmount } = renderHook(() => useCopy())
    await act(() => result.current.copy('text'))
    expect(vi.getTimerCount()).toBe(1)

    // when
    unmount()

    // then
    expect(vi.getTimerCount()).toBe(0)
  })
})
