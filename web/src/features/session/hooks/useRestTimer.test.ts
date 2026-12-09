import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useRestTimer } from './useRestTimer'

beforeEach(() => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-08-27T10:00:00Z'))
  window.localStorage.clear()
})

afterEach(() => {
  vi.useRealTimers()
})

describe('useRestTimer', () => {
  it.each([null, 'other'])('should_ignoreLegacyOrForeignState_when_ownerIs%s', (sessionId) => {
    localStorage.setItem('reprise.restTimer', JSON.stringify({ sessionId, endsAt: Date.now() - 1000, remainingMs: null, totalMs: 1000 }))
    const { result } = renderHook(() => useRestTimer('mine'))
    expect(result.current.active).toBe(false)
  })

  it('should_persistOwnerAndIgnoreItOnRouteChange_when_sessionChanges', () => {
    const { result, rerender } = renderHook(({ id }) => useRestTimer(id), { initialProps: { id: 'mine' } })
    act(() => result.current.start(90))
    expect(JSON.parse(localStorage.getItem('reprise.restTimer')!)).toMatchObject({ sessionId: 'mine' })
    rerender({ id: 'other' })
    expect(result.current.active).toBe(false)
    rerender({ id: 'mine' })
    expect(result.current.remaining).toBe(90)
  })

  it.each([false, true])('should_vibrateAgain_when_expiredRestIsExtendedWithPause%s', (paused) => {
    const vibrate = vi.fn()
    Object.defineProperty(navigator, 'vibrate', { configurable: true, value: vibrate })
    const { result } = renderHook(() => useRestTimer('mine'))
    act(() => result.current.start(1))
    act(() => void vi.advanceTimersByTime(1000))
    expect(vibrate).toHaveBeenCalledTimes(1)
    if (paused) act(() => result.current.pause())
    act(() => result.current.adjust(2))
    if (paused) act(() => result.current.resume())
    act(() => void vi.advanceTimersByTime(2000))
    expect(vibrate).toHaveBeenCalledTimes(2)
  })

  it('should_remainActiveAtZeroUntilStopped_when_zeroSecondsIsPrescribed', () => {
    const { result } = renderHook(() => useRestTimer('mine'))
    act(() => result.current.start(0))
    expect(result.current).toMatchObject({ active: true, remaining: 0, running: false })
    act(() => result.current.stop())
    expect(result.current).toMatchObject({ active: false })
  })

  it('should_countDown_when_aRestIsStarted', () => {
    // given
    const { result } = renderHook(() => useRestTimer('mine'))

    // when
    act(() => result.current.start(90))
    act(() => void vi.advanceTimersByTime(10_000))

    // then
    expect(result.current.remaining).toBe(80)
    expect(result.current.running).toBe(true)
  })

  it('should_showTheTruth_when_theTabWasHiddenForTheWholeRest', () => {
    // given a rest started, then a tab that stops receiving timer callbacks
    const { result } = renderHook(() => useRestTimer('mine'))
    act(() => result.current.start(90))

    // when the clock moves on without a single tick firing, and the tab comes back
    act(() => {
      vi.setSystemTime(new Date('2026-08-27T10:01:00Z'))
      document.dispatchEvent(new Event('visibilitychange'))
    })

    // then: 30, not 90. This is the property the whole design exists for.
    expect(result.current.remaining).toBe(30)
  })

  it('should_resumeTheRest_when_theHookRemountsMidInterval', () => {
    // given a rest in progress
    const first = renderHook(() => useRestTimer('mine'))
    act(() => first.result.current.start(90))
    first.unmount()

    // when the page is reloaded 30 seconds in
    vi.setSystemTime(new Date('2026-08-27T10:00:30Z'))
    const second = renderHook(() => useRestTimer('mine'))

    // then
    expect(second.result.current.remaining).toBe(60)
  })

  it('should_stopRunning_when_theRestExpires', () => {
    // given
    const { result } = renderHook(() => useRestTimer('mine'))
    act(() => result.current.start(5))

    // when
    act(() => void vi.advanceTimersByTime(6_000))

    // then
    expect(result.current.remaining).toBe(0)
    expect(result.current.running).toBe(false)
  })

  it('should_clearTheStoredInstant_when_stopped', () => {
    // given
    const { result } = renderHook(() => useRestTimer('mine'))
    act(() => result.current.start(90))

    // when
    act(() => result.current.stop())

    // then: a stopped rest must not resurrect on the next mount
    expect(result.current.running).toBe(false)
    expect(window.localStorage.getItem('reprise.restTimer.endsAt')).toBeNull()
  })

  it('should_stopTheIntervalTicking_when_theRestExpiresNaturally', () => {
    // given a rest that has just expired on its own, with no caller ever having called stop()
    const { result } = renderHook(() => useRestTimer('mine'))
    act(() => result.current.start(5))

    // when the clock passes the end instant and the interval has had a chance to notice
    act(() => void vi.advanceTimersByTime(6_000))

    // then: no timer keeps firing once a second forever on a page left open for a whole workout
    expect(result.current.running).toBe(false)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('should_resumeTicking_when_aNewRestStartsAfterAnEarlierOneExpired', () => {
    // given a rest that already expired and stopped ticking
    const { result } = renderHook(() => useRestTimer('mine'))
    act(() => result.current.start(5))
    act(() => void vi.advanceTimersByTime(6_000))

    // when a second, later rest is started
    act(() => result.current.start(20))
    act(() => void vi.advanceTimersByTime(10_000))

    // then: ticking resumed for the new endsAt rather than staying dead
    expect(result.current.remaining).toBe(10)
    expect(result.current.running).toBe(true)
  })
})

it('should_persistPausedTimeAndGrowTotal_when_adjustedAndReloaded', () => {
  // Given
  const first = renderHook(() => useRestTimer('mine'))
  act(() => first.result.current.start(90))
  act(() => void vi.advanceTimersByTime(10000))
  // When
  act(() => first.result.current.pause())
  act(() => first.result.current.adjust(30))
  first.unmount()
  vi.setSystemTime(new Date('2026-08-27T11:00:00Z'))
  const second = renderHook(() => useRestTimer('mine'))
  // Then
  expect(second.result.current).toMatchObject({ remaining: 110, total: 110, paused: true, running: false })
  act(() => second.result.current.resume())
  act(() => void vi.advanceTimersByTime(10000))
  expect(second.result.current.remaining).toBe(100)
  expect(second.result.current.running).toBe(true)
})

it('should_vibrateOnceAndRetainZero_when_restExpires', () => {
  // Given
  const vibrate = vi.fn()
  Object.defineProperty(navigator, 'vibrate', { configurable: true, value: vibrate })
  const { result } = renderHook(() => useRestTimer('mine'))
  act(() => result.current.start(2))
  // When
  act(() => void vi.advanceTimersByTime(5000))
  act(() => { document.dispatchEvent(new Event('visibilitychange')) })
  // Then
  expect(vibrate).toHaveBeenCalledExactlyOnceWith(200)
  expect(result.current).toMatchObject({ remaining: 0, total: 2, running: false, paused: false })
  expect(localStorage.getItem('reprise.restTimer')).not.toBeNull()
  act(() => result.current.start(1))
  act(() => void vi.advanceTimersByTime(1000))
  expect(vibrate).toHaveBeenCalledTimes(2)
})

it('should_keepWorking_when_storageAndVibrationThrow', () => {
  // Given
  vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('blocked') })
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('blocked') })
  Object.defineProperty(navigator, 'vibrate', { configurable: true, value: () => { throw new Error('blocked') } })
  // When / Then
  const { result } = renderHook(() => useRestTimer('mine'))
  act(() => result.current.start(1))
  act(() => void vi.advanceTimersByTime(1000))
  expect(result.current.remaining).toBe(0)
  vi.restoreAllMocks()
})

