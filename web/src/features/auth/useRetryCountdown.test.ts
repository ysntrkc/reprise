import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useRetryCountdown } from './useRetryCountdown'

describe('useRetryCountdown', () => {
  it('should_stopTicking_when_deadlineReached', () => {
    // given
    const { result } = renderHook(() => useRetryCountdown())
    act(() => { result.current.start(1) })

    // when
    act(() => { vi.advanceTimersByTime(1_000) })

    // then
    expect(result.current.secondsLeft).toBe(0)
    expect(vi.getTimerCount()).toBe(0)
  })

  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-10-16T10:00:00Z'))
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('should_reachZero_when_deadlinePassesBeforeEffectRuns', () => {
    // given: a backgrounded phone resumes only after the deadline has already gone by
    const { result } = renderHook(() => useRetryCountdown())

    // when
    act(() => {
      result.current.start(1)
      vi.setSystemTime(new Date('2026-10-16T10:00:02Z'))
    })

    // then: the button must not stay disabled forever
    expect(result.current.secondsLeft).toBe(0)
  })

  it('should_countDownAndReachZero_when_started', () => {
    // given
    const { result } = renderHook(() => useRetryCountdown())

    // when
    act(() => { result.current.start(3) })
    act(() => { vi.advanceTimersByTime(3_000) })

    // then
    expect(result.current.secondsLeft).toBe(0)
  })

  it('should_useAbsoluteDeadline_when_timersAreThrottled', () => {
    // given
    const { result } = renderHook(() => useRetryCountdown())
    act(() => { result.current.start(3) })

    // when
    vi.spyOn(Date, 'now').mockReturnValue(new Date('2026-10-16T10:00:02Z').getTime())
    act(() => { vi.advanceTimersByTime(1_000) })

    // then
    expect(result.current.secondsLeft).toBe(1)
  })
})