describe('rest sound', () => {
  type Tone = { start: ReturnType<typeof vi.fn>; gain: { disconnect: ReturnType<typeof vi.fn> } }

  // The sound module keeps one shared context, so each test loads a fresh copy of it and the hook.
  async function setup() {
    vi.resetModules()
    const tones: Tone[] = []
    const contexts: { state: string }[] = []
    vi.stubGlobal('AudioContext', class {
      currentTime = 0
      state = 'running'
      destination = {}
      resume = vi.fn(() => Promise.resolve())
      constructor() { contexts.push(this) }
      createOscillator() {
        const tone = {
          frequency: { value: 0 }, type: 'sine', connect: vi.fn(), start: vi.fn(), stop: vi.fn(), disconnect: vi.fn(),
          gain: { disconnect: vi.fn() },
        }
        tones.push(tone)
        return tone
      }
      createGain() {
        const gain = { gain: { setValueAtTime: vi.fn(), exponentialRampToValueAtTime: vi.fn() }, connect: vi.fn(), disconnect: vi.fn() }
        // The oscillator is created first, so this gain belongs to the newest tone.
        tones.at(-1)!.gain = gain
        return gain
      }
    })
    const { useRestTimer: hook } = await import('./useRestTimer')
    const { unlockRestSound } = await import('../restSound')
    return { hook, unlockRestSound, tones, contexts }
  }
  const store = (endsAt: number) => localStorage.setItem('reprise.restTimer',
    JSON.stringify({ sessionId: 'mine', endsAt, remainingMs: null, totalMs: 60_000 }))
  // A tone is live while it has been started and its gain is still wired to the output. Cancelling
  // disconnects the gain first, so a stop() that throws on an old engine cannot leave it audible;
  // a bare stop() call is therefore not proof of cancellation.
  const live = (tones: Tone[]) => tones.filter((tone) => tone.start.mock.calls.length > 0
    && tone.gain.disconnect.mock.calls.length === 0)

  afterEach(() => vi.unstubAllGlobals())

  it('should_scheduleExactlyOneTone_when_theFirstRestControlIsTappedAfterAReload', async () => {
    // Given a rest stored before a reload, with no tap since, so the page has no audio yet
    const { hook, unlockRestSound, tones } = await setup()
    store(Date.now() + 60_000)
    const { result, rerender } = renderHook(() => hook('mine'))
    expect(tones).toHaveLength(0)

    // When the first rest control is tapped: it unlocks audio, then changes the end instant
    act(() => { unlockRestSound(); result.current.adjust(30) })
    rerender()

    // Then exactly one tone is live, for the new end instant: unlocking first scheduled the stored
    // end, and the change cancelled that before scheduling its own. Re-rendering added none.
    expect(live(tones)).toHaveLength(1)
    expect(live(tones)[0]!.start).toHaveBeenCalledExactlyOnceWith(90)
    const started = tones.length

    // And the next tap replaces it rather than adding a second
    act(() => { unlockRestSound(); result.current.adjust(-30) })
    expect(tones).toHaveLength(started + 1)
    expect(live(tones)).toHaveLength(1)
    expect(live(tones)[0]!.start).toHaveBeenCalledExactlyOnceWith(60)
  })

  it('should_scheduleTheTonePastTheBackgroundedClock_when_thePageBecomesVisibleAgain', async () => {
    // Given a running rest with its tone, then an app switch: the audio clock freezes (suspended)
    const { hook, unlockRestSound, tones, contexts } = await setup()
    const { result } = renderHook(() => hook('mine'))
    act(() => { unlockRestSound(); result.current.start(60) })
    expect(live(tones)).toHaveLength(1)
    contexts[0]!.state = 'suspended'

    // When 20 s pass and the page comes back
    act(() => {
      vi.setSystemTime(new Date('2026-08-27T10:00:20Z'))
      document.dispatchEvent(new Event('visibilitychange'))
    })

    // Then the old tone, which would now sound late, is gone and nothing is booked on the frozen clock
    expect(live(tones)).toHaveLength(0)

    // And the next tap books it against the 40 s that are really left
    contexts[0]!.state = 'running'
    act(() => unlockRestSound())
    expect(live(tones)).toHaveLength(1)
    expect(live(tones)[0]!.start).toHaveBeenCalledExactlyOnceWith(40)
  })

  it('should_stayQuiet_when_theRestEndedWhileThePageWasAway', async () => {
    // Given a running rest with its tone, and a frozen audio clock
    const { hook, unlockRestSound, tones, contexts } = await setup()
    const { result } = renderHook(() => hook('mine'))
    act(() => { unlockRestSound(); result.current.start(60) })
    contexts[0]!.state = 'suspended'

    // When the page returns after the end instant, and the next tap follows
    act(() => {
      vi.setSystemTime(new Date('2026-08-27T10:02:00Z'))
      document.dispatchEvent(new Event('visibilitychange'))
    })
    contexts[0]!.state = 'running'
    act(() => unlockRestSound())

    // Then no late tone plays into the next set
    expect(live(tones)).toHaveLength(0)
  })

  it('should_scheduleExactlyOneTone_when_aTapUnlocksAudioWithoutChangingTheEnd', async () => {
    // Given a stored rest and no audio yet
    const { hook, unlockRestSound, tones } = await setup()
    store(Date.now() + 60_000)
    const { rerender } = renderHook(() => hook('mine'))

    // When a tap only unlocks audio
    act(() => unlockRestSound())
    rerender()
    act(() => unlockRestSound())

    // Then the stored end still gets its one tone
    expect(tones).toHaveLength(1)
    expect(tones[0]!.start).toHaveBeenCalledExactlyOnceWith(60)
  })

  it('should_cancelTheTone_when_theRestIsPausedStoppedOrUnmounted', async () => {
    // Given a running rest with its tone scheduled
    const { hook, unlockRestSound, tones } = await setup()
    const { result, unmount } = renderHook(() => hook('mine'))
    act(() => { unlockRestSound(); result.current.start(60) })
    expect(live(tones)).toHaveLength(1)

    // When it is paused, the tone is cancelled; resuming schedules the remainder
    act(() => result.current.pause())
    expect(live(tones)).toHaveLength(0)
    act(() => result.current.resume())
    expect(live(tones)).toHaveLength(1)

    // And stopping cancels it, as does leaving the page
    act(() => result.current.stop())
    expect(live(tones)).toHaveLength(0)
    act(() => { unlockRestSound(); result.current.start(60) })
    expect(live(tones)).toHaveLength(1)
    unmount()
    expect(live(tones)).toHaveLength(0)
  })

  it('should_scheduleNoTone_when_theSoundPreferenceIsOff', async () => {
    // Given the switch off in Settings
    localStorage.setItem('reprise.rest.sound', 'false')
    const { hook, unlockRestSound, tones } = await setup()
    const { result } = renderHook(() => hook('mine'))

    // When a rest starts after a tap
    act(() => { unlockRestSound(); result.current.start(60) })

    // Then
    expect(tones).toHaveLength(0)
  })

  it('should_scheduleNoTone_when_theStoredRestAlreadyEnded', async () => {
    // Given a rest that expired while the page was closed
    const { hook, unlockRestSound, tones } = await setup()
    store(Date.now() - 1000)
    renderHook(() => hook('mine'))

    // When the user taps something
    act(() => unlockRestSound())

    // Then it stays silent
    expect(tones).toHaveLength(0)
  })
})
